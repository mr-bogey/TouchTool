package top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// 比例坐标的纯数学换算：ratio -> px、px -> ratio，允许负比例/大于 1 的偏移
public class PinPointMathTest {

    @Test
    public void ratioToPixelScalesWithScreen() {
        assertEquals(720, PinPointMath.ratioToPixel(0.5f, 1440));
        assertEquals(2560, PinPointMath.ratioToPixel(0.8f, 3200));
        assertEquals(0, PinPointMath.ratioToPixel(0f, 1440));
        assertEquals(1440, PinPointMath.ratioToPixel(1f, 1440));
    }

    // 偏移点可以越界，换算不做 [0,1] 夹取
    @Test
    public void ratioAllowsOffsetOutOfBounds() {
        assertEquals(-144, PinPointMath.ratioToPixel(-0.1f, 1440));
        assertEquals(-1800, PinPointMath.ratioToPixel(-1.25f, 1440));
        assertEquals(2160, PinPointMath.ratioToPixel(1.5f, 1440));
    }

    @Test
    public void pixelToRatioMatchesScreen() {
        assertEquals(0.5f, PinPointMath.pixelToRatio(720, 1440), 0.0001f);
        assertEquals(0.8f, PinPointMath.pixelToRatio(2560, 3200), 0.0001f);
        assertEquals(1f, PinPointMath.pixelToRatio(1440, 1440), 0.0001f);
        assertEquals(-0.25f, PinPointMath.pixelToRatio(-360, 1440), 0.0001f);
        assertEquals(1.5f, PinPointMath.pixelToRatio(2160, 1440), 0.0001f);
    }

    // 尺寸为 0 时不能除零：返回 0 比例，由调用方保护原值
    @Test
    public void pixelToRatioGuardsZeroScreen() {
        assertEquals(0f, PinPointMath.pixelToRatio(720, 0), 0.0001f);
        assertEquals(0f, PinPointMath.pixelToRatio(0, 0), 0.0001f);
    }

    // 同一设备上比例往返误差不超过 1px（20:9 / 16:9 / 平板）
    @Test
    public void ratioRoundTripErrorWithinOnePixel() {
        int[] widths = {1440, 1080, 1600};
        int[] pixels = {0, 1, 37, 720, 1439, 2560, -137, 2000};
        for (int width : widths) {
            for (int pixel : pixels) {
                int round = PinPointMath.ratioToPixel(PinPointMath.pixelToRatio(pixel, width), width);
                assertTrue("pixel=" + pixel + ", width=" + width, Math.abs(round - pixel) <= 1);
            }
        }
    }

    @Test
    public void screenSizeValidation() {
        assertTrue(PinPointMath.isScreenSizeValid(1440, 3200));
        assertFalse(PinPointMath.isScreenSizeValid(0, 3200));
        assertFalse(PinPointMath.isScreenSizeValid(1440, 0));
        assertFalse(PinPointMath.isScreenSizeValid(-1, 3200));
    }
}
