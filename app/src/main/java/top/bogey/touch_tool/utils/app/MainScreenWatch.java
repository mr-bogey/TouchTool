package top.bogey.touch_tool.utils.app;

import android.app.KeyguardManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentHashMap;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.TaskRunnable.TakeoverState;
import top.bogey.touch_tool.service.display.DisplayCapability;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.DisplaySessionPool;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.service.display.TakeoverSnapshot;
import top.bogey.touch_tool.service.display.TakeoverSnapshot.Position;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.ThreadUtil;

// 每个根任务独立维护接管状态。窗口事件只发起复查，工作线程按任务与屏号核对。
public final class MainScreenWatch {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ConcurrentHashMap<TaskRunnable, MainScreenWatch> ACTIVE = new ConcurrentHashMap<>();
    private final TaskRunnable task;
    private final String pkg;
    private final int taskId;
    private final int screen;
    private final TakeoverPolicy policy = new TakeoverPolicy();
    private final Runnable check = this::inspect;
    private final Runnable timeout = this::stopOnTimeout;
    private final Runnable clearSuccess = () -> state(TakeoverState.NONE);
    private boolean busy;
    private boolean dirty;
    private boolean manualOverride;
    private boolean returned;
    private long guardUntil;
    private long scheduled;
    private int frameFloor = -1;
    private Position previous;

    private MainScreenWatch(TaskRunnable task, String pkg, int taskId, int screen) {
        this.task = task;
        this.pkg = pkg;
        this.taskId = taskId;
        this.screen = screen;
    }

    // 只绑定确认过的系统任务，准备中的临时屏和其他同包实例不参与。
    public static void attach(TaskRunnable task, String name, int id, int screen) {
        MAIN.post(() -> {
            if (!task.ownsDisplayTask(name, id, screen)) return;
            MainScreenWatch previous = ACTIVE.get(task);
            if (previous != null) previous.close();
            if (id <= 0) {
                task.addLog("未确认目标任务编号，跳过自动接管");
                return;
            }
            MainScreenWatch watch = new MainScreenWatch(task, name, id, screen);
            ACTIVE.put(task, watch);
            watch.schedule(300);
        });
    }

    public static void detach(TaskRunnable task) {
        MAIN.post(() -> {
            MainScreenWatch watch = ACTIVE.get(task);
            if (watch != null) watch.close();
        });
    }

    private boolean valid() {
        return ACTIVE.get(task) == this && task.ownsDisplayTask(pkg, taskId, screen);
    }

    private void close() {
        if (!ACTIVE.remove(task, this)) return;
        MAIN.removeCallbacks(check);
        MAIN.removeCallbacks(timeout);
        MAIN.removeCallbacks(clearSuccess);
        state(TakeoverState.NONE);
        task.setMainTakeoverPaused(false);
    }

    // 无障碍与任务栈事件合并；切换不同应用、通知栏弹出等都不直接恢复任务。
    public static void onWindowsChanged() {
        for (MainScreenWatch watch : ACTIVE.values()) {
            if (watch.busy) watch.dirty = true;
            else watch.schedule(300);
        }
    }

    // 提前到来的事件可以缩短轮询间隔，但不推迟已排队的检查。
    private void schedule(long delay) {
        if (!valid()) {
            close();
            return;
        }
        long when = Math.max(guardUntil, SystemClock.uptimeMillis() + Math.max(0, delay));
        if (scheduled != 0 && scheduled <= when) return;
        MAIN.removeCallbacks(check);
        scheduled = when;
        MAIN.postAtTime(check, when);
    }

    private static boolean interactive() {
        MainApplication app = MainApplication.getInstance();
        PowerManager power = app.getSystemService(PowerManager.class);
        KeyguardManager lock = app.getSystemService(KeyguardManager.class);
        return power != null && power.isInteractive() && lock != null && !lock.isKeyguardLocked();
    }

    private TakeoverSnapshot snapshot(IDisplayService service) {
        CmdResult dump = service == null ? null : service.runCommandOnDisplay(0, "dumpsys activity activities");
        String output = dump != null && dump.getResult() ? dump.getOutput() : null;
        TakeoverSnapshot result = TakeoverSnapshot.read(output, screen, taskId, pkg);
        if ((result.position() == Position.AWAY || result.position() == Position.FREEFORM)
                && output.contains("com.miui.home") && browsingRecents()) {
            return new TakeoverSnapshot(Position.HOLD, "");
        }
        return result;
    }

    // HyperOS 的最近任务和桌面共用 Launcher，任务栈无法区分，补查可见的清理按钮。
    private static boolean browsingRecents() {
        return launcherSurface() == LauncherSurface.RECENTS;
    }

    public enum LauncherSurface { WORKSPACE, RECENTS, UNKNOWN }

