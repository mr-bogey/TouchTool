package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// 方向锁定（A5）：Activity 方向映射、命令拼装与低版本降级
public class DisplayRotationTest {
    @Test
    public void mapsLandscapeAndPortrait() {
        assertEquals(DisplayRotation.ROTATION_90, DisplayRotation.fromScreenOrientation(0));   // landscape
        assertEquals(DisplayRotation.ROTATION_90, DisplayRotation.fromScreenOrientation(6));   // sensorLandscape
        assertEquals(DisplayRotation.ROTATION_270, DisplayRotation.fromScreenOrientation(8));  // reverseLandscape
        assertEquals(DisplayRotation.ROTATION_0, DisplayRotation.fromScreenOrientation(1));    // portrait
        assertEquals(DisplayRotation.ROTATION_180, DisplayRotation.fromScreenOrientation(9));  // reversePortrait
        assertEquals(DisplayRotation.ROTATION_UNKNOWN, DisplayRotation.fromScreenOrientation(4)); // sensor
        assertEquals(DisplayRotation.ROTATION_UNKNOWN, DisplayRotation.fromScreenOrientation(-1));
    }

    @Test
    public void lockCommandOnlyOnAndroid12() {
        assertEquals("cmd window user-rotation -d 7 lock 1", DisplayRotation.lockCommand(31, 7, 1));
        assertNull(DisplayRotation.lockCommand(30, 7, 1));
        assertNull(DisplayRotation.lockCommand(31, -1, 1));
        assertNull(DisplayRotation.lockCommand(31, 7, 4));
        assertNull(DisplayRotation.lockCommand(31, 7, -1));
        assertEquals("cmd window user-rotation -d 7 free", DisplayRotation.freeCommand(31, 7));
        assertNull(DisplayRotation.freeCommand(30, 7));
    }

    @Test
    public void swapsSizeOnlyForLandscape() {
        assertTrue(DisplayRotation.isLandscape(DisplayRotation.ROTATION_90));
        assertTrue(DisplayRotation.isLandscape(DisplayRotation.ROTATION_270));
        assertFalse(DisplayRotation.isLandscape(DisplayRotation.ROTATION_0));
        assertEquals(2400, DisplayRotation.rotatedSize(1080, 2400, DisplayRotation.ROTATION_90)[0]);
        assertEquals(1080, DisplayRotation.rotatedSize(1080, 2400, DisplayRotation.ROTATION_90)[1]);
        assertEquals(1080, DisplayRotation.rotatedSize(1080, 2400, DisplayRotation.ROTATION_0)[0]);
    }
}
