package top.bogey.touch_tool.service.display;

import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.os.SystemClock;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.ManagedTaskSnapshot.Target;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.app.MainScreenWatch;

// 只有蓝图卡片能开始托管。蓝图结束后仅保留原任务的召回监听，归还屏幕后停止。
public final class AppTakeoverController {
    private static final String TAG = "应用托管";
    private static final Runnable CHECK = AppTakeoverController::inspect;
    private static final Runnable EVENT_CHECK = () -> {
        Watcher.HANDLER.removeCallbacks(CHECK);
        inspect();
    };
    private static volatile Session current;
    private static int missing;

    public record Result(boolean success, String detail) {}
    private record Session(Target target, String launcher, DisplaySessionPool.Leased lease) {}

    private AppTakeoverController() {}

    // 没有托管会话时不创建线程。
    private static class Watcher {
        static final Handler HANDLER;
        static {
            HandlerThread thread = new HandlerThread("display-recall");
            thread.start();
            HANDLER = new Handler(thread.getLooper());
        }
    }

    private static boolean interactive() {
        MainApplication app = MainApplication.getInstance();
        return app.getSystemService(PowerManager.class).isInteractive()
                && !app.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private static String resolveHome() {
        var info = MainApplication.getInstance().getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
        return info == null || info.activityInfo == null ? null : info.activityInfo.packageName;
    }

    private static String dump(IDisplayService service) {
        if (service == null) return null;
        var result = service.runCommandOnDisplay(0, "dumpsys activity activities");
        return result != null && result.getResult() ? result.getOutput() : null;
    }

    private static ManagedTaskSnapshot read(IDisplayService service, Session session) {
        return ManagedTaskSnapshot.read(dump(service), session.launcher(), session.target(), session.lease().getDisplayId());
    }

    // 最近任务与桌面共用 Launcher 时必须看到桌面工作区。
    private static boolean homeConfirmed(String launcher) {
        return !"com.miui.home".equals(launcher)
                || MainScreenWatch.launcherSurface() == MainScreenWatch.LauncherSurface.WORKSPACE;
    }

    private static Result failed(String detail) {
        return new Result(false, detail);
    }

    // 退出事件可能早于桌面动画。先锁定原任务，等待期间不持有屏池锁。
    public static Result run(TaskRunnable task, String pkg, boolean recall, int delay) {
        if (pkg == null || pkg.isEmpty()) return failed("请指定应用或连接「触发界面」");
        if (!DisplayCapability.isAvailable()) return failed("需要 Android 11 及以上和 Root 或 Shizuku");
        if (task.isCurrentInterrupt() || !interactive()) return failed("任务已停止或主屏已锁定");
        try {
            IDisplayService service = DisplayCapability.displayService();
            if (recall) return recall(task, service, pkg);
            if (task.getDisplayId() != 0) return failed("请在主屏执行托管卡");
            String launcher = resolveHome();
            TaskInfoSummary info = TaskInfoSummary.getInstance();
            var home = info.getPackageActivity();
            var last = info.getLastPackageActivity();
            if (launcher == null || home == null || !launcher.equals(home.packageName())
                    || last == null || !pkg.equals(last.packageName())) {
                return failed("未从指定应用直接返回桌面");
            }
            long epoch = DisplayBootstrap.epoch();
            var initial = ManagedTaskSnapshot.locate(dump(service), launcher, android.os.Process.myUid() / 100_000, pkg);
            if (initial == null || !initial.primary() || initial.otherApp()) return failed("无法确认唯一的主屏全屏任务");
            task.sleep(Math.max(0, Math.min(10_000, delay)));
            return host(task, service, initial.target(), launcher, home, epoch);
        } catch (RuntimeException e) {
            AppLog.e(TAG, "托管操作异常", e);
            return failed("托管操作失败，请检查特权连接和原任务位置");
        }
    }

    // 切到其他应用又返回时即使包名相同，桌面事件对象也已经更换。
    private static boolean stillHome(TaskRunnable task, String launcher, TaskInfoSummary.PackageActivity home, long epoch) {
        return !task.isCurrentInterrupt() && !task.isForcePaused() && interactive()
                && epoch == DisplayBootstrap.epoch() && TaskInfoSummary.getInstance().getPackageActivity() == home
                && homeConfirmed(launcher);
    }

    // 一键释放、托管、召回按同一顺序取锁。未确认画面时先尝试回滚。
    private static synchronized Result host(TaskRunnable task, IDisplayService service, Target target,
                                            String launcher, TaskInfoSummary.PackageActivity home, long epoch) {
        if (current != null) return failed("已有应用正在托管");
        if (!stillHome(task, launcher, home, epoch)) return failed("已离开桌面或任务已停止");
        var state = ManagedTaskSnapshot.read(dump(service), launcher, target, -1);
        if (state == null || !state.away()) return failed("未确认桌面或原任务已改变");
        DisplaySessionPool.Leased lease;
        try {
            lease = DisplaySessionPool.getInstance().acquireManaged(SettingSaver.TASK_DISPLAY_FLAGS_PRESET.get(),
                    task.getTask().getTitle());
        } catch (DisplaySessionPool.BusyException e) {
            return failed(e.getMessage());
        }
        if (lease == null) return failed("未能创建托管屏");
        Session session = new Session(target, launcher, lease);
        boolean requested = false;
        boolean confirmed = false;
        try {
            int flags = lease.session.getActualFlags();
            if (flags == 0 || (flags & DisplayFlags.DESTROY_CONTENT_ON_REMOVAL) != 0) {
                return failed("系统未提供可保留应用的虚拟屏");
            }
            state = read(service, session);
            if (state == null || !state.away() || !stillHome(task, launcher, home, epoch)) {
                return failed("移屏前桌面或原任务已改变");
            }
            int screen = lease.getDisplayId();
            int floor = lease.session.takeoverFrameVersion();
            lease.session.beginTask(false);
            current = session;
            requested = true;
            service.moveTaskToDisplay(target.id(), screen);
            long limit = SystemClock.uptimeMillis() + 2000;
            do {
                if (task.isCurrentInterrupt() || !interactive()) break;
                state = read(service, session);
                if (state != null && state.active()) break;
                if (state != null && state.hosted() && lease.session.hasTakeoverFrame(floor)) {
                    DisplaySession.onAppWindow(screen, target.pkg());
                    confirmed = true;
                    return new Result(true, "已托管任务 #" + target.id() + "，虚拟屏 " + screen);
                }
                SystemClock.sleep(100);
            } while (SystemClock.uptimeMillis() < limit);
            return failed("未确认托管画面，已尝试召回");
        } finally {
            if (!requested) {
                DisplaySessionPool.getInstance().releaseAfterTask(lease);
            } else {
                if (!confirmed) beforeRelease(service);
                if (current != null) changed();
            }
        }
    }

    // 手动召回必须指定与托管时一致的应用，不能拿另一任务的屏。
    private static synchronized Result recall(TaskRunnable task, IDisplayService service, String pkg) {
        if (current == null || !current.target().pkg().equals(pkg)) return failed("该应用没有本卡托管的任务");
        if (task.isCurrentInterrupt() || !beforeRelease(service)) return failed("未确认原任务已回主屏，已保留托管屏");
        return new Result(true, "已将原任务召回主屏");
    }

    // 召回只移动同一系统任务，落点以实际任务栈为准。
    private static boolean restore(IDisplayService service) {
        if (current == null) return true;
        var state = read(service, current);
        if (state == null) return false;
        if (state.primary()) return true;
        if (!interactive() || !state.hosted()) return false;
        service.moveTaskToDisplay(current.target().id(), 0);
        long limit = SystemClock.uptimeMillis() + 2000;
        do {
            state = read(service, current);
            if (state != null && state.primary()) return true;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < limit);
        return false;
    }

    private static void clear() {
        Session old = current;
        current = null;
        missing = 0;
        if (old == null) return;
        Watcher.HANDLER.removeCallbacks(CHECK);
        Watcher.HANDLER.removeCallbacks(EVENT_CHECK);
        old.lease().session.endTask();
        DisplaySessionPool.getInstance().releaseAfterTask(old.lease());
    }

    static boolean hasScreen() {
        return current != null;
    }

    static synchronized boolean beforeRelease(IDisplayService service) {
        try {
            if (!restore(service)) return false;
            clear();
            return true;
        } catch (RuntimeException e) {
            AppLog.e(TAG, "释放前未能确认应用位置", e);
            return false;
        }
    }

    // 主屏事件只加速回收，未执行卡片时不读取应用和任务栈。
    public static void changed() {
        // 连续事件只合并，不推迟已排队的复查。
        if (current == null || Watcher.HANDLER.hasCallbacks(EVENT_CHECK)) return;
        Watcher.HANDLER.postDelayed(EVENT_CHECK, 200);
    }

    private static synchronized void inspect() {
        if (current == null) return;
        try {
            if (!current.lease().session.isUsable()) {
                clear();
                return;
            }
            if (!interactive()) return;
            var state = read(DisplayCapability.displayService(), current);
            missing = state != null && state.missing() ? missing + 1 : 0;
            if ((state != null && state.primary()) || missing >= 2) clear();
        } catch (RuntimeException e) {
            AppLog.e(TAG, "复查托管位置失败", e);
        } finally {
            if (current != null && !Watcher.HANDLER.hasCallbacks(CHECK)) {
                Watcher.HANDLER.postDelayed(CHECK, 2500);
            }
        }
    }

    // 部分桌面只重新激活副屏上的任务。只处理当前会话、桌面可见的重启事件。
    public static void restartAttempt(int id, boolean homeVisible) {
        Session session = current;
        if (session == null || session.target().id() != id || !homeVisible) return;
        Watcher.HANDLER.post(() -> {
            synchronized (AppTakeoverController.class) {
                if (current != session || !interactive()) return;
                try {
                    var service = DisplayCapability.displayService();
                    var state = read(service, session);
                    if (state != null && state.home() && homeConfirmed(session.launcher())) beforeRelease(service);
                } catch (RuntimeException e) {
                    AppLog.e(TAG, "桌面召回失败", e);
                }
            }
        });
    }
}
