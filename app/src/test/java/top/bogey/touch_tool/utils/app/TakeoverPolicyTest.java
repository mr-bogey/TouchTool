package top.bogey.touch_tool.utils.app;

import org.junit.Test;

import top.bogey.touch_tool.service.display.TakeoverSnapshot;

import static org.junit.Assert.*;
import static top.bogey.touch_tool.service.display.TakeoverSnapshot.Position.*;

public class TakeoverPolicyTest {
    private static final String MAIN = "Display #0 (activities from top to bottom):\n";
    private static final String VD = "Display #16 (activities from top to bottom):\n";
    private static final String HOME = "* Task{abc #7 type=home visible=true mode=fullscreen}\n";
    private static final String TASK = "* Task{def #42 type=standard A=10200:com.example.app U=0 ";
    private static final String AWAY_TASK = TASK + "visible=false mode=fullscreen}\n";
    private static final String WINDOW = TASK + "visible=true mode=freeform}\n";
    private static final String FULL = TASK + "visible=true mode=fullscreen}\n";

    private TakeoverSnapshot read(String dump) {
        return TakeoverSnapshot.read(dump, 16, 42, "com.example.app");
    }

    @Test public void matchesExactTaskAndScreen() {
        assertEquals(ON_SCREEN, read(MAIN + HOME + VD + FULL).position());
        assertEquals(UNKNOWN, read(MAIN + HOME + VD + FULL.replace("#42", "#420")).position());
        assertEquals(UNKNOWN, read(MAIN + HOME + FULL.replace(".app", ".other")).position());
        assertEquals(HOLD, read(MAIN + FULL.replace("#42", "#43") + AWAY_TASK).position());
        String repeated = MAIN + FULL + VD + "  Display: mDisplayId=0 (organized)\n" + FULL
                + "  Display: mDisplayId=16 (organized)\nmCurrentFocus=null\n";
        assertEquals(IN_USE, read(repeated).position());
        assertFalse(top.bogey.touch_tool.service.display.TaskDumpParser.containsTask(repeated, 16, 42));
        assertEquals(AWAY, read(MAIN + HOME + AWAY_TASK + VD + "Display: mDisplayId=0 (organized)\n"
                + "mImeWindow=Window{abc u0 InputMethod}  Display: mDisplayId=16 (organized)\nmCurrentFocus=null").position());
        assertEquals(UNKNOWN, read(null).position());
        assertEquals(UNKNOWN, read(MAIN + AWAY_TASK).position());
    }

    @Test public void recognizesNonFocusedAndHiddenFreeform() {
        assertEquals(FREEFORM, read(MAIN + HOME + WINDOW).position());
        assertEquals(FREEFORM, read(MAIN + HOME + WINDOW.replace("true", "false")).position());
        assertEquals(HOLD, read(MAIN + WINDOW + "mDragResizing=true").position());
        assertEquals(HOLD, read(MAIN + WINDOW + "mInSplitScreen=true").position());
        assertEquals(HOLD, read(MAIN + WINDOW.replace("freeform", "multi-window")).position());
        assertEquals(HOLD, read(MAIN + WINDOW.replace("freeform", "pinned")).position());
    }

    @Test public void distinguishesTemporaryWindowsFromLeaving() {
        assertEquals(IN_USE, read(MAIN + FULL).position());
        assertEquals(AWAY, read(MAIN + HOME + AWAY_TASK).position());
        for (String overlay : new String[]{"NotificationShade", "ControlCenter", "InputMethod",
                "com.android.permissioncontroller", "GrantPermissionsActivity", "RecentsActivity", "null"}) {
            assertEquals(overlay, HOLD, read(MAIN + HOME + AWAY_TASK + "mCurrentFocus=" + overlay).position());
        }
        assertEquals(HOLD, read(MAIN + HOME.replace("type=home", "type=recents") + AWAY_TASK).position());
    }

    @Test public void repeatedEventsKeepDeadlineButMovementRestartsIt() {
        TakeoverPolicy policy = new TakeoverPolicy();
        TakeoverSnapshot window = read(MAIN + WINDOW + "mBounds=Rect(0,0 - 10,20)");
        assertEquals(2000, policy.waitUntil(window, 2, 0));
        assertEquals(2000, policy.waitUntil(window, 2, 500));
        assertEquals(2600, policy.waitUntil(read(MAIN + WINDOW + "mBounds=Rect(1,1 - 11,21)"), 2, 600));
        assertEquals(1700, policy.waitUntil(read(MAIN + HOME + AWAY_TASK), 1, 700));
        assertEquals(800, policy.waitUntil(window, 0, 800));
        assertEquals(10900, policy.waitUntil(window, 20, 900));
    }

    @Test public void tappingCountdownExpeditesOnlyTheSameWindow() {
        TakeoverPolicy policy = new TakeoverPolicy();
        TakeoverSnapshot window = read(MAIN + WINDOW + "mBounds=Rect(0, 0 - 10, 20)");
        assertEquals(2000, policy.waitUntil(window, 2, 0));
        policy.expedite();
        assertTrue(policy.waitUntil(window, 2, 500) <= 500);
        assertEquals(2600, policy.waitUntil(read(MAIN + WINDOW + "mBounds=Rect(1, 0 - 11, 20)"), 2, 600));
        policy.cancel();
        assertEquals(2800, policy.waitUntil(window, 2, 800));
    }

    @Test public void twoRetriesThenStopAndThreeReturnsWithinThirtySeconds() {
        TakeoverPolicy policy = new TakeoverPolicy();
        assertEquals(600, policy.retry(100));
        assertEquals(2100, policy.retry(600));
        assertEquals(-1, policy.retry(2100));
        assertFalse(policy.repeatedReturn(0));
        assertFalse(policy.repeatedReturn(20000));
        assertFalse(policy.repeatedReturn(30000));
        assertTrue(policy.repeatedReturn(31000));
        policy.reset();
        assertFalse(policy.repeatedReturn(32000));
        assertEquals(500, policy.retry(0));
    }
}
