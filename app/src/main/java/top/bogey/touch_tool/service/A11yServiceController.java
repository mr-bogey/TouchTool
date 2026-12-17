package top.bogey.touch_tool.service;

import android.app.ActivityManager;
import android.app.ApplicationStartInfo;
import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;

import com.google.android.accessibility.selecttospeak.SelectToSpeakService;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;

// 前台、进程重建和系统解绑共用一个恢复队列，手动重启也走同一套读写流程。
public class A11yServiceController {
    private static final String TAG = "无障碍服务";
    private static final String ENABLED_SERVICES = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
    private static final long RECONNECT_GRACE_MS = 1500;
    private static final long HEAL_COOLDOWN_MS = 10_000;
    private static final ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "tt-a11y"));
    private static final MinuteCheck minuteCheck = new MinuteCheck(worker, () -> {
        // 健康时只读内存，不查询系统设置、不写日志。
        if (!connected()) scheduleRestart(MainApplication.getInstance(), false);
    });
    private static CompletableFuture<Void> pending = CompletableFuture.completedFuture(null);
    private static final AtomicBoolean working = new AtomicBoolean();
    private static volatile long nextHealAt;
    private static volatile boolean mainOpened;

    // 只操作清单声明的组件，不把同包的旧类名当成本服务。
    public static String selfComponent(Context context) {
        return context.getPackageName() + "/" + SelectToSpeakService.class.getName();
    }

    // 主动关掉功能或自动重启时，已经排队的恢复也要取消。
    private static boolean autoEnabled() {
        return SettingSaver.APP_AUTO_RESTART_SERVICE.get() && SettingSaver.APP_SERVICE.get()
                && !SettingSaver.APP_SERVICE_MANUAL_OFF.get();
    }

    // 进程启动可能已排队，主界面打开时让同一次检查也能处理强停后的缺项。
    public static void onMainOpened(Context context) {
        mainOpened = true;
        scheduleRestart(context);
    }

    // 只为仍获系统授权、开启自动恢复的服务登记后台检查，读写设置与重绑串行。
    public static void syncBackgroundCheck(Context context) {
        Context app = context.getApplicationContext();
        worker.execute(() -> {
            boolean enabled = autoEnabled();
            boolean bound = connected();
            String current = enabled && !bound ? new Access(app).read() : null;
            if (enabled && !bound && current == null) return;
            boolean needed = needsBackgroundCheck(enabled, bound, current, selfComponent(app));
            minuteCheck.setEnabled(needed);
            A11yRecoveryJob.sync(app, needed);
        });
    }

    // 复用恢复线程，不设唤醒闹钟。固定延迟避免休眠或线程繁忙后补跑积压的检查。
    static final class MinuteCheck {
        private final ScheduledExecutorService executor;
        private final Runnable check;
        private ScheduledFuture<?> future;

        MinuteCheck(ScheduledExecutorService executor, Runnable check) {
            this.executor = executor;
            this.check = check;
        }

        // 只在恢复线程调用，多次同步不能重置周期或重复排队。
        void setEnabled(boolean enabled) {
            if (!enabled) {
                if (future != null) future.cancel(false);
                future = null;
            } else if (future == null || future.isDone()) {
                future = executor.scheduleWithFixedDelay(check, 1, 1, TimeUnit.MINUTES);
            }
        }
    }

    // 只有已连接或仍在系统启用列表中的服务可以由后台任务恢复。
    static boolean needsBackgroundCheck(boolean enabled, boolean bound, String current, String component) {
        return enabled && (bound || (current != null && contains(current, component)));
    }

    // 进程重建、前台服务和系统任务共用一次检查，系统任务需要等到重试结束。
    public static CompletableFuture<Void> scheduleRestart(Context context) {
        return scheduleRestart(context, true);
    }

    // 分钟检查发现掉线时只尝试一次，复用已有恢复流程，不额外安排第二次重试。
    private static synchronized CompletableFuture<Void> scheduleRestart(Context context, boolean allowRetry) {
        if (!autoEnabled() || connected()) return CompletableFuture.completedFuture(null);
        if (!pending.isDone()) return pending;
        if (working.get()) return CompletableFuture.completedFuture(null);
        pending = new CompletableFuture<>();
        scheduleCheck(context.getApplicationContext(), pending, allowRetry);
        return pending;
    }

    // 给系统自行重连的机会，第一次失败后在冷却期结束时再检查一次。
    private static void scheduleCheck(Context app, CompletableFuture<Void> check, boolean allowRetry) {
        long delay = Math.max(RECONNECT_GRACE_MS, nextHealAt - SystemClock.elapsedRealtime());
        worker.schedule(() -> {
            try {
                if (autoEnabled() && !connected() && !restart(app, true) && allowRetry) {
                    scheduleCheck(app, check, false);
                    return;
                }
                check.complete(null);
            } catch (RuntimeException e) {
                AppLog.e(TAG, "后台连接检查失败", e);
                check.completeExceptionally(e);
            }
        }, delay, TimeUnit.MILLISECONDS);
    }

    // 手动按钮也使用专用队列；如果已在重绑，排到后面只核对结果。
    public static void restartAsync(Context context, BooleanResultCallback callback) {
        Context app = context.getApplicationContext();
        long generation = MainAccessibilityService.connectionGeneration;
        worker.execute(() -> {
            boolean restored = connected() && generation != MainAccessibilityService.connectionGeneration;
            callback.onResult(restored || restart(app));
        });
    }

    // 手动重启允许补回未启用的组件，调用方在后台等待真实连接结果。
    public static boolean restart(Context context) {
        return restart(context, false);
    }

    // 同一次重启引起的 onUnbind 和 onDestroy 不再安排下一轮重启。
    private static boolean restart(Context context, boolean automatic) {
        if (!working.compareAndSet(false, true)) return false;
        try {
            Access access = new Access(context);
            if (automatic) nextHealAt = SystemClock.elapsedRealtime() + HEAL_COOLDOWN_MS;
            long generation = MainAccessibilityService.connectionGeneration;
            if (!rebind(access, selfComponent(context), automatic)) return false;
            long deadline = SystemClock.elapsedRealtime() + 5000;
            while (SystemClock.elapsedRealtime() < deadline) {
                if (connected() && generation != MainAccessibilityService.connectionGeneration) return true;
                SystemClock.sleep(100);
            }
            // 慢启动时仍可能收到 onServiceConnected，超时也必须保留系统授权。
            AppLog.e(TAG, "等待无障碍连接超时，保留启用状态");
            return false;
        } catch (RuntimeException e) {
            AppLog.e(TAG, "重绑失败", e);
            return false;
        } finally {
            working.set(false);
        }
    }

    // 系统可能在读配置期间自行连上，真正移除前再核对一次。
    static boolean rebind(Access access, String component, boolean automatic) {
        String current = access.read();
        if (current == null) return false;
        if (!contains(current, component)) {
            // 强停会移除组件。确认重开后重读一次，保留检查期间其它服务的变化。
            if (automatic) {
                if (!access.canRestoreAfterStop()) return false;
                current = access.read();
                if (current == null || contains(current, component) || !access.needsRepair()) return false;
            }
            return access.write(append(current, component));
        }
        if (automatic && !access.needsRepair()) return false;
        if (!access.write(removeComponent(current, component))) return false;
        access.awaitRemoval();
        // 解绑期间其它应用也可能改动列表，每次只向最新值补回本组件。
        for (int attempt = 0; attempt < 3; attempt++) {
            if (attempt > 0) access.pause();
            String latest = access.read();
            if (latest == null) continue;
            if (contains(latest, component) || access.write(append(latest, component))) return true;
        }
        AppLog.e(TAG, "恢复无障碍启用列表失败");
        return false;
    }

    // 整项匹配，避免把同名组件的其它安装包算进来。
    private static boolean contains(String current, String component) {
        for (String item : current.split(":")) {
            if (item.equals(component)) return true;
        }
        return false;
    }

    private static String append(String current, String component) {
        return current.isEmpty() ? component : current + ":" + component;
    }

    // 从启用列表里去掉指定组件。
    public static String removeComponent(String current, String component) {
        if (current == null || current.isEmpty()) return "";
        StringBuilder builder = new StringBuilder();
        for (String item : current.split(":")) {
            if (item.isEmpty() || item.equals(component)) continue;
            if (builder.length() > 0) builder.append(':');
            builder.append(item);
        }
        return builder.toString();
    }

    private static boolean connected() {
        MainAccessibilityService service = MainApplication.getInstance().getService();
        return service != null && service.isConnected();
    }

    // 隔离系统设置和等待操作，便于模拟不同 ROM 的解绑时序。
    static class Access {
        private final Context context;

        Access(Context context) {
            this.context = context;
        }

        boolean needsRepair() {
            return autoEnabled() && !connected();
        }

        // 只在上次已连接、未正常解绑且本进程尚未连过时补启。Android 15 起再核对强停标记。
        boolean canRestoreAfterStop() {
            if (!mainOpened || MainAccessibilityService.connectionGeneration != 0
                    || !SettingSaver.APP_SERVICE_LAST_CONNECTED.get()) return false;
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return true;
            ActivityManager manager = context.getSystemService(ActivityManager.class);
            // HyperOS 的冷启动记录可能为 pid=0，只看本应用最新一次启动，避免命中旧的强停记录。
            for (ApplicationStartInfo start : manager.getHistoricalProcessStartReasons(1)) {
                return start.wasForceStopped() && context.getPackageName().equals(start.getProcessName());
            }
            return false;
        }

        // 掉线时本地本来就没有连接，仍需等系统处理移除通知，避免两次写入被合并。
        void awaitRemoval() {
            long deadline = SystemClock.elapsedRealtime() + 2000;
            pause();
            while (connected() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(100);
        }

        void pause() {
            SystemClock.sleep(400);
        }

        String read() {
            try {
                String current = Settings.Secure.getString(context.getContentResolver(), ENABLED_SERVICES);
                return current == null ? "" : current;
            } catch (RuntimeException e) {
                AppLog.e(TAG, "读无障碍配置失败", e);
                return null;
            }
        }

        // 优先直接写，服务销毁时可能同时关闭 root / Shizuku 会话。
        boolean write(String value) {
            try {
                if (AppUtil.canWriteSecureSettings(context)
                        && Settings.Secure.putString(context.getContentResolver(), ENABLED_SERVICES, value)) {
                    return true;
                }
            } catch (RuntimeException e) {
                AppLog.e(TAG, "写无障碍配置失败", e);
            }
            try {
                ISuperUser superUser = SuperUser.getInstance();
                if (superUser.isValid()) {
                    String quoted = "'" + value.replace("'", "'\\''") + "'";
                    CmdResult result = superUser.runCommand("settings put secure enabled_accessibility_services " + quoted);
                    return result != null && result.getResult();
                }
            } catch (RuntimeException e) {
                AppLog.e(TAG, "特权通道写无障碍配置失败", e);
            }
            return false;
        }
    }
}
