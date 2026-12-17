package top.bogey.touch_tool.service.display;

import org.junit.Test;


import static org.junit.Assert.*;

public class ManagedTaskSnapshotTest {
    private static final String MAIN = "Display #0 (activities from top to bottom):\n";
    private static final String VD = "Display #12 (activities from top to bottom):\n";
    private static final String APP = "  * Task{abc #42 type=standard A=10200:video.app U=0 visible=true mode=fullscreen}\n";
    private static final String HIDDEN = APP.replace("visible=true", "visible=false");
    private static final String HOME = "  * Task{def #8 type=home U=0 visible=true mode=fullscreen}\n"
            + "    topResumedActivity=ActivityRecord{abc u0 my.home/.Launcher t8}\n";
    private static final String FOCUS = "Display: mDisplayId=0 (organized)\nmCurrentFocus=Window{aaa u0 my.home/.Launcher}\n";
    private static final ManagedTaskSnapshot.Target ID = new ManagedTaskSnapshot.Target("video.app", 0, 42);

    private ManagedTaskSnapshot snapshot(String dump) {
        return ManagedTaskSnapshot.read(dump, "my.home", ID, 12);
    }

    @Test public void locatesOriginalTaskDuringHomeTransition() {
        String main = MAIN + APP + "    topResumedActivity=ActivityRecord{xxx u0 video.app/.Entry t42}\n"
                + FOCUS.replace("my.home", "video.app");
        var result = ManagedTaskSnapshot.locate(main, "my.home", 0, "video.app");
        assertTrue(result.active());
        assertEquals(ID, result.target());
        assertNull(ManagedTaskSnapshot.locate(main, "my.home", 0, "other.app"));
        var exited = ManagedTaskSnapshot.locate(MAIN + HOME + HIDDEN + FOCUS, "my.home", 0, "video.app");
        assertEquals(ID, exited.target());
        assertTrue(exited.away());
        assertFalse(snapshot(main.replace("t42}", "t43}")).active());
    }

    @Test public void neverRebindsChangedIdOrAmbiguousOwner() {
        String duplicate = MAIN + HOME + HIDDEN + HIDDEN.replace("#42", "#88") + FOCUS;
        assertNull(ManagedTaskSnapshot.locate(duplicate, "my.home", 0, "video.app"));
        assertNull(ManagedTaskSnapshot.locate(MAIN + HOME + VD + APP + FOCUS, "my.home", 0, "video.app"));
        assertNull(ManagedTaskSnapshot.locate(MAIN + HOME + HIDDEN + FOCUS, "my.home", 10, "video.app"));
        var changed = snapshot(MAIN + HOME + HIDDEN.replace("#42", "#99") + FOCUS);
        assertTrue(changed.missing());
        assertFalse(changed.away());
    }

    @Test public void confirmsBothDirectionsAndIgnoresRepeatedTree() {
        assertTrue(snapshot(MAIN + HOME + HIDDEN + FOCUS).away());
        var hosted = snapshot(MAIN + HOME + VD + APP + FOCUS + HIDDEN
                + "mImeWindow=null Display: mDisplayId=12 (organized)\nmCurrentFocus=null");
        assertTrue(hosted.hosted());
        assertFalse(hosted.primary());
        assertTrue(hosted.home());
        assertFalse(snapshot(MAIN + HOME + VD.replace("#12", "#13") + APP + FOCUS).hosted());
        assertTrue(snapshot(MAIN + HOME + FOCUS).missing());
    }

    @Test public void excludesRecentsSwitchingAndTransientWindows() {
        String home = MAIN + HOME + HIDDEN + FOCUS;
        assertFalse(snapshot(home.replace("type=home", "type=recents")).away());
        assertFalse(snapshot(home.replace("mCurrentFocus=Window{aaa u0 my.home/.Launcher}", "mCurrentFocus=null")).away());
        assertFalse(snapshot(home.replace("my.home", "other.app")).away());
        assertTrue(snapshot(home.replace("my.home", "other.app")).otherApp());
        assertFalse(snapshot(MAIN + HOME + "mRecentsAnimationController=active\n" + HIDDEN + FOCUS).away());
        assertFalse(snapshot(MAIN + HOME + APP + FOCUS).away());
        assertNull(snapshot(MAIN + HOME + HIDDEN));
        assertNull(snapshot(null));
    }

    @Test public void rejectsUnsafeRootsAndDuplicatePackages() {
        String home = MAIN + HOME;
        for (String mode : new String[]{"freeform", "pinned", "multi-window", "unknown"}) {
            assertNull(snapshot(home + HIDDEN.replace("fullscreen", mode) + FOCUS));
        }
        assertNull(snapshot(home + HIDDEN.replace("U=0", "U=999") + FOCUS));
        assertNull(snapshot(home + HIDDEN.replace("U=0", "U=0 rootTaskId=6") + FOCUS));
        assertNull(snapshot(home + HIDDEN + "  " + APP.replace("#42", "#98").replace("video.app", "child") + FOCUS));
        assertNull(snapshot(home + APP.replace("#42", "#98") + VD + APP + FOCUS));
        assertNull(snapshot(home + HIDDEN + "mInSplitScreen=true\n" + FOCUS));
    }
}
