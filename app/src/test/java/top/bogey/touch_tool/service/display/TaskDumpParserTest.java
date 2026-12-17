package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Set;

// dumpsys activity activities 顶部任务包名解析
public class TaskDumpParserTest {
    @Test
    public void managerListsOnlyIndependentWindowsOfCurrentUser() {
        String text = "Display #0 (activities from top to bottom):\n"
                + "  * Task{a #1 type=standard A=101:host U=0 visible=true}\n"
                + "  * Task{a #2 type=standard A=101:clock U=0 visible=false}\n"
                + "  * Task{a #3 type=home A=101:home U=0 visible=true}\n"
                + "Display #5 (activities from top to bottom):\n"
                + "  * Task{a #4 type=standard A=101:other.affinity U=0 visible=true}\n"
                + "    * Hist  #1: ActivityRecord{9bfe5f u0 clock/.Main t4}\n"
                + "    * Task{a #5 type=standard A=101:child U=0 rootTaskId=4 visible=true}\n"
                + "  * Task{a #6 type=standard A=101:another U=10 visible=true}\n";
        assertEquals(java.util.Arrays.asList(new TaskDumpParser.AppWindow(0, 2, "clock", false),
                new TaskDumpParser.AppWindow(5, 4, "clock", true)), TaskDumpParser.windows(text, 0, "host"));
    }

    private static final String DUMP = "ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)\n"
            + "Display #0 (activities from top to bottom):\n"
            + "  * Task{5c61608 #51 type=standard A=10194:top.bogey.touch_tool.debug U=0 visible=true visibleRequested=true}\n"
            + "    topResumedActivity=ActivityRecord{59fafab u0 top.bogey.touch_tool.debug/top.bogey.touch_tool.ui.MainActivity t51}\n"
            + "  * Task{111 #50 type=standard A=10192:moe.shizuku.privileged.api U=0 visible=false}\n"
            + "  * Task{222 #49 type=standard A=10193:com.android.settings U=0 visible=true}\n"
            + "Display #2 (activities from top to bottom):\n"
            + "  * Task{333 #52 type=standard A=10193:com.android.settings U=0 visible=true}\n";

    @Test
    public void findsTopVisiblePackage() {
        assertEquals("top.bogey.touch_tool.debug", TaskDumpParser.topVisiblePackage(DUMP, 0));
        assertEquals("com.android.settings", TaskDumpParser.topVisiblePackage(DUMP, 2));
    }

    @Test
    public void skipsInvisibleTasks() {
        String dump = "Display #0 (activities from top to bottom):\n"
                + "  * Task{1 #1 type=standard A=10:com.hidden U=0 visible=false}\n"
                + "  * Task{2 #2 type=standard A=11:com.shown U=0 visible=true}\n";
        assertEquals("com.shown", TaskDumpParser.topVisiblePackage(dump, 0));
    }

    @Test
    public void homeTaskDoesNotFallThroughToLowerAppTask() {
        String dump = "Display #0 (activities from top to bottom):\n"
                + "  * Task{4d4e5f6 #1 type=home U=0 visible=true}\n"
                + "    * Task{d9e218 #35 type=home I=com.google.android.apps.nexuslauncher/.NexusLauncherActivity U=0 visible=true}\n"
                + "  * Task{9 #9 type=standard A=10194:top.bogey.touch_tool.debug U=0 visible=true}\n";
        // 顶部任务是桌面（没有 A=）：返回 null，不能把下面的应用任务当成顶部
        assertNull(TaskDumpParser.topVisiblePackage(dump, 0));
    }

    @Test
    public void missingDisplayOrDump() {
        assertNull(TaskDumpParser.topVisiblePackage(DUMP, 5));
        assertNull(TaskDumpParser.topVisiblePackage(null, 0));
        assertNull(TaskDumpParser.topVisiblePackage("", 0));
        assertNull(TaskDumpParser.topVisiblePackage("Display #0 (activities from top to bottom):\n", 0));
    }

    @Test
    public void findsTopResumedComponent() {
        assertEquals("top.bogey.touch_tool.debug/top.bogey.touch_tool.ui.MainActivity",
                TaskDumpParser.topResumedComponent(DUMP, 0));
        assertNull(TaskDumpParser.topResumedComponent(DUMP, 2));
        assertNull(TaskDumpParser.topResumedComponent(DUMP, 5));
        assertNull(TaskDumpParser.topResumedComponent(null, 0));
    }

    // D2 切屏：按包名找主屏任务 id，优先可见任务
    @Test
    public void findsTaskIdOfPackage() {
        assertEquals(51, TaskDumpParser.topTaskIdOfPackage(DUMP, 0, "top.bogey.touch_tool.debug"));
        assertEquals(49, TaskDumpParser.topTaskIdOfPackage(DUMP, 0, "com.android.settings"));
        assertEquals(52, TaskDumpParser.topTaskIdOfPackage(DUMP, 2, "com.android.settings"));
        assertEquals(-1, TaskDumpParser.topTaskIdOfPackage(DUMP, 0, "com.example.missing"));
        assertEquals(-1, TaskDumpParser.topTaskIdOfPackage(DUMP, 5, "com.android.settings"));
        assertEquals(-1, TaskDumpParser.topTaskIdOfPackage(null, 0, "com.android.settings"));
    }

