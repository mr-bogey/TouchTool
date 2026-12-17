package top.bogey.touch_tool.service.display;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.utils.AppLog;

// 每块屏只允许一个控制租约。UI 通过按屏号排序的快照读取状态，不等待建屏和特权调用。
public final class DisplaySessionPool {
    private static final String TAG = "虚拟屏";
    private static final long SWEEP_INTERVAL_MS = 30_000;
    private static final int MAX_SCREENS = 3;
    private static volatile DisplaySessionPool instance;

    // 一次租借：调用方持有 key/session/policy，归还时原样交回
    public static final class Leased {
        public final DisplaySession session;
        public final DisplayKeepAlivePolicy policy;
        public final boolean controls;
        public final boolean reused;
        private final DisplayLease.Lease<DisplaySession> item;

        Leased(DisplayLease.Lease<DisplaySession> item, DisplayKeepAlivePolicy policy, boolean controls) {
            this.item = item;
            this.session = item.value;
            this.policy = policy;
            this.controls = controls;
            this.reused = item.reused;
        }

        public int getDisplayId() {
            return session.getDisplayId();
        }
    }

    public static final class BusyException extends IllegalStateException {
        BusyException(String reason) { super(reason); }

        BusyException() {
            super("虚拟屏已达并发上限（" + MAX_SCREENS + " 块）");
        }
    }

    private final DisplayLease<DisplaySession> lease;
    private final java.util.concurrent.ConcurrentHashMap<String, DisplaySession> named = new java.util.concurrent.ConcurrentHashMap<>();
    private DisplayProfile requestedProfile;
    private int requestedPreset;
    private final ConcurrentSkipListMap<Integer, Target> targets = new ConcurrentSkipListMap<>();

