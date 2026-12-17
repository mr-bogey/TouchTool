package top.bogey.touch_tool.service.display;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// dumpsys activity activities 的轻量解析：取指定屏顶部可见任务的包名（主屏占用检查用）
public final class TaskDumpParser {
    // 任务行格式：* Task{...#51 type=standard A=10194:pkg U=0 visible=true ...}
    private static final Pattern TASK_PACKAGE = Pattern.compile("A=\\d+:([^\\s}]+)");
    // 桌面任务没有 A=，可能带 I=组件
    private static final Pattern TASK_COMPONENT = Pattern.compile("I=([^\\s}/]+)/");
    // 任务头里的任务 id：#51
    private static final Pattern TASK_ID = Pattern.compile("\\* Task\\{[^#]*#(\\d+)");
    private static final Pattern DISPLAY_HEADER = Pattern.compile("Display #(\\d+) \\(activities from top to bottom\\):");
    // 任务头里的窗口模式：mode=fullscreen / mode=freeform / mode=multi-window ...
    private static final Pattern TASK_MODE = Pattern.compile("\\bmode=([A-Za-z0-9_-]+)");
    // 顶层 Activity：topResumedActivity=ActivityRecord{... u0 pkg/.Activity t51}
    private static final Pattern TASK_TOP_ACTIVITY =
            Pattern.compile("topResumedActivity=ActivityRecord\\{[^}]*?\\s([\\w.]+)/([^\\s}]+)");

    private TaskDumpParser() {
    }

