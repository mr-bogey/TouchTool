package top.bogey.touch_tool.service.display;

import android.os.SystemClock;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.service.display.DisplaySessionPool.Leased;
import top.bogey.touch_tool.service.display.DisplaySessionPool.Target;
import top.bogey.touch_tool.service.display.TaskDumpParser.AppWindow;

// 所有跨进程调用在后台执行。移动时同时租住源屏、目标屏，最后以目标任务栈为准。
public final class ScreenApps {
    private ScreenApps() {}

    private static DisplaySessionPool pool() { return DisplaySessionPool.getInstance(); }

    private static IDisplayService service() {
        IDisplayService service = DisplayCapability.displayService();
        if (service == null) throw new IllegalStateException("请先连接 Root 或 Shizuku");
        return service;
    }

    private static String dump() {
        var result = service().runCommandOnDisplay(0, "dumpsys activity activities");
        if (result == null || !result.getResult() || result.getOutput() == null || !result.getOutput().contains("Display #0 "))
            throw new IllegalStateException("无法读取应用窗口，请检查特权通道");
        return result.getOutput();
    }

    public static List<AppWindow> windows() {
        return TaskDumpParser.windows(dump(), android.os.Process.myUid() / 100000,
                MainApplication.getInstance().getPackageName());
    }

    // 只借用用户选中的原会话，拒绝已易主的屏幕。
    private static Leased lock(Target target) {
        if (target == null) return null;
        Leased lease = pool().takeControl(target, DisplayBootstrap.epoch(), "应用管理");
        if (lease == null) throw new IllegalStateException("屏幕已变化或正在使用，请刷新后重试");
        return lease;
    }

    // 打开应用后确认目标屏，避免将系统拒绝副屏启动误报为成功。
    public static void open(Target target, String pkg) {
        Leased lease = lock(target);
        try {
            if (lease == null || !lease.session.launch(pkg,
                    () -> service().startApp(lease.getDisplayId(), pkg) == IDisplayService.START_OK))
                throw new IllegalStateException("无法在此屏幕启动应用，请检查其他屏幕是否正在使用");
            long deadline = SystemClock.elapsedRealtime() + 2000;
            do {
                if (windows().stream().anyMatch(app -> app.display() == lease.getDisplayId()
                        && app.pkg().equals(pkg) && app.visible())) return;
                SystemClock.sleep(150);
            } while (SystemClock.elapsedRealtime() < deadline);
            throw new IllegalStateException("目标屏幕未确认应用窗口");
        } finally {
            pool().release(lease);
        }
    }

    // 主屏用 null 表示，非主屏必须有可核验的会话。
    public static void move(AppWindow app, Target source, Target destination, boolean park) {
        if ((source == null ? 0 : source.session().getDisplayId()) != app.display())
            throw new IllegalStateException("来源屏幕已变化");
        Leased from = lock(source);
        try {
            Leased to = lock(destination);
            try {
                int display = to == null ? 0 : to.getDisplayId();
                if (display == app.display()) throw new IllegalStateException("应用已在目标屏幕");
                if (windows().stream().noneMatch(it -> it.display() == app.display() && it.task() == app.task()
                        && it.pkg().equals(app.pkg()))) throw new IllegalStateException("原应用窗口已变化");
                if ((from != null && !from.session.isUsable()) || (to != null && !to.session.isUsable()))
                    throw new IllegalStateException("虚拟屏已经失效");
                service().moveTaskToDisplay(app.task(), display);
                long deadline = SystemClock.elapsedRealtime() + 2000;
                do {
                    if (TaskDumpParser.containsTask(dump(), display, app.task())) {
                        DisplaySession.onAppWindow(display, app.pkg());
                        if (park && display == 0) {
                            var context = MainApplication.getInstance();
                            // 从管理页移回并停放，只恢复本工具的任务栈。
                            android.app.ActivityManager manager = context.getSystemService(android.app.ActivityManager.class);
                            for (var task : manager.getAppTasks()) {
                                var info = task.getTaskInfo();
                                if (info.topActivity != null && info.topActivity.getClassName().endsWith(".ScreenActivity")) {
                                    task.moveToFront();
                                    break;
                                }
                            }
                        }
                        return;
                    }
                    SystemClock.sleep(150);
                } while (SystemClock.elapsedRealtime() < deadline);
                throw new IllegalStateException("未确认移动成功，请刷新窗口列表");
            } finally {
                pool().release(to);
            }
        } finally {
            pool().release(from);
        }
    }
}
