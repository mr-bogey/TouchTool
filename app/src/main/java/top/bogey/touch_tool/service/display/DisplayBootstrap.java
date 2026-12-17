package top.bogey.touch_tool.service.display;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.view.Display;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.ThreadUtil;

/**
 * 虚拟屏启动对账与一键释放：
 * - 屏由特权进程（Shizuku UserService / Root 助手）持有，App 进程重启后旧屏可能还在；
 *   新进程第一次建屏前先清理残留，避免「每启动一次就多一块屏」。
 * - 一键释放要能从 UI 拿到真实结果；同时给正在运行的任务一个「释放代次」，
 *   防止任务下一次取屏又把刚释放的屏建回来。
 */
public final class DisplayBootstrap {
    private static final String TAG = "虚拟屏";
    // 与 ShizukuService / RootDisplayBinder 里的建屏名保持一致
    public static final String DISPLAY_NAME_SHIZUKU = "touch-tool";
    public static final String DISPLAY_NAME_ROOT = "touch-tool-root";
    private static final String DISPLAY_NAME_PREFIX = "touch-tool";

    private static final AtomicLong EPOCH = new AtomicLong(1);
    static final Object LIFECYCLE_LOCK = new Object();
    private static final Object CLEAN_LOCK = new Object();
    // 本进程已经成功建过屏后不再做启动清理，避免把当前正在用的屏当成残留释放掉
    private static volatile boolean CREATED_IN_PROCESS = false;
    // 同一个显示服务实例只做一次启动清理；服务断开后清空，下次重连会再对账一次
    private static final Map<IDisplayService, Boolean> CLEANED =
            Collections.synchronizedMap(new IdentityHashMap<>());

    private DisplayBootstrap() {
    }

    // 任务运行开始时记下代次；一键释放后，旧任务不再自动重建虚拟屏
    public static long epoch() {
        return EPOCH.get();
    }

    // 特权通道重连：允许下一轮启动对账
    public static void onChannelLost() {
        DisplaySession.invalidateAll();
        TaskStackBridge.stop();
        synchronized (CLEAN_LOCK) {
            CLEANED.clear();
            CREATED_IN_PROCESS = false;
        }
    }

    // 建屏成功后标记：本进程已有正在使用的屏，后续不再把同服务的屏当残留清理
    public static void markDisplayCreated() {
        CREATED_IN_PROCESS = true;
    }

    // 特权通道连上后异步对账，避免阻塞启动主线程
    public static void onChannelConnected(IDisplayService service) {
        if (service == null) return;
        ThreadUtil.execute(() -> {
            ensureClean(service);
            top.bogey.touch_tool.utils.audio.AppMuter.recover();
            TaskStackBridge.start(service);
            AppTakeoverController.changed();
        });
    }

    // 建屏前对账：当前服务实例第一次调用时释放旧进程留下的屏；
    // 池里还有正在租用的屏时一律跳过，避免把任务正在用的屏一起释放（表现为「建好又消失、又多一块」）
    public static void ensureClean(IDisplayService service) {
        if (service == null || CREATED_IN_PROCESS) return;
        if (DisplaySessionPool.getInstance().hasLiveLease()) return;
        synchronized (CLEAN_LOCK) {
            if (CLEANED.containsKey(service)) return;
            try {
                int released = service.releaseAllDisplays();
                if (released < 0) {
                    AppLog.e(TAG, "启动清理残留失败：显示服务不可用");
                    return;
                }
                int remaining = countTouchToolDisplays();
                CLEANED.put(service, Boolean.TRUE);
                if (released > 0 || remaining != 0) {
                    AppLog.d(TAG, "启动清理残留虚拟屏 released=" + released
                            + " remaining=" + remaining);
                }
                logInventory("启动清理后");
            } catch (Throwable e) {
                AppLog.e(TAG, "启动清理残留虚拟屏异常", e);
            }
        }
    }

