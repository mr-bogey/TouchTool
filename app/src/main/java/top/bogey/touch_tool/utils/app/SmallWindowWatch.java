package top.bogey.touch_tool.utils.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Display;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.start.ApplicationFreeformStartAction;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.display.DisplayCapability;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.service.display.WindowTaskInfo;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.ThreadUtil;

// 小窗检测（P1/P2）：主屏窗口变化时查询特权侧“顶部可见任务的窗口模式”，
// 只负责小窗触发卡。自动接管单独按系统任务 ID 查询，避免遗漏非焦点窗口。
public final class SmallWindowWatch {
    private static final String TAG = "虚拟屏";
    private static final long COALESCE_MS = 300;
    private static final long POLL_MS = 1_000;
    private static final long TRIGGER_TASK_CACHE_MS = 3_000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final SmallWindowTracker TRACKER = new SmallWindowTracker();

    private static boolean checkScheduled;
    private static boolean polling;
    private static boolean querying;
    private static long lastTriggerCheckAt;
    private static boolean lastHasTriggerTasks;
    private static String lastLoggedInfo;
    // 服务刚连上时特权通道可能还没就绪，基线查询为空；短时间内不把「已存在的小窗」当成刚进入
    private static long suppressEnterUntil;

    private SmallWindowWatch() {
    }

    // 无障碍服务连接：先读一次当前状态作为基线（不补触发，避免服务重连时重启任务），再按需轮询
    public static void onServiceConnected() {
        suppressEnterUntil = System.currentTimeMillis() + 2_000;
        ThreadUtil.execute(() -> {
            WindowTaskInfo info = query();
            MAIN.post(() -> {
                TRACKER.reset(info);
                lastLoggedInfo = null;
                if (needsWatch()) schedulePoll();
            });
        });
    }

    public static void onServiceDisconnected() {
        MAIN.post(() -> {
            checkScheduled = false;
            stopPoll();
            TRACKER.reset(null);
            TaskInfoSummary.getInstance().onFreeformExit();
        });
    }

    // 主屏窗口变化：合并 300ms 后查一次；频繁窗口事件不会各查一遍
    public static void onWindowsChanged() {
        requestCheck();
    }

    private static void requestCheck() {
        if (checkScheduled) return;
        checkScheduled = true;
        MAIN.postDelayed(SmallWindowWatch::check, COALESCE_MS);
    }

    private static void check() {
        checkScheduled = false;
        if (!needsWatch()) {
            stopPoll();
            return;
        }
        if (!isInteractive()) {
            schedulePoll();
            return;
        }
        if (querying) return;
        querying = true;
        ThreadUtil.execute(() -> {
            WindowTaskInfo info = query();
            MAIN.post(() -> {
                querying = false;
                handle(info);
                if (needsWatch()) schedulePoll();
                else stopPoll();
            });
        });
    }

    private static WindowTaskInfo query() {
        try {
            IDisplayService service = DisplayCapability.displayService();
            if (service == null) return null;
            return service.topWindowTask(Display.DEFAULT_DISPLAY);
        } catch (Throwable e) {
            AppLog.e(TAG, "查询主屏窗口模式失败", e);
            return null;
        }
    }

    private static void handle(WindowTaskInfo info) {
        try {
            // 只在窗口信息变化时记一行，排查「小窗检测不生效」时先看这里
            String infoKey = info == null ? "无"
                    : info.packageName + " mode=" + info.windowingMode;
            if (!infoKey.equals(lastLoggedInfo)) {
                lastLoggedInfo = infoKey;
                AppLog.d(TAG, "小窗检测：" + infoKey);
            }
            SmallWindowTracker.Event event = TRACKER.update(info);
            if (event == SmallWindowTracker.Event.ENTER
                    && System.currentTimeMillis() < suppressEnterUntil) {
                // 先把基线更新到新状态；这次不算用户主动进入，既不触发卡片也不自动搬屏
                AppLog.d(TAG, "服务刚连接，跳过本次小窗触发：" + TRACKER.getCurrentPackage());
                return;
            }
            if (event == SmallWindowTracker.Event.ENTER) {
                String packageName = TRACKER.getCurrentPackage();
                AppLog.d(TAG, "检测到小窗 freeform：" + packageName);
                TaskInfoSummary.getInstance().onFreeformEnter(packageName,
                        info == null ? null : info.activityName);
            } else if (event == SmallWindowTracker.Event.EXIT) {
                TaskInfoSummary.getInstance().onFreeformExit();
            }
        } catch (Throwable e) {
            AppLog.e(TAG, "处理小窗状态失败", e);
        }
    }

    // 是否需要盯着窗口：有触发卡任务，或功能层开关打开且有暂停中的任务
    private static boolean needsWatch() {
        return hasTriggerTasks();
    }

    private static boolean hasTriggerTasks() {
        long now = System.currentTimeMillis();
        if (now - lastTriggerCheckAt < TRIGGER_TASK_CACHE_MS) return lastHasTriggerTasks;
        lastTriggerCheckAt = now;
        try {
            lastHasTriggerTasks = !TaskSaver.getInstance()
                    .getTasks(ApplicationFreeformStartAction.class).isEmpty();
        } catch (Throwable e) {
            lastHasTriggerTasks = false;
        }
        return lastHasTriggerTasks;
    }

    private static void schedulePoll() {
        if (polling) return;
        polling = true;
        MAIN.postDelayed(SmallWindowWatch::poll, POLL_MS);
    }

    private static void poll() {
        polling = false;
        if (!needsWatch()) return;
        requestCheck();
    }

    private static void stopPoll() {
        polling = false;
        MAIN.removeCallbacks(SmallWindowWatch::poll);
    }

    private static boolean isInteractive() {
        try {
            Context context = MainApplication.getInstance();
            if (context == null) return true;
            PowerManager manager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            return manager == null || manager.isInteractive();
        } catch (Throwable e) {
            return true;
        }
    }
}
