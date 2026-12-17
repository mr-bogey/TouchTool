package top.bogey.touch_tool.service.display;

import android.os.Handler;
import android.os.Looper;
import android.view.Display;

import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.app.MainScreenWatch;
import top.bogey.touch_tool.utils.app.SmallWindowWatch;

/**
 * App 侧的任务栈事件桥（H1）。
 * 特权进程的 TaskStackListener 变化 → ITaskStackCallback → 这里转到主线程，
 * 复用已有的「主屏占用暂停/切走恢复」与「小窗检测」逻辑，补一条事件驱动入口；
 * 注册失败时保持无障碍事件 + 1 秒轮询兜底，不改变原有行为。
 */
public final class TaskStackBridge {
    private static final String TAG = "虚拟屏";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object LOCK = new Object();

    private static IDisplayService service;
    private static boolean registered;
    private static String lastKey;

    private static final ITaskStackCallback CALLBACK = new ITaskStackCallback.Stub() {
        @Override
        public void onTaskStackChanged(int displayId, int taskId, String packageName, String activityName) {
            MAIN.post(() -> dispatch(displayId, taskId, packageName, activityName));
        }

        @Override
        public void onTaskEvent(int taskId, boolean restartFromHome) {
            MAIN.post(() -> {
                AppTakeoverController.changed();
                AppTakeoverController.restartAttempt(taskId, restartFromHome);
                MainScreenWatch.onWindowsChanged();
            });
        }
    };

    private TaskStackBridge() {
    }

    public static void start(IDisplayService target) {
        if (target == null) return;
        synchronized (LOCK) {
            if (registered && service == target) return;
            if (registered && service != null) {
                try {
                    service.unregisterTaskStackListener(CALLBACK);
                } catch (Throwable ignored) {
                }
            }
            service = target;
            registered = false;
            lastKey = null;
            try {
                target.registerTaskStackListener(CALLBACK);
                registered = true;
                AppLog.d(TAG, "任务栈事件已接入");
            } catch (Throwable e) {
                AppLog.e(TAG, "任务栈事件接入失败，继续用无障碍/轮询", e);
            }
        }
    }

    public static void stop() {
        synchronized (LOCK) {
            if (registered && service != null) {
                try {
                    service.unregisterTaskStackListener(CALLBACK);
                } catch (Throwable ignored) {
                }
            }
            registered = false;
            service = null;
            lastKey = null;
        }
    }

    public static boolean isActive() {
        synchronized (LOCK) {
            return registered;
        }
    }

    private static void dispatch(int displayId, int taskId, String packageName, String activityName) {
        if (!isActive()) return;
        if (packageName == null || packageName.isEmpty()) return;
        // 同一栈顶只处理一次；系统会在一次切换里连续发多次，避免重复暂停/恢复
        String key = displayId + "|" + taskId + "|" + packageName + "|" + activityName;
        synchronized (LOCK) {
            if (key.equals(lastKey)) return;
            lastKey = key;
        }
        AppLog.d(TAG, "任务栈事件 display=" + displayId + " task=" + taskId
                + " pkg=" + packageName + " activity=" + activityName);
        // 主屏栈顶才是「用户在主屏打开/离开目标 App」的依据；副屏事件只刷新小窗检测
        if (displayId == Display.DEFAULT_DISPLAY) {
            DisplaySession.onAppWindow(displayId, packageName);
            MainScreenWatch.onWindowsChanged();
            AppTakeoverController.changed();
        }
        SmallWindowWatch.onWindowsChanged();
    }
}