    // 每次控制权变更都产生新对象。选择列表和预览按对象身份核对，防止同屏复用后串到别的任务。
    public record Target(DisplaySession session, Leased controller, String taskTitle) {
        public boolean controlled() {
            return controller != null;
        }
    }
    private final ScheduledExecutorService sweeper = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "display-lease-sweeper");
        thread.setDaemon(true);
        return thread;
    });

    private DisplaySessionPool() {
        lease = new DisplayLease<>(MAX_SCREENS, new DisplayLease.Factory<>() {
            @Override
            public DisplaySession create(String key) {
                DisplayProfile profile = requestedProfile;
                IDisplayService service = DisplayCapability.displayService();
                if (service == null) return null;
                int[] main = DisplaySession.mainMetrics();
                try {
                    // 蓝图托管屏被系统移除时保留内容，普通任务沿用销毁策略。
                    DisplaySession session = DisplaySession.create(service, profile, requestedPreset,
                            key.equals("managed") ? DisplayKeepAlivePolicy.keepUntilIdle() : DisplayKeepAlivePolicy.destroy(), main[0], main[1], main[2]);
                    AppLog.d(TAG, "建屏 displayId=" + session.getDisplayId() + "，参数 "
                            + session.getProfile().label() + " " + session.getWidth() + "×"
                            + session.getHeight() + "@" + session.getDensityDpi());
                    DisplayBootstrap.logInventory("建屏后");
                    return session;
                } catch (Throwable e) {
                    AppLog.e(TAG, "池化建屏失败，回退主屏", e);
                    return null;
                }
            }

            @Override
            public void destroy(String key, DisplaySession value) {
                if (key.startsWith(DisplayLease.NAMED)) named.remove(key.substring(DisplayLease.NAMED.length()), value);
                targets.remove(value.getDisplayId());
                try {
                    AppLog.d(TAG, "释放虚拟屏 displayId=" + value.getDisplayId() + "，参数 "
                            + value.getProfile().label());
                    value.release();
                } catch (Throwable e) {
                    AppLog.e(TAG, "释放池化虚拟屏失败", e);
                }
                DisplayBootstrap.logInventory("释放后");
            }
        }, SystemClock::elapsedRealtime);
        sweeper.scheduleWithFixedDelay(this::sweep, SWEEP_INTERVAL_MS, SWEEP_INTERVAL_MS, TimeUnit.MILLISECONDS);
        DisplayManager manager = (DisplayManager) MainApplication.getInstance().getSystemService(Context.DISPLAY_SERVICE);
        if (manager != null) manager.registerDisplayListener(new DisplayManager.DisplayListener() {
            @Override public void onDisplayAdded(int displayId) {}
            @Override public void onDisplayChanged(int displayId) {
                DisplaySession.refreshDisplay(displayId);
            }
            @Override public void onDisplayRemoved(int displayId) {
                DisplaySession.invalidateDisplay(displayId);
            }
        }, new Handler(Looper.getMainLooper()));
    }

    public static DisplaySessionPool getInstance() {
        synchronized (DisplaySessionPool.class) {
            if (instance == null) instance = new DisplaySessionPool();
            return instance;
        }
    }

    // 界面按逻辑 id 取快照，不持有租约，也不使用可能已复用的系统屏号。
    public Target namedTarget(String id) {
        DisplaySession session = named.get(id);
        if (session == null) return null;
        Target target = targets.get(session.getDisplayId());
        return isCurrent(target) && target.session() == session ? target : null;
    }

    public String namedId(DisplaySession session) {
        for (var entry : named.entrySet()) if (entry.getValue() == session) return entry.getKey();
        return null;
    }

    // 断连的手动屏没有到期时间，必须在申请前移除，避免永久占用名额。
    private void pruneNamed() {
        for (var entry : named.entrySet()) {
            if (!entry.getValue().isUsable()) lease.destroy(DisplayLease.NAMED + entry.getKey());
        }
    }

    // 明确指定的屏只能按 id 独占申请。默认应用只在首次创建时打开。
    public Leased acquireNamed(String id, long epoch, String title, boolean manual) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            ScreenConfig config = ScreenConfig.find(id);
            if (config == null) throw new BusyException("指定虚拟屏不存在，请重新选择");
            if (epoch != DisplayBootstrap.epoch()) return null;
            pruneNamed();
            Target current = namedTarget(id);
            if (current != null && current.controlled()) throw new BusyException(config.name + " 正由其他任务或窗口控制");
            if (current == null && !manual && !config.autoStart) throw new BusyException(config.name + " 未启动");
            IDisplayService service = DisplayCapability.displayService();
            if (service == null || !DisplayCapability.isApiSupported()) return null;
            // 自动启动应用不能从另一个正受控制的屏幕抢走窗口。
            if (current == null && !config.app.isEmpty()) {
                for (Target target : targets()) {
                    if (!target.controlled()) continue;
                    WindowTaskInfo top = service.topWindowTask(target.session().getDisplayId());
                    if (top != null && config.app.equals(top.packageName))
                        throw new BusyException("默认应用正在其他屏幕使用");
                }
            }
            requestedProfile = config.resolve();
            requestedPreset = DisplayFlags.clampPreset(config.flags < 0 ? SettingSaver.TASK_DISPLAY_FLAGS_PRESET.get() : config.flags);
            DisplayBootstrap.ensureClean(service);
            var item = lease.acquire(DisplayLease.NAMED + id, DisplaySessionPool::isAlive);
            if (item == null && lease.size() >= MAX_SCREENS) throw new BusyException();
            if (item == null) return null;
            named.put(id, item.value);
            Leased result = control(item, DisplayKeepAlivePolicy.keepUntilIdle(), title);
            if (!item.reused && !config.app.isEmpty()) {
                try {
                    if (!item.value.launch(config.app, () -> service.startApp(result.getDisplayId(), config.app) == IDisplayService.START_OK))
                        throw new BusyException("默认应用启动失败，请检查应用或修改屏幕配置");
                } catch (RuntimeException e) {
                    lease.destroy(item.key);
                    throw e;
                }
            }
            return result;
        }
    }

    // 关闭只作用于确认时的会话，不能抢占后来启动的任务。
    public void closeNamed(String id, Target expected) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (expected == null || expected != namedTarget(id) || expected.controlled())
                throw new BusyException("屏幕状态已变化，请刷新后重试");
            lease.destroy(DisplayLease.NAMED + id);
        }
    }

    // 配置修改后按本次保存时间重新计时，手动模式取消原倒计时。
    public void resetTimer(String id) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            ScreenConfig config = ScreenConfig.find(id);
            if (config != null) lease.retain(DisplayLease.NAMED + id,
                    config.lifetime == 0 ? 0 : config.lifetime == 1 ? 5 : config.minutes);
        }
    }

    public void cancelTimer(String id) {
        lease.retain(DisplayLease.NAMED + id, 0);
    }

    // 与任务申请共用生命周期锁，避免确认框打开期间启动的任务被误删配置。
    public void deleteConfig(String id) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (namedTarget(id) != null || id.equals(SettingSaver.DISPLAY_DEFAULT_ID.get()))
                throw new BusyException("屏幕已启动或被设为默认屏幕");
            ScreenConfig.delete(id);
        }
    }

    public long remaining(String id) {
        return lease.remaining(DisplayLease.NAMED + id);
    }

    // 只有无控制者的原会话可以交给操作窗口。
    public Leased takeControl(Target expected, long epoch, String title) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (epoch != DisplayBootstrap.epoch() || !isCurrent(expected) || expected.controlled()) return null;
            var item = lease.acquireAny(session -> session == expected.session() && isAlive(session));
            return item == null ? null : control(item, DisplayKeepAlivePolicy.keepUntilIdle(), title);
        }
    }

    // 自检共用会话，只有新建自己的屏时才执行改尺寸的探针。
    public Leased acquire(DisplayProfile profile, int flagsPreset, DisplayKeepAlivePolicy policy) {
        return acquireControl(profile, flagsPreset, policy, DisplayBootstrap.epoch(), true);
    }

    // 蓝图托管只使用新建的非销毁屏，不接手任务留下的屏。
    Leased acquireManaged(int preset, String taskTitle) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            pruneNamed();
            if (lease.size() >= MAX_SCREENS || lease.peek("managed") != null) throw new BusyException();
            requestedProfile = DisplayProfile.followMain();
            requestedPreset = DisplayFlags.clampPreset(preset);
            DisplayBootstrap.ensureClean(DisplayCapability.displayService());
            DisplayLease.Lease<DisplaySession> item = lease.acquire("managed", DisplaySessionPool::isAlive);
            if (item == null) return null;
            return control(item, DisplayKeepAlivePolicy.destroy(), taskTitle);
        }
    }

    // 任务需要独占控制，悬浮窗在已有控制者时可以降为只读预览。
    public Leased acquireControl(DisplayProfile profile, int flagsPreset, DisplayKeepAlivePolicy policy,
                                 long epoch, boolean allowMirror) {
        return acquireControl(profile, flagsPreset, policy, epoch, allowMirror, null);
    }

    // 每个根运行独占一块屏；镜像只增加原屏引用，不改变控制者。
    public Leased acquireControl(DisplayProfile profile, int flagsPreset, DisplayKeepAlivePolicy policy,
                                 long epoch, boolean allowMirror, String taskTitle) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (epoch != DisplayBootstrap.epoch()) return null;
            if (allowMirror) {
                var mirror = lease.acquireAny(session -> isAlive(session) && isControlled(session));
                if (mirror != null) return new Leased(mirror, DisplayKeepAlivePolicy.destroy(), false);
            }
            requestedProfile = profile == null ? DisplayProfile.followMain() : profile;
            requestedPreset = DisplayFlags.clampPreset(flagsPreset);
            DisplayBootstrap.ensureClean(DisplayCapability.displayService());
            DisplayLease.Lease<DisplaySession> item = lease.acquireExclusive(
                    requestedProfile.poolKey(requestedPreset), DisplaySessionPool::isAlive);
            if (item == null && lease.size() >= MAX_SCREENS) throw new BusyException();
            if (item == null) return null;
            if (item.reused) {
                AppLog.d(TAG, "复用虚拟屏 displayId=" + item.value.getDisplayId()
                        + "（实际参数 " + item.value.getProfile().label() + "，本次请求 "
                        + requestedProfile.label() + "）");
            }
            return control(item, policy, taskTitle);
        }
    }

    // 只读窗口只允许绑定用户选中的原会话，选中后屏被释放时不另建屏。
    public Leased acquireMirror(Target target, long epoch) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (epoch != DisplayBootstrap.epoch() || !isCurrent(target)) return null;
            var item = lease.acquireAny(session -> session == target.session() && isAlive(session));
            return item == null ? null : new Leased(item, DisplayKeepAlivePolicy.destroy(), false);
        }
    }

    // 召回只接手快照中的原留池屏。查栈期间发生过复用或释放时，不另建屏也不抢占新控制者。
    public Leased acquireRetained(Target target, long epoch) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (epoch != DisplayBootstrap.epoch() || !isCurrent(target) || target.controlled()) return null;
            var item = lease.acquireAny(session -> session == target.session() && isAlive(session));
            return item == null ? null : control(item, DisplayKeepAlivePolicy.destroy(), target.taskTitle());
        }
    }

    // 发布控制者时仅保存标题，不长期持有任务对象。
    private Leased control(DisplayLease.Lease<DisplaySession> item, DisplayKeepAlivePolicy policy, String title) {
        Leased owner = new Leased(item, policy == null ? DisplayKeepAlivePolicy.destroy() : policy, true);
        targets.put(owner.getDisplayId(), new Target(item.value, owner, title));
        return owner;
    }

    // 会话是否还能用：已释放/被标记失效/特权通道断开都不算
    private static boolean isAlive(DisplaySession session) {
        return session != null && session.isUsable() && DisplayCapability.hasDisplayService();
    }

    // 只用于判断进程中是否还有在用的屏。
    public DisplaySession peekLive() {
        return lease.peekLeased(DisplaySessionPool::isAlive);
    }

    public boolean hasLiveLease() {
        return peekLive() != null;
    }

    // 可选目标包含留池屏，不把失效会话交给界面。
    public List<Target> targets() {
        List<Target> result = new ArrayList<>();
        for (Target target : targets.values()) {
            if (target.session().isUsable()) result.add(target);
        }
        return result;
    }

    // 控制权变化后，旧条目立即失效。
    public boolean isCurrent(Target target) {
        return target != null && target.session().isUsable()
                && targets.get(target.session().getDisplayId()) == target;
    }

    // 主屏接管按运行绑定的屏号查找，不能使用其他任务的画面。
    public DisplaySession sessionFor(int displayId) {
        Target target = targets.get(displayId);
        return isCurrent(target) ? target.session() : null;
    }

    // 只有一个可用目标时才有无歧义的默认屏。
    public DisplaySession currentSession() {
        List<Target> available = targets();
        return available.size() == 1 ? available.get(0).session() : null;
    }

    public boolean isControlled(DisplaySession session) {
        Target target = session == null ? null : targets.get(session.getDisplayId());
        return target != null && target.session() == session && target.controlled();
    }

    // 同一块屏交给下个控制者后，旧租约的重复归还不得清掉新控制者。
    private boolean relinquish(Leased leased) {
        Target target = targets.get(leased.getDisplayId());
        if (target == null || target.controller() != leased) return false;
        targets.put(leased.getDisplayId(), new Target(leased.session, null, target.taskTitle()));
        return true;
    }

    // 归还（A3）：按策略销毁或留池；返回是否已销毁
    public boolean release(Leased leased) {
        if (leased == null) return false;
        return release(leased, leased.policy);
    }

    // 当前控制任务选择销毁时，结束同一会话的只读镜像与历史保留期限。
    public void releaseAfterTask(Leased leased) {
        if (leased == null) return;
        if (leased.policy.getMode() == DisplayKeepAlivePolicy.MODE_DESTROY && leased.controls) {
            destroyControlled(leased);
        } else {
            release(leased);
        }
    }

    // 原任务已到主屏时忽略旧保留期限，只销毁仍由本租约控制的源屏。
    public void destroyControlled(Leased leased) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (leased.item.key.startsWith(DisplayLease.NAMED)) {
                release(leased);
                return;
            }
            if (relinquish(leased) && lease.peek(leased.item.key) == leased.session) {
                lease.destroy(leased.item.key);
            }
        }
    }

    // 应用流转显式请求保留到空闲。
    public boolean releaseKeeping(Leased leased) {
        return release(leased, DisplayKeepAlivePolicy.keepUntilIdle());
    }

    // 撤销本次申请，已有租约的保留期限仍由屏池保留。
    public void cancel(Leased leased) {
        release(leased, DisplayKeepAlivePolicy.destroy());
    }

    private boolean release(Leased leased, DisplayKeepAlivePolicy policy) {
        if (leased == null) return false;
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            boolean owner = relinquish(leased);
            if (!leased.session.isUsable() && lease.peek(leased.item.key) == leased.session) {
                return lease.destroy(leased.item.key);
            }
            if (leased.item.key.startsWith(DisplayLease.NAMED)) {
                if (owner) {
                    ScreenConfig config = ScreenConfig.find(leased.item.key.substring(DisplayLease.NAMED.length()));
                    int minutes = config == null || config.lifetime == 0 ? 0 : config.lifetime == 1 ? 5 : config.minutes;
                    lease.retain(leased.item.key, minutes);
                }
                return lease.release(leased.item, DisplayLease.POLICY_DESTROY, 0);
            }
            return lease.release(leased.item, policy.leasePolicy(), policy.getMinutes());
        }
    }

    public void destroyAll() {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            lease.destroyAll();
        }
    }

    public int size() {
        return lease.size();
    }

    public int max() {
        return lease.max();
    }

    // 屏池变更回调：设置页「并发虚拟屏上限」角标据此实时刷新。
    // 回调可能在任务线程/回收线程触发，UI 侧自行切主线程；不要回调里再调本类。
    public void addOnChangedListener(Runnable listener) {
        lease.addChangeListener(listener);
    }

    public void removeOnChangedListener(Runnable listener) {
        lease.removeChangeListener(listener);
    }

    // 池里仍被租用/留池的屏对应的会话（自检汇总用）
    public int admittedCount() {
        return lease.leasedCount();
    }

    private void sweep() {
        try {
            synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
                pruneNamed();
                for (DisplaySession session : lease.sweep(this::canRecycle)) {
                    AppLog.d(TAG, "回收超时虚拟屏 displayId=" + session.getDisplayId());
                }
            }
        } catch (Throwable e) {
            AppLog.e(TAG, "虚拟屏超时回收失败", e);
        }
    }

    // 屏上还有正在运行的应用时不回收（否则会把正在出声的 App 一起杀掉）
    private boolean canRecycle(DisplaySession session) {
        if (session == null || !session.isUsable()) return true;
        IDisplayService service = DisplayCapability.displayService();
        if (service == null) return true;
        try {
            String id = namedId(session);
            ScreenConfig config = id == null ? null : ScreenConfig.find(id);
            if (config != null && config.lifetime == 2) return true;
            return service.topTaskId(session.getDisplayId()) <= 0;
        } catch (Throwable e) {
            return true;
        }
    }
}
