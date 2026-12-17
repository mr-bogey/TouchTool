package top.bogey.touch_tool.service.display;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

// 只看本次启动时确认的系统任务，其他同包窗口不能代替它。
public record TakeoverSnapshot(Position position, String bounds) {
    public enum Position { ON_SCREEN, IN_USE, FREEFORM, AWAY, HOLD, UNKNOWN }

    private static final Pattern SCREEN = Pattern.compile("^Display #(\\d+) \\(activities from top to bottom\\):");
    private static final Pattern TASK = Pattern.compile("^\\* Task\\{[^#]*#(\\d+)\\b");
    private static final TakeoverSnapshot UNKNOWN = new TakeoverSnapshot(Position.UNKNOWN, "");

    // 同一次栈快照同时检查两块屏，避免两次查询之间任务已经迁移。
    public static TakeoverSnapshot read(String dump, int displayId, int taskId, String pkg) {
        if (dump == null || displayId <= 0 || taskId <= 0 || pkg == null) return UNKNOWN;
        int screen = -1;
        boolean windowTree = false;
        boolean target = false, mainVisible = false, obscured = false, otherInstance = false;
        String bounds = "";
        Position position = Position.UNKNOWN;
        for (String raw : dump.split("\n")) {
            String line = raw.trim();
            // HyperOS 在活动列表后再次输出所有屏的窗口树，任务头不能重复算到最后一屏。
            // 部分 ROM 将下一屏标题直接接在 mImeWindow 行尾。
            int headerAt = line.indexOf("Display: mDisplayId=");
            if (headerAt >= 0) {
                windowTree = true;
                screen = line.substring(headerAt).matches("Display: mDisplayId=0\\b.*") ? 0 : -1;
                target = false;
                continue;
            }
            if (line.startsWith("Display #")) {
                windowTree = false;
                Matcher header = SCREEN.matcher(line);
                screen = header.find() ? Integer.parseInt(header.group(1)) : -1;
                target = false;
                continue;
            }
            if (screen != 0 && screen != displayId) continue;
            if (!windowTree && line.startsWith("* Task{")) {
                Matcher match = TASK.matcher(line);
                boolean sameApp = pkg.equals(TaskDumpParser.taskPackage(line));
                target = match.find() && Integer.parseInt(match.group(1)) == taskId && sameApp;
                boolean visible = line.contains("visible=true");
                if (screen == 0 && visible) {
                    mainVisible = true;
                    if (line.contains("type=recents") || transientWindow(line)) obscured = true;
                    if (!target && sameApp) otherInstance = true;
                }
                if (!target) continue;
                if (screen == displayId) {
                    position = visible ? Position.ON_SCREEN : Position.UNKNOWN;
                    continue;
                }
                int mode = TaskDumpParser.windowingModeOf(line);
                if (mode == WindowTaskInfo.MODE_FREEFORM) {
                    position = Position.FREEFORM;
                } else if (mode != WindowTaskInfo.MODE_FULLSCREEN) {
                    position = Position.HOLD;
                } else if (visible || line.contains("visibleRequested=true")) {
                    position = Position.IN_USE;
                } else if (line.contains("visible=false")) {
                    position = Position.AWAY;
                }
            } else if (screen == 0) {
                if (target && line.startsWith("mBounds=")) bounds = line;
                if (target && (line.contains("mInSplitScreen=true") || line.contains("mDragResizing=true")
                        || line.contains("isDragResizing=true"))) position = Position.HOLD;
                if ((line.startsWith("mCurrentFocus=") || line.startsWith("mFocusedApp=")
                        || line.startsWith("topResumedActivity=")) && transientWindow(line)) obscured = true;
                if (line.startsWith("mRecentsAnimationController=") && !line.endsWith("=null")) obscured = true;
            }
        }
        if (otherInstance) return new TakeoverSnapshot(Position.HOLD, "");
        if (obscured && position != Position.ON_SCREEN && position != Position.UNKNOWN) {
            return new TakeoverSnapshot(Position.HOLD, "");
        }
        if (position == Position.AWAY && !mainVisible) return UNKNOWN;
        return new TakeoverSnapshot(position, bounds);
    }

    // 通知栏、控制中心、权限页和最近任务都不能证明用户已经切走。
    private static boolean transientWindow(String line) {
        return line.contains("com.android.systemui") || line.contains("NotificationShade")
                || line.contains("ControlCenter") || line.contains("RecentsActivity")
                || line.contains("GrantPermissionsActivity") || line.contains("permissioncontroller")
                || line.contains("InputMethod") || line.contains("mCurrentFocus=null");
    }
}
