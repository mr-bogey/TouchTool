package top.bogey.touch_tool.service.display;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

// 屏资源租借（G1）：申请 / 归还 / 超时 / 上限，纯 Java 实现（时钟注入，单测不依赖真实时间）。
// 一个「键」对应一块可复用的屏；同一键的并发租约共享同一块屏，按引用计数归还。
public final class DisplayLease<T> {
    // 归还策略（与 A3 一致）：立即销毁 / 保留到空闲超时 / 保留指定分钟
    public static final int POLICY_DESTROY = 0;
    public static final int POLICY_KEEP_UNTIL_IDLE = 1;
    public static final int POLICY_KEEP_MINUTES = 2;

    // 空闲回收默认时长：保留到空闲策略下，最后一次归还后 5 分钟回收
    public static final long IDLE_TIMEOUT_MS = 5 * 60_000L;

    public interface Factory<T> {
        T create(String key);

        void destroy(String key, T value);
    }

    // 一次租约：value 是屏会话，key 是屏参数键
    public static final class Lease<T> {
        public final String key;
        public final T value;
        public final boolean reused;
        private boolean returned;

        Lease(String key, T value, boolean reused) {
            this.key = key;
            this.value = value;
            this.reused = reused;
        }
    }

    private static final class Entry<T> {
        final String key;
        final T value;
        int refs;
        long keepUntil;

        Entry(String key, T value) {
            this.key = key;
            this.value = value;
        }
    }

    // 指定屏独占这个键空间，自动租借和淘汰都不能碰它。
    static final String NAMED = "screen:";

    public synchronized void retain(String key, int minutes) {
        Entry<T> entry = entries.get(key);
        if (entry != null) entry.keepUntil = minutes <= 0 ? Long.MAX_VALUE
                : clock.getAsLong() + minutes * 60_000L;
    }

    public synchronized long remaining(String key) {
        Entry<T> entry = entries.get(key);
        return entry == null || entry.refs != 0 || entry.keepUntil == Long.MAX_VALUE
                ? -1 : Math.max(0, entry.keepUntil - clock.getAsLong());
    }

    private final Factory<T> factory;
    private final LongSupplier clock;
    private final Map<String, Entry<T>> entries = new LinkedHashMap<>();
    // 变更回调（设置页「池内」角标据此实时刷新）：只通知数量/租借状态可能变化的时刻。
    // 回调在 synchronized 块内触发，监听器只做转发（如 post 到主线程），不要再回调本类。
    private final CopyOnWriteArrayList<Runnable> changeListeners = new CopyOnWriteArrayList<>();
    private int max;
    private long idleTimeoutMs = IDLE_TIMEOUT_MS;

    public DisplayLease(int max, Factory<T> factory, LongSupplier clock) {
        this.factory = factory;
        this.clock = clock == null ? System::currentTimeMillis : clock;
        this.max = Math.max(1, max);
    }

    // 注册/注销变更回调：屏池的数量或租借状态变化时通知（设置页角标实时刷新用）
    public void addChangeListener(Runnable listener) {
        if (listener != null) changeListeners.addIfAbsent(listener);
    }

    public void removeChangeListener(Runnable listener) {
        if (listener != null) changeListeners.remove(listener);
    }

    private void notifyChanged() {
        for (Runnable listener : changeListeners) {
            try {
                listener.run();
            } catch (Throwable ignored) {
                // 监听器异常不影响屏池本身
            }
        }
    }

    // 申请：命中且存活则复用，否则新建；达到上限返回 null（调用方回退主屏并记原因）
    public synchronized Lease<T> acquire(String key, Predicate<T> alive) {
        Entry<T> entry = entries.get(key);
        if (entry != null && alive != null && !alive.test(entry.value)) {
            destroyEntry(entry);
            entry = null;
        }
        boolean reused = entry != null;
        if (entry == null) {
            if (entries.size() >= max) return null;
            T value = factory.create(key);
            if (value == null) return null;
            entry = new Entry<>(key, value);
            entries.put(key, entry);
        }
        entry.refs++;
        notifyChanged();
        return new Lease<>(key, entry.value, reused);
    }

    // 查找已存在的活屏，供不需要新建的调用方使用。
    public synchronized Lease<T> acquireAny(Predicate<T> alive) {
        for (Entry<T> entry : entries.values()) {
            if (entry.value == null) continue;
            if (alive != null && !alive.test(entry.value)) continue;
            entry.refs++;
            notifyChanged();
            return new Lease<>(entry.key, entry.value, true);
        }
        return null;
    }

