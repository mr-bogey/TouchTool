package top.bogey.touch_tool.utils.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import top.bogey.touch_tool.service.display.WindowTaskInfo;

// 小窗状态迁移（P1）：只认进入/离开两个边沿，停留与重连基线不重复触发。
public class SmallWindowTrackerTest {
    private static WindowTaskInfo info(String pkg, int mode) {
        return new WindowTaskInfo(pkg, pkg + ".Main", 1, mode);
    }

    @Test
    public void firesEnterOnceAndExitOnce() {
        SmallWindowTracker tracker = new SmallWindowTracker();
        assertEquals(SmallWindowTracker.Event.NONE,
                tracker.update(info("com.miui.notes", WindowTaskInfo.MODE_FULLSCREEN)));
        assertEquals(SmallWindowTracker.Event.ENTER,
                tracker.update(info("com.miui.notes", WindowTaskInfo.MODE_FREEFORM)));
        assertEquals("com.miui.notes", tracker.getCurrentPackage());
        assertEquals(SmallWindowTracker.Event.NONE,
                tracker.update(info("com.miui.notes", WindowTaskInfo.MODE_FREEFORM)));
        assertEquals(SmallWindowTracker.Event.EXIT,
                tracker.update(info("com.miui.notes", WindowTaskInfo.MODE_FULLSCREEN)));
        assertNull(tracker.getCurrentPackage());
        assertEquals(SmallWindowTracker.Event.NONE,
                tracker.update(info("com.miui.notes", WindowTaskInfo.MODE_FULLSCREEN)));
    }

    @Test
    public void switchingFreeformPackageFiresNewEnter() {
        SmallWindowTracker tracker = new SmallWindowTracker();
        assertEquals(SmallWindowTracker.Event.ENTER,
                tracker.update(info("com.miui.notes", WindowTaskInfo.MODE_FREEFORM)));
        assertEquals(SmallWindowTracker.Event.ENTER,
                tracker.update(info("com.android.settings", WindowTaskInfo.MODE_FREEFORM)));
        assertEquals("com.android.settings", tracker.getCurrentPackage());
    }

    @Test
    public void splitAndPinnedAreNotFreeform() {
        SmallWindowTracker tracker = new SmallWindowTracker();
        assertEquals(SmallWindowTracker.Event.NONE,
                tracker.update(info("com.miui.notes", WindowTaskInfo.MODE_MULTI_WINDOW)));
        assertEquals(SmallWindowTracker.Event.NONE,
                tracker.update(info("com.miui.notes", WindowTaskInfo.MODE_PINNED)));
        assertNull(tracker.getCurrentPackage());
    }

    @Test
    public void resetEstablishesBaselineWithoutEnter() {
        SmallWindowTracker tracker = new SmallWindowTracker();
        tracker.reset(info("com.miui.notes", WindowTaskInfo.MODE_FREEFORM));
        assertEquals("com.miui.notes", tracker.getCurrentPackage());
        assertEquals(SmallWindowTracker.Event.NONE,
                tracker.update(info("com.miui.notes", WindowTaskInfo.MODE_FREEFORM)));
        assertEquals(SmallWindowTracker.Event.EXIT,
                tracker.update(info("com.miui.notes", WindowTaskInfo.MODE_FULLSCREEN)));
    }

    @Test
    public void nullOrUnknownDataIsNotFreeform() {
        SmallWindowTracker tracker = new SmallWindowTracker();
        assertEquals(SmallWindowTracker.Event.NONE, tracker.update(null));
        assertEquals(SmallWindowTracker.Event.NONE,
                tracker.update(info("com.miui.notes", WindowTaskInfo.MODE_UNKNOWN)));
        assertNull(SmallWindowTracker.freeformPackage(null));
        assertNull(SmallWindowTracker.freeformPackage(info("", WindowTaskInfo.MODE_FREEFORM)));
    }
}