    /**
     * 一键释放：先递增代次阻止运行中的任务重建，再清空进程内池、释放特权进程里的屏，
     * 最后枚举系统真实屏给 UI 一个可校验的结果。
     */
    public static ReleaseResult releaseAll(IDisplayService service) {
        synchronized (AppTakeoverController.class) {
            boolean managed = AppTakeoverController.hasScreen();
            if (!AppTakeoverController.beforeRelease(service)) {
                return new ReleaseResult(-2, countTouchToolDisplays(), service != null);
            }
            synchronized (LIFECYCLE_LOCK) {
                ReleaseResult result = releaseAllLocked(service);
                if (managed && result.released >= 0) {
                    return new ReleaseResult(result.released + 1, result.remaining, result.channelAvailable);
                }
                return result;
            }
        }
    }

    // 与屏池申请串行，释放之后旧代次不能再发布会话。
    private static ReleaseResult releaseAllLocked(IDisplayService service) {
        long epoch = EPOCH.incrementAndGet();
        // 先让进程内会话失效，防止运行中的任务在服务释放后仍拿着旧 displayId 下发动作
        DisplaySession.invalidateAll();
        int released = 0;
        if (service != null) {
            try {
                // 再让特权服务释放所有屏：它同时覆盖任务屏与窗口化屏，返回值就是真实数量
                released = service.releaseAllDisplays();
            } catch (Throwable e) {
                AppLog.e(TAG, "释放全部虚拟屏失败", e);
                released = -1;
            }
            if (released >= 0) {
                synchronized (CLEAN_LOCK) {
                    CLEANED.put(service, Boolean.TRUE);
                }
            }
        }
        // 最后清进程内池（此时服务端已释放，releaseDisplay 是幂等的空操作）
        DisplaySessionPool.getInstance().destroyAll();
        int remaining = countTouchToolDisplays();
        AppLog.d(TAG, "一键释放虚拟屏 epoch=" + epoch + " released=" + released
                + " remaining=" + remaining);
        logInventory("一键释放后");
        return new ReleaseResult(released, remaining, service != null);
    }

    /**
     * 数系统里仍存在的本应用虚拟屏（Shizuku/Root 两种命名）。
     * 返回 -1 表示拿不到 DisplayManager；返回 0 表示没有残留。
     */
    public static int countTouchToolDisplays() {
        try {
            Context context = MainApplication.getInstance();
            if (context == null) return -1;
            DisplayManager manager =
                    (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            if (manager == null) return -1;
            int count = 0;
            for (Display display : manager.getDisplays()) {
                if (display == null) continue;
                if (isTouchToolDisplay(display.getName())) count++;
            }
            return count;
        } catch (Throwable e) {
            AppLog.e(TAG, "读取系统虚拟屏数量失败", e);
            return -1;
        }
    }

    // 是否本应用建的屏（Shizuku/Root 两个命名都以 touch-tool 开头）
    public static boolean isTouchToolDisplay(String name) {
        return name != null && name.startsWith(DISPLAY_NAME_PREFIX);
    }

    // 打一行「系统里现在有几块本应用的屏、各是多少分辨率」：出现多块屏时据此定位是谁建的
    public static void logInventory(String reason) {
        try {
            Context context = MainApplication.getInstance();
            if (context == null) return;
            DisplayManager manager =
                    (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            if (manager == null) return;
            StringBuilder builder = new StringBuilder();
            int count = 0;
            for (Display display : manager.getDisplays()) {
                if (display == null || !isTouchToolDisplay(display.getName())) continue;
                android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
                display.getRealMetrics(metrics);
                if (count > 0) builder.append('、');
                builder.append('#').append(display.getDisplayId())
                        .append(' ').append(metrics.widthPixels).append('×').append(metrics.heightPixels);
                count++;
            }
            AppLog.d(TAG, "虚拟屏清单[" + reason + "] " + count + " 块"
                    + (count == 0 ? "" : "：" + builder));
        } catch (Throwable e) {
            AppLog.e(TAG, "读取虚拟屏清单失败", e);
        }
    }

    public static final class ReleaseResult {
        public final int released;
        public final int remaining;
        public final boolean channelAvailable;

        ReleaseResult(int released, int remaining, boolean channelAvailable) {
            this.released = released;
            this.remaining = remaining;
            this.channelAvailable = channelAvailable;
        }
    }
}
