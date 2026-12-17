package top.bogey.touch_tool.service.display;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

// 同一次快照定位独立的全屏根任务。嵌套容器、分身、同包多实例均不自动搬动。
public record ManagedTaskSnapshot(Target target, boolean home, boolean active,
                                  boolean otherApp, boolean primary, boolean away, boolean hosted, boolean missing) {
    public record Target(String pkg, int user, int id) {}

    private static final Pattern SCREEN = Pattern.compile("^Display #(\\d+) \\(activities from top to bottom\\):");
    private static final Pattern TASK = Pattern.compile("^\\* Task\\{[^#]*#(\\d+)\\b.*?\\bU=(\\d+)\\b");
    private static final Pattern RESUMED = Pattern.compile("(?:topResumedActivity|mResumedActivity)=ActivityRecord\\{.*? u(\\d+) ([\\w.]+)/\\S+ t(\\d+)\\b");
    private static final Pattern FOCUS = Pattern.compile("mCurrentFocus=Window\\{.*? u\\d+ ([\\w.]+)/");

    // 退出事件到达时任务可能已经不可见，按主屏包名定位一次，之后只认原编号。
    static ManagedTaskSnapshot locate(String dump, String launcher, int user, String pkg) {
        int id = TaskDumpParser.topTaskIdOfPackage(dump, 0, pkg);
        return id <= 0 ? null : read(dump, launcher, new Target(pkg, user, id), -1);
    }

    static ManagedTaskSnapshot read(String dump, String launcher, Target target, int virtual) {
        int user = target.user();
        if (dump == null || !dump.contains("Display #0 (activities from top to bottom):")) return null;
        int display = -1, resumedId = -1, location = -1;
        String resumed = "", focus = "";
        boolean tree = false, homeVisible = false, blocked = false, visible = false, hidden = false;
        boolean standardVisible = false;
        boolean found = false, other = false, inTarget = false, nested = false;
        for (String raw : dump.split("\n")) {
            String line = raw.trim();
            int window = line.indexOf("Display: mDisplayId=");
            if (window >= 0) {
                tree = true;
                display = line.substring(window).matches("Display: mDisplayId=0\\b.*") ? 0 : -1;
                continue;
            }
            if (tree) {
                if (display == 0 && line.startsWith("mCurrentFocus=")) {
                    Matcher m = FOCUS.matcher(line);
                    if (m.find()) focus = m.group(1);
                    else blocked = true;
                }
                continue;
            }
            if (line.startsWith("Display #")) {
                Matcher m = SCREEN.matcher(line);
                display = m.find() ? Integer.parseInt(m.group(1)) : -1;
                inTarget = false;
                continue;
            }
            if (display < 0) continue;
            if (display == 0 && (line.startsWith("topResumedActivity=")
                    || (resumedId < 0 && line.startsWith("mResumedActivity=")))) {
                Matcher m = RESUMED.matcher(line);
                if (m.find() && Integer.parseInt(m.group(1)) == user) {
                    resumed = m.group(2);
                    resumedId = Integer.parseInt(m.group(3));
                }
            }
            if (display == 0 && line.startsWith("mRecentsAnimationController=") && !line.endsWith("=null")) {
                blocked = true;
            }
            if (!line.startsWith("* Task{")) {
                if (inTarget && (line.contains("mInSplitScreen=true") || line.contains("DragResizing=true"))) nested = true;
                continue;
            }
            if (inTarget && raw.indexOf('*') > 2) nested = true;
            inTarget = false;
            boolean shown = line.contains("visible=true");
            if (display == 0 && shown) {
                if (line.contains("type=home")) homeVisible = true;
                else if (!line.contains("type=standard") || !line.contains("mode=fullscreen")) blocked = true;
                else standardVisible = true;
            }
            String pkg = TaskDumpParser.taskPackage(line);
            Matcher m = TASK.matcher(line);
            if (!m.find()) continue;
            int id = Integer.parseInt(m.group(1)), owner = Integer.parseInt(m.group(2));
            if (id != target.id()) {
                if (target.pkg().equals(pkg) && (shown || owner == user)) other = true;
                continue;
            }
            if (owner != target.user() || !target.pkg().equals(pkg)) return null;
            found = inTarget = true;
            location = display;
            if (line.contains("rootTaskId=") || raw.indexOf('*') != 2 || !line.contains("type=standard")
                    || !line.contains("mode=fullscreen")) nested = true;
            visible = shown;
            hidden = line.contains("visible=false") && !line.contains("visibleRequested=true");
        }
        if (!tree || nested || (found && other)) return null;
        boolean stable = !blocked && !resumed.isEmpty() && resumed.equals(focus);
        boolean home = stable && homeVisible && !standardVisible && resumed.equals(launcher);
        boolean active = stable && location == 0 && visible && resumedId == target.id() && resumed.equals(target.pkg());
        boolean otherApp = stable && !home && !resumed.equals(target.pkg()) && !resumed.equals(launcher);
        return new ManagedTaskSnapshot(target, home, active, otherApp, location == 0,
                location == 0 && hidden && home, virtual > 0 && location == virtual && visible, !found);
    }
}