    // 蓝图托管只接受明确的桌面节点；旧的自动移回策略仍仅排除最近任务。
    public static LauncherSurface launcherSurface() {
        var service = MainApplication.getInstance().getService();
        if (service == null) return LauncherSurface.UNKNOWN;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null || !"com.miui.home".equals(String.valueOf(root.getPackageName()))) return LauncherSurface.UNKNOWN;
        // HyperOS 的虚拟节点按 id 查询会返回空，按层遍历少量节点，避免扫描整棵桌面树。
        ArrayDeque<AccessibilityNodeInfo> nodes = new ArrayDeque<>();
        nodes.add(root);
        for (int seen = 0; seen < 100 && !nodes.isEmpty(); seen++) {
            AccessibilityNodeInfo node = nodes.removeFirst();
            String id = node.getViewIdResourceName();
            if ("com.miui.home:id/clearAnimView".equals(id) && node.isVisibleToUser()) return LauncherSurface.RECENTS;
            if ("com.miui.home:id/workspace".equals(id) && node.isVisibleToUser()) return LauncherSurface.WORKSPACE;
            for (int i = 0; i < node.getChildCount() && seen + nodes.size() < 100; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) nodes.addLast(child);
            }
        }
        return LauncherSurface.UNKNOWN;
    }

    // 主屏占用时才启用秒级轮询；息屏不执行 dumpsys。
    private void inspect() {
        scheduled = 0;
        if (!valid()) {
            close();
            return;
        }
        if (busy) {
            dirty = true;
            return;
        }
        if (!interactive()) {
            if (task.isMainTakeoverPaused()) hold();
            return;
        }
        busy = true;
        ThreadUtil.execute(() -> {
            try {
                TakeoverSnapshot result = snapshot(DisplayCapability.displayService());
                MAIN.post(() -> accept(result));
            } catch (RuntimeException e) {
                AppLog.e("虚拟屏", "接管窗口查询失败", e);
                MAIN.post(() -> accept(null));
            }
        });
    }

    private void accept(TakeoverSnapshot result) {
        busy = false;
        if (!valid()) {
            close();
            return;
        }
        if (dirty) {
            dirty = false;
            schedule(300);
        }
        if (!interactive() || result == null || result.position() == Position.UNKNOWN) {
            if (task.isMainTakeoverPaused()) hold();
            return;
        }
        Position pos = result.position();
        if (previous != pos) {
            AppLog.d("虚拟屏", "接管任务 #" + taskId + "，屏 " + screen + "，位置 " + pos);
            previous = pos;
        }
        if (manualOverride) {
            if (pos == Position.IN_USE || pos == Position.FREEFORM || pos == Position.HOLD) return;
            manualOverride = false;
        }
        if (pos == Position.ON_SCREEN) {
            // 搬入前的主屏窗口事件可能迟到。以核对过任务号的实际落点恢复本屏的声音归属。
            DisplaySession.onAppWindow(screen, pkg);
            if (task.isMainTakeoverPaused() && !failed()) move(result);
            return;
        }
        if (failed()) return;
        if (!task.isMainTakeoverPaused() && pos == Position.AWAY && !enabled(pos)) return;
        if (!task.isMainTakeoverPaused()) {
            MAIN.removeCallbacks(clearSuccess);
            task.setMainTakeoverPaused(true);
            DisplaySession.onAppWindow(0, pkg);
            task.addLog("目标应用已在主屏，暂停任务并等待接管");
            Toast.makeText(MainApplication.getInstance(), "主屏正在使用目标应用，任务已暂停", Toast.LENGTH_SHORT).show();
            int minutes = SettingSaver.TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT.get();
            if (minutes > 0) MAIN.postDelayed(timeout, minutes * 60_000L);
            if (returned && policy.repeatedReturn(SystemClock.uptimeMillis())) {
                state(TakeoverState.BLOCKED);
                task.addLog("30 秒内应用连续 3 次回到主屏，自动接管已暂停");
                return;
            }
            returned = false;
        }
        if (pos == Position.AWAY && !enabled(pos)) {
            // 保留未启用自动移回时的切走继续行为，不主动干预主屏。
            finish(false);
            return;
        }
        if (!enabled(pos)) {
            hold();
            return;
        }
        long now = SystemClock.uptimeMillis();
        int seconds = pos == Position.FREEFORM ? SettingSaver.TASK_DISPLAY_SMALL_WINDOW_DELAY.get()
                : SettingSaver.TASK_DISPLAY_AUTO_MOVE_DELAY.get();
        long due = policy.waitUntil(result, seconds, now);
        if (due > now) {
            task.setTakeoverState(pos == Position.FREEFORM ? TakeoverState.FREEFORM : TakeoverState.AWAY, due);
            schedule(Math.min(1000, due - now));
        } else {
            move(result);
        }
    }

    private boolean failed() {
        return task.getTakeoverState() == TakeoverState.FAILED || task.getTakeoverState() == TakeoverState.BLOCKED;
    }

    private boolean enabled(Position pos) {
        return (pos == Position.FREEFORM && SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.get())
                || (pos == Position.AWAY && SettingSaver.TASK_DISPLAY_AUTO_MOVE_BACK.get());
    }

    // 状态不明确、分屏、键盘或权限弹窗都重新等待，不沿用旧倒计时。
    private void hold() {
        if (failed()) return;
        policy.cancel();
        state(TakeoverState.OCCUPIED);
        schedule(1000);
    }

    // 两个开关共用唯一搬移入口。命令前再核对任务、窗口位置、开关和锁屏状态。
    private void move(TakeoverSnapshot expected) {
        busy = true;
        MAIN.removeCallbacks(check);
        scheduled = 0;
        state(expected.position() == Position.ON_SCREEN ? TakeoverState.FRAME : TakeoverState.MOVING);
        ThreadUtil.execute(() -> {
            try {
                IDisplayService service = DisplayCapability.displayService();
                DisplaySession session = DisplaySessionPool.getInstance().sessionFor(screen);
                if (service == null || session == null || session.getDisplayId() != screen) {
                    MAIN.post(() -> retry("特权通道或虚拟屏已断开"));
                    return;
                }
                boolean moving = expected.position() != Position.ON_SCREEN;
                if (moving) frameFloor = session.takeoverFrameVersion();
                if (!valid() || !expected.equals(snapshot(service)) || !interactive()
                        || (moving && !enabled(expected.position()))) {
                    MAIN.post(this::recheck);
                    return;
                }
                if (moving) task.reclaimDisplayTask(service, pkg, taskId, screen);
                confirm(service, session);
            } catch (RuntimeException e) {
                AppLog.e("虚拟屏", "接管异常", e);
                MAIN.post(() -> retry("特权操作失败"));
            }
        });
    }

    // 即使搬移命令返回失败也核对落点。已搬入时只等画面，不重复调用搬移。
    private void confirm(IDisplayService service, DisplaySession session) {
        long deadline = SystemClock.uptimeMillis() + TakeoverPolicy.CONFIRM_MS;
        boolean arrived = false;
        do {
            if (!valid() || !interactive()) {
                MAIN.post(this::recheck);
                return;
            }
            if (!arrived && snapshot(service).position() == Position.ON_SCREEN) {
                arrived = true;
                DisplaySession.onAppWindow(screen, pkg);
                MAIN.post(() -> {
                    if (valid()) state(TakeoverState.FRAME);
                });
            }
            if (arrived && session.hasTakeoverFrame(frameFloor)) {
                boolean confirmed = snapshot(service).position() == Position.ON_SCREEN;
                MAIN.post(() -> {
                    if (valid() && confirmed && interactive()) finish(true);
                    else recheck();
                });
                return;
            }
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        String detail = arrived ? "未取得有效画面" : "未确认目标任务已到虚拟屏";
        MAIN.post(() -> retry(detail));
    }

    private void recheck() {
        busy = false;
        dirty = false;
        if (valid()) hold();
        else close();
    }

    private void retry(String detail) {
        busy = false;
        dirty = false;
        if (!valid()) {
            close();
            return;
        }
        long now = SystemClock.uptimeMillis();
        long due = policy.retry(now);
        task.addLog("自动移回失败：" + detail + (due < 0 ? "，保持暂停" : "，稍后重试"));
        if (due < 0) {
            state(TakeoverState.FAILED);
        } else {
            state(TakeoverState.OCCUPIED);
            guardUntil = due;
            schedule(due - now);
        }
    }

    private void finish(boolean moved) {
        busy = false;
        dirty = false;
        MAIN.removeCallbacks(timeout);
        policy.cancel();
        frameFloor = -1;
        returned = moved;
        if (moved) {
            task.clearDisplayFailure();
            guardUntil = SystemClock.uptimeMillis() + TakeoverPolicy.GUARD_MS;
        }
        task.setMainTakeoverPaused(false);
        state(task.isForcePaused() ? TakeoverState.NONE : TakeoverState.RESUMED);
        MAIN.postDelayed(clearSuccess, 1500);
        task.addLog((moved ? "已确认虚拟屏目标和画面" : "已离开主屏应用")
                + (task.isForcePaused() ? "，保留手动暂停" : "，任务继续"));
        if (moved) schedule(TakeoverPolicy.GUARD_MS);
    }

    private void state(TakeoverState value) {
        task.setTakeoverState(value, 0);
    }

    private void stopOnTimeout() {
        if (!valid() || !task.isMainTakeoverPaused()) return;
        task.addLog("主屏占用超时，自动取消任务");
        task.stop();
    }

    // 失败与保护状态点击重试，搬移期间禁止绕过确认。用户明确点继续时保留手动暂停。
    public static boolean resume(TaskRunnable task) {
        MainScreenWatch watch = ACTIVE.get(task);
        if (watch == null || !watch.valid()) return false;
        TakeoverState state = task.getTakeoverState();
        if (state == TakeoverState.MOVING || state == TakeoverState.FRAME) return false;
        if (state == TakeoverState.AWAY || state == TakeoverState.FREEFORM) {
            watch.policy.expedite();
            watch.schedule(0);
            return true;
        }
        watch.policy.reset();
        if (watch.failed()) {
            watch.state(TakeoverState.OCCUPIED);
            watch.schedule(0);
        } else {
            watch.manualOverride = true;
            watch.finish(false);
        }
        return true;
    }
}