    // 指定屏顶部可见任务的窗口信息（P0）：取第一条 visible=true 的任务头，解析包名/任务 id/窗口模式；
    // 找不到任务或 dump 为空返回 null（调用方按「未知」处理，不触发小窗逻辑）
    public static WindowTaskInfo topWindowTask(String dump, int displayId) {
        if (dump == null || dump.isEmpty()) return null;
        String header = "Display #" + displayId + " (activities from top to bottom):";
        boolean inDisplay = false;
        String[] lines = dump.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String trimmed = lines[i].trim();
            if (trimmed.contains("Display: mDisplayId=")) break;
            if (trimmed.startsWith("Display #")) {
                inDisplay = trimmed.equals(header);
                continue;
            }
            if (!inDisplay || !trimmed.startsWith("* Task{") || !trimmed.contains("visible=true")) continue;
            // topResumedActivity 通常在任务头后面几行；没取到就留空，不影响包名/模式判定
            String activityName = null;
            for (int j = i + 1; j < lines.length; j++) {
                String next = lines[j].trim();
                if (next.startsWith("* Task{") || next.startsWith("Display #")
                        || next.startsWith("Display: mDisplayId=")) break;
                Matcher matcher = TASK_TOP_ACTIVITY.matcher(next);
                if (matcher.find()) {
                    activityName = matcher.group(2);
                    break;
                }
            }
            return new WindowTaskInfo(taskPackage(trimmed), activityName,
                    taskIdOf(trimmed), windowingModeOf(trimmed));
        }
        return null;
    }

    // 指定屏当前 topResumedActivity 的组件名（pkg/Activity）：停放后恢复用户原来的前台用
    public static String topResumedComponent(String dump, int displayId) {
        if (dump == null || dump.isEmpty()) return null;
        String header = "Display #" + displayId + " (activities from top to bottom):";
        boolean inDisplay = false;
        for (String line : dump.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.contains("Display: mDisplayId=")) break;
            if (trimmed.startsWith("Display #")) {
                inDisplay = trimmed.equals(header);
                continue;
            }
            if (!inDisplay) continue;
            Matcher matcher = TASK_TOP_ACTIVITY.matcher(trimmed);
            if (matcher.find()) return matcher.group(1) + "/" + matcher.group(2);
        }
        return null;
    }

    // 把任务头的 mode= 文本映射成 WindowTaskInfo.MODE_*：小窗=freeform，分屏=multi-window，画中画=pinned
    public static int windowingModeOf(String taskLine) {
        if (taskLine == null) return WindowTaskInfo.MODE_UNKNOWN;
        Matcher matcher = TASK_MODE.matcher(taskLine);
        return matcher.find() ? windowingModeOfRaw(matcher.group(1)) : WindowTaskInfo.MODE_UNKNOWN;
    }

    public static int windowingModeOfRaw(String raw) {
        if (raw == null) return WindowTaskInfo.MODE_UNKNOWN;
        return switch (raw) {
            case "fullscreen" -> WindowTaskInfo.MODE_FULLSCREEN;
            case "freeform" -> WindowTaskInfo.MODE_FREEFORM;
            case "multi-window", "multi_window", "split-screen", "split_screen" -> WindowTaskInfo.MODE_MULTI_WINDOW;
            case "pinned" -> WindowTaskInfo.MODE_PINNED;
            default -> WindowTaskInfo.MODE_UNKNOWN;
        };
    }

    private static int taskIdOf(String taskLine) {
        Matcher matcher = TASK_ID.matcher(taskLine);
        if (!matcher.find()) return -1;
        try {
            return Integer.parseInt(matcher.group(1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static String topVisiblePackage(String dump, int displayId) {
        if (dump == null || dump.isEmpty()) return null;
        String header = "Display #" + displayId + " (activities from top to bottom):";
        boolean inDisplay = false;
        for (String line : dump.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.contains("Display: mDisplayId=")) break;
            if (trimmed.startsWith("Display #")) {
                inDisplay = trimmed.equals(header);
                continue;
            }
            if (!inDisplay) continue;
            if (!trimmed.startsWith("* Task{")) continue;
            if (!trimmed.contains("visible=true")) continue;
            // 只看该屏第一个可见任务；没有包名（桌面）就按组件取，避免把下面的后台任务当成顶部
            Matcher matcher = TASK_PACKAGE.matcher(trimmed);
            if (matcher.find()) return matcher.group(1);
            Matcher component = TASK_COMPONENT.matcher(trimmed);
            if (component.find()) return component.group(1);
            return null;
        }
        return null;
    }

    // 指定屏上某个包的任务 id（D2 切屏用）：优先可见任务，找不到返回 -1
    public static int topTaskIdOfPackage(String dump, int displayId, String packageName) {
        if (dump == null || dump.isEmpty() || packageName == null) return -1;
        String header = "Display #" + displayId + " (activities from top to bottom):";
        boolean inDisplay = false;
        int fallback = -1;
        for (String line : dump.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.contains("Display: mDisplayId=")) break;
            if (trimmed.startsWith("Display #")) {
                inDisplay = trimmed.equals(header);
                continue;
            }
            if (!inDisplay || !trimmed.startsWith("* Task{")) continue;
            String taskPackage = taskPackage(trimmed);
            if (!packageName.equals(taskPackage)) continue;
            Matcher matcher = TASK_ID.matcher(trimmed);
            if (!matcher.find()) continue;
            int taskId;
            try {
                taskId = Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException e) {
                continue;
            }
            if (trimmed.contains("visible=true")) return taskId;
            if (fallback < 0) fallback = taskId;
        }
        return fallback;
    }

    private static final Pattern HISTORY_APP = Pattern.compile(
            "\\* Hist\\s+#\\d+: ActivityRecord\\{[^}]*? u(\\d+) ([\\w.]+)/[^}]*? t(\\d+)[ }]");
    public record AppWindow(int display, int task, String pkg, boolean visible) {}

    // 只列本用户的独立标准窗口。跳过嵌套、桌面和 dump 末尾重复的窗口树。
    public static java.util.List<AppWindow> windows(String dump, int user, String host) {
        java.util.List<AppWindow> windows = new java.util.ArrayList<>();
        if (dump == null) return windows;
        int display = -1;
        String[] lines = dump.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String raw = lines[i];
            String line = raw.trim();
            if (line.contains("Display: mDisplayId=")) break;
            if (line.startsWith("Display #")) {
                Matcher header = DISPLAY_HEADER.matcher(line);
                display = -1;
                if (header.matches()) {
                    try { display = Integer.parseInt(header.group(1)); }
                    catch (NumberFormatException ignored) { }
                }
            }
            if (display < 0 || raw.indexOf('*') != 2 || !line.startsWith("* Task{")
                    || !line.contains(" U=" + user + " ") || !line.contains("type=standard ")
                    || line.contains("rootTaskId=")) continue;
            String pkg = taskPackage(line);
            int id = taskIdOf(line);
            // Task 的 A= 可能是自定义 affinity，优先采用同用户、同任务的顶部 Activity。
            for (int j = i + 1; j < lines.length; j++) {
                String detail = lines[j].trim();
                if (detail.startsWith("* Task{") || detail.startsWith("Display")) break;
                if (!detail.startsWith("* Hist")) continue;
                Matcher actual = HISTORY_APP.matcher(detail);
                if (actual.find() && actual.group(1).equals(String.valueOf(user))
                        && actual.group(3).equals(String.valueOf(id))) pkg = actual.group(2);
                break;
            }
            if (id > 0 && pkg != null && !pkg.equals(host) && !pkg.equals("ui.FloatViewActivity")
                    && pkg.matches("[a-zA-Z0-9_.]+")) windows.add(new AppWindow(display, id, pkg, line.contains("visible=true")));
        }
        return windows;
    }

    public record RecallTask(int displayId, int taskId) {}

    // 仅在允许接手的虚拟屏中找当前用户的独立任务。多个同包窗口或嵌套任务无法安全定位。
    public static RecallTask findRecallTask(String dump, Set<Integer> screens, String pkg, int user) {
        if (dump == null || screens.isEmpty() || pkg == null || pkg.isEmpty()) return null;
        RecallTask match = null;
        int screen = -1;
        String owner = " U=" + user + " ";
        for (String raw : dump.split("\n")) {
            String line = raw.trim();
            if (line.contains("Display: mDisplayId=")) break;
            if (line.startsWith("Display #")) {
                Matcher header = DISPLAY_HEADER.matcher(line);
                screen = -1;
                if (header.matches()) {
                    try {
                        screen = Integer.parseInt(header.group(1));
                    } catch (NumberFormatException e) {
                        return null;
                    }
                }
                continue;
            }
            if (screen <= 0 || !screens.contains(screen) || !line.startsWith("* Task{")
                    || !line.contains(owner) || !pkg.equals(taskPackage(line))) continue;
            int id = taskIdOf(line);
            if (match != null || id <= 0 || raw.indexOf('*') != 2 || line.contains("rootTaskId=")
                    || !line.contains("type=standard")) return null;
            match = new RecallTask(screen, id);
        }
        return match;
    }

    // 搬移确认按任务 id 匹配，不能用屏上同包名的另一个任务代替。
    public static boolean containsTask(String dump, int displayId, int taskId) {
        if (dump == null || taskId <= 0) return false;
        String header = "Display #" + displayId + " (activities from top to bottom):";
        boolean inDisplay = false;
        for (String line : dump.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.contains("Display: mDisplayId=")) break;
            if (trimmed.startsWith("Display #")) {
                inDisplay = trimmed.equals(header);
            } else if (inDisplay && trimmed.startsWith("* Task{") && taskIdOf(trimmed) == taskId) {
                return true;
            }
        }
        return false;
    }

    static String taskPackage(String taskLine) {
        Matcher matcher = TASK_PACKAGE.matcher(taskLine);
        if (matcher.find()) return matcher.group(1);
        Matcher component = TASK_COMPONENT.matcher(taskLine);
        if (component.find()) return component.group(1);
        return null;
    }
}
