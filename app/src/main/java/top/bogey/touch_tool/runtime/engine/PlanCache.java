package top.bogey.touch_tool.runtime.engine;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 每个任务只保留一个可再次借用的版本。运行中的旧版本由租约持有到最后一次归还。 */
final class PlanCache<V, P extends PlanCache.Plan> implements AutoCloseable {
    interface Plan extends AutoCloseable {
        long retainedBytes();
        @Override void close();
    }

    interface Compiler<V, P> {
        P compile(V version);
    }

    interface Versions<V> {
        boolean equivalent(V stored, V requested);
        long retainedBytes(V version);
    }

    private static final class Entry<V, P extends Plan> {
        final V version;
        final P plan;
        final long bytes;
        int runs;
        boolean cached;

        Entry(V version, P plan, long bytes) {
            this.version = version;
            this.plan = plan;
            this.bytes = bytes;
        }
    }

    final class Lease implements AutoCloseable {
        private Entry<V, P> entry;
        private final boolean reused;

        private Lease(Entry<V, P> entry, boolean reused) {
            this.entry = entry;
            this.reused = reused;
            entry.runs++;
        }

        boolean reused() { return reused; }

        // 只能在当前实例的调度线程中借用，外部停止只发信号。
        P plan() {
            synchronized (PlanCache.this) {
                if (entry == null) throw new IllegalStateException("执行计划已归还");
                return entry.plan;
            }
        }

        @Override public void close() {
            P dispose = null;
            synchronized (PlanCache.this) {
                if (entry == null) return;
                if (--entry.runs == 0 && !entry.cached) dispose = entry.plan;
                entry = null;
            }
            if (dispose != null) dispose.close();
        }
    }

    private final LinkedHashMap<String, Entry<V, P>> cache = new LinkedHashMap<>(16, .75f, true);
    private final long budget;
    private final Versions<V> versions;
    private long bytes;
    private long epoch;
    private boolean closed;

    PlanCache(long budget, Versions<V> versions) {
        if (budget < 0) throw new IllegalArgumentException("计划预算不能为负");
        this.budget = budget;
        this.versions = versions;
    }

    // 编译不占用登记表锁，返回后重新检查版本。并发完成的重复计划只关闭多余的一份。
    Lease acquire(String task, V version, Compiler<V, P> compiler) {
        long startEpoch;
        Entry<V, P> observed;
        synchronized (this) {
            if (closed) throw new IllegalStateException("计划缓存已关闭");
            observed = cache.get(task);
            if (observed != null && versions.equivalent(observed.version, version))
                return new Lease(observed, true);
            startEpoch = epoch;
        }
        P plan = compiler.compile(version);
        boolean accepted = false;
        List<P> dispose = new ArrayList<>();
        try {
            long weight = plan.retainedBytes();
            long metadata = versions.retainedBytes(version);
            if (weight <= 0 || metadata < 0) throw new IllegalArgumentException("计划大小无效");
            Entry<V, P> entry = new Entry<>(version, plan, Math.addExact(weight, metadata));
            synchronized (this) {
                if (closed) throw new IllegalStateException("计划缓存已关闭");
                Entry<V, P> now = cache.get(task);
                if (now != null && versions.equivalent(now.version, version)) return new Lease(now, true);
                // 清理期间在途的编译可以执行，但不能使旧版本重新进入缓存。
                if (startEpoch == epoch && now == observed) {
                    if (now != null) retire(cache.remove(task), dispose);
                    if (entry.bytes <= budget) {
                        Iterator<Map.Entry<String, Entry<V, P>>> entries = cache.entrySet().iterator();
                        while (bytes > budget - entry.bytes && entries.hasNext()) {
                            retire(entries.next().getValue(), dispose);
                            entries.remove();
                        }
                        entry.cached = true;
                        cache.put(task, entry);
                        bytes += entry.bytes;
                    }
                }
                accepted = true;
                return new Lease(entry, false);
            }
        } finally {
            if (!accepted) plan.close();
            dispose.forEach(Plan::close);
        }
    }

    // 移出缓存后不再可借用，仍在运行的实例继续拥有原计划。
    private void retire(Entry<V, P> entry, List<P> dispose) {
        entry.cached = false;
        bytes -= entry.bytes;
        if (entry.runs == 0) dispose.add(entry.plan);
    }

    synchronized long cachedBytes() { return bytes; }

    void invalidate(String task) {
        List<P> dispose = new ArrayList<>();
        synchronized (this) {
            epoch++;
            Entry<V, P> entry = cache.remove(task);
            if (entry != null) retire(entry, dispose);
        }
        dispose.forEach(Plan::close);
    }

    // 内存回收可以随时清表。资源关闭只在锁外执行。
    void clear() {
        List<P> dispose = new ArrayList<>();
        synchronized (this) {
            epoch++;
            for (Entry<V, P> entry : cache.values()) retire(entry, dispose);
            cache.clear();
        }
        dispose.forEach(Plan::close);
    }

    @Override public void close() {
        synchronized (this) { closed = true; }
        clear();
    }
}