    @Test
    public void prefersVisibleTaskOverInvisibleSamePackage() {
        String dump = "Display #1 (activities from top to bottom):\n"
                + "  * Task{1 #8 type=standard A=10:com.same U=0 visible=false}\n"
                + "  * Task{2 #9 type=standard A=10:com.same U=0 visible=true}\n";
        assertEquals(9, TaskDumpParser.topTaskIdOfPackage(dump, 1, "com.same"));
    }

    // 跨任务只能取候选虚拟屏上的原窗口，不能误取主屏、外屏、分身或相似包名。
    @Test
    public void recallMatchesOnlyEligibleScreenAndUser() {
        String pkg = "com.android.settings";
        assertEquals(new TaskDumpParser.RecallTask(2, 52),
                TaskDumpParser.findRecallTask(DUMP, Set.of(0, 2), pkg, 0));
        assertNull(TaskDumpParser.findRecallTask(DUMP, Set.of(0, 3), pkg, 0));
        assertNull(TaskDumpParser.findRecallTask(DUMP, Set.of(2), pkg, 10));
        assertNull(TaskDumpParser.findRecallTask(DUMP, Set.of(2), "com.android", 0));
        assertNull(TaskDumpParser.findRecallTask(null, Set.of(2), pkg, 0));
    }

    // 同包多实例和嵌套任务均不猜测来源。
    @Test
    public void recallRejectsAmbiguousOrNestedTasks() {
        String pkg = "com.android.settings";
        String more = "  * Task{aaa #99 type=standard A=10193:com.android.settings U=0 visible=false}\n";
        assertNull(TaskDumpParser.findRecallTask(DUMP + more, Set.of(2), pkg, 0));
        assertNull(TaskDumpParser.findRecallTask(DUMP + "Display #3 (activities from top to bottom):\n"
                + more, Set.of(2, 3), pkg, 0));
        assertNull(TaskDumpParser.findRecallTask(DUMP.replace("  * Task{333", "    * Task{333"), Set.of(2), pkg, 0));
    }

    // P0 小窗检测：任务头的 mode= 与顶层 Activity
    @Test
    public void parsesFreeformWindowTask() {
        String dump = "Display #0 (activities from top to bottom):\n"
                + "  * Task{2a7c513 #3542 type=standard A=10288:com.miui.notes U=0 visible=true visibleRequested=true mode=freeform translucent=false sz=1}\n"
                + "    topResumedActivity=ActivityRecord{236198007 u0 com.miui.notes/.notesui.feature.note.presentation.list.AINoteListActivity t3542}\n"
                + "  * Task{111 #50 type=home U=0 visible=true}\n";
        WindowTaskInfo info = TaskDumpParser.topWindowTask(dump, 0);
        assertNotNull(info);
        assertEquals("com.miui.notes", info.packageName);
        assertEquals(".notesui.feature.note.presentation.list.AINoteListActivity", info.activityName);
        assertEquals(3542, info.taskId);
        assertEquals(WindowTaskInfo.MODE_FREEFORM, info.windowingMode);
        assertTrue(info.isFreeform());
    }

    @Test
    public void mapsOtherWindowingModes() {
        assertEquals(WindowTaskInfo.MODE_FULLSCREEN, TaskDumpParser.windowingModeOfRaw("fullscreen"));
        assertEquals(WindowTaskInfo.MODE_FREEFORM, TaskDumpParser.windowingModeOfRaw("freeform"));
        assertEquals(WindowTaskInfo.MODE_MULTI_WINDOW, TaskDumpParser.windowingModeOfRaw("multi-window"));
        assertEquals(WindowTaskInfo.MODE_MULTI_WINDOW, TaskDumpParser.windowingModeOfRaw("split-screen"));
        assertEquals(WindowTaskInfo.MODE_PINNED, TaskDumpParser.windowingModeOfRaw("pinned"));
        assertEquals(WindowTaskInfo.MODE_UNKNOWN, TaskDumpParser.windowingModeOfRaw("unknown-mode"));
        assertEquals(WindowTaskInfo.MODE_UNKNOWN, TaskDumpParser.windowingModeOfRaw(null));

        String line = "  * Task{1 #2 type=standard A=10:com.same U=0 visible=true mode=multi-window}";
        assertEquals(WindowTaskInfo.MODE_MULTI_WINDOW, TaskDumpParser.windowingModeOf(line));
        assertEquals(WindowTaskInfo.MODE_UNKNOWN,
                TaskDumpParser.windowingModeOf("  * Task{1 #2 type=standard A=10:com.same U=0 visible=true}"));
    }

    @Test
    public void topWindowTaskHandlesMissingOrUnknownData() {
        assertNull(TaskDumpParser.topWindowTask(null, 0));
        assertNull(TaskDumpParser.topWindowTask("", 0));
        assertNull(TaskDumpParser.topWindowTask(DUMP, 5));

        // 老 ROM 没有 mode= 字段：包名/任务 id 仍可取，模式按未知处理
        WindowTaskInfo info = TaskDumpParser.topWindowTask(DUMP, 0);
        assertNotNull(info);
        assertEquals("top.bogey.touch_tool.debug", info.packageName);
        assertEquals(51, info.taskId);
        assertEquals(WindowTaskInfo.MODE_UNKNOWN, info.windowingMode);
        // 桌面任务没有 A= 时包名为空，模式仍可读（这一行没有 mode=，按未知处理）
        WindowTaskInfo home = TaskDumpParser.topWindowTask(
                "Display #0 (activities from top to bottom):\n"
                        + "  * Task{4d4e5f6 #1 type=home U=0 visible=true}\n", 0);
        assertNotNull(home);
        assertNull(home.packageName);
    }
}