    // 独占申请优先复用参数相同的空闲屏。并发申请即使参数相同也必须使用不同的键。
    public synchronized Lease<T> acquireExclusive(String profile, Predicate<T> alive) {
        Entry<T> idle = null;
        boolean removed = false;
        for (Entry<T> entry : new ArrayList<>(entries.values())) {
            if (alive != null && !alive.test(entry.value)) {
                destroyEntry(entry);
                removed = true;
            } else if (!entry.key.startsWith(NAMED) && entry.refs == 0 && (idle == null || entry.key.startsWith(profile + "#"))) {
                idle = entry;
            }
        }
        if (removed) notifyChanged();
        if (idle != null) return acquire(idle.key, alive);
        int index = 0;
        while (entries.containsKey(profile + "#" + index)) index++;
        return acquire(profile + "#" + index, alive);
    }

    // 仍被租用的屏（refs>0）：窗口化预览与自检优先复用这一块，不再单独建屏
    public synchronized T peekLeased(Predicate<T> alive) {
        for (Entry<T> entry : entries.values()) {
            if (entry.refs > 0 && entry.value != null && (alive == null || alive.test(entry.value))) {
                return entry.value;
            }
        }
        return null;
    }

    // 达到上限时先踢掉一块「空闲留池」的屏（refs==0），给新租约腾位置；返回是否踢掉
    public synchronized boolean evictIdle() {
        for (Entry<T> entry : new ArrayList<>(entries.values())) {
            if (entry.refs == 0 && !entry.key.startsWith(NAMED)) {
                destroyEntry(entry);
                notifyChanged();
                return true;
            }
        }
        return false;
    }

    // 归还：最后一个租约归还后按策略立即销毁或保留到超时；返回是否已销毁
    public synchronized boolean release(Lease<T> lease, int policy, int keepMinutes) {
        if (lease == null || lease.returned) return false;
        Entry<T> entry = entries.get(lease.key);
        if (entry == null || entry.value != lease.value) return false;
        lease.returned = true;
        entry.refs--;
        long now = clock.getAsLong();
        long retainFor = switch (policy) {
            case POLICY_KEEP_UNTIL_IDLE -> idleTimeoutMs;
            case POLICY_KEEP_MINUTES -> Math.max(0, keepMinutes) * 60_000L;
            default -> 0;
        };
        if (policy != POLICY_DESTROY) entry.keepUntil = Math.max(entry.keepUntil, now + retainFor);
        if (entry.refs > 0) return false;
        boolean destroyed = entry.keepUntil == 0 || entry.keepUntil < now;
        if (destroyed) destroyEntry(entry);
        notifyChanged();
        return destroyed;
    }

    // 定期回收超时未再申请的屏：返回仍存活被销毁的 value 列表（供调用方清理屏上状态）。
    // recyclable 判 false 的屏先续一个超时周期，等下次 sweep 再看（例如屏上还有应用在跑）。
    public synchronized List<T> sweep(Predicate<T> recyclable) {
        long now = clock.getAsLong();
        List<T> destroyed = new ArrayList<>();
        List<Entry<T>> snapshot = new ArrayList<>(entries.values());
        for (Entry<T> entry : snapshot) {
            if (entry.refs != 0 || entry.keepUntil <= 0 || now < entry.keepUntil) continue;
            if (recyclable != null && entry.value != null && !recyclable.test(entry.value)) {
                entry.keepUntil = now + idleTimeoutMs;
                continue;
            }
            destroyed.add(entry.value);
            destroyEntry(entry);
        }
        if (!destroyed.isEmpty()) notifyChanged();
        return destroyed;
    }

    // 定期回收超时未再申请的屏（不额外判断屏上是否还有应用）
    public synchronized List<T> sweep() {
        return sweep(null);
    }

    // 强制销毁某块屏（失效重建、一键释放全部虚拟屏）
    public synchronized boolean destroy(String key) {
        Entry<T> entry = entries.get(key);
        if (entry == null) return false;
        destroyEntry(entry);
        notifyChanged();
        return true;
    }

    public synchronized void destroyAll() {
        boolean had = !entries.isEmpty();
        for (Entry<T> entry : new ArrayList<>(entries.values())) {
            destroyEntry(entry);
        }
        if (had) notifyChanged();
    }

    // 会话是否仍被租用（自检/统计用）
    public synchronized boolean isLeased(String key) {
        Entry<T> entry = entries.get(key);
        return entry != null && entry.refs > 0;
    }

    public synchronized T peek(String key) {
        Entry<T> entry = entries.get(key);
        return entry == null ? null : entry.value;
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized int leasedCount() {
        int count = 0;
        for (Entry<T> entry : entries.values()) {
            if (entry.refs > 0) count++;
        }
        return count;
    }

    public synchronized int max() {
        return max;
    }

    // 上限随设置变化：调小后不回收已有屏，只限制后续新建
    public synchronized void setMax(int max) {
        this.max = Math.max(1, max);
    }

    public synchronized void setIdleTimeout(long idleTimeoutMs) {
        this.idleTimeoutMs = Math.max(0, idleTimeoutMs);
    }

    private void destroyEntry(Entry<T> entry) {
        entries.remove(entry.key);
        try {
            factory.destroy(entry.key, entry.value);
        } catch (Throwable ignored) {
        }
    }
}
