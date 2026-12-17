package top.bogey.touch_tool.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// 颜色距离算法集：各算法的边界与阈值语义
public class ColorDistanceUtilTest {
    private static final int RED = 0xFFFF0000;
    private static final int RED_SIMILAR = 0xFFFF0505;
    private static final int GREEN = 0xFF00FF00;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int BLACK = 0xFF000000;
    private static final int GRAY = 0xFF808080;

    @Test
    public void equalTypeOnlyMatchesIdenticalColors() {
        assertEquals(0.0, ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_EQUAL, RED, RED), 0.001);
        assertEquals(255.0, ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_EQUAL, RED, RED_SIMILAR), 0.001);

        assertTrue(ColorDistanceUtil.matches(ColorDistanceUtil.TYPE_EQUAL, RED, RED, 0));
        assertFalse(ColorDistanceUtil.matches(ColorDistanceUtil.TYPE_EQUAL, RED, RED_SIMILAR, 5));
    }

    @Test
    public void diffTypeUsesMaxChannelDelta() {
        // 红通道差 5，其它 0
        assertEquals(5.0, ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_DIFF, RED, RED_SIMILAR), 0.001);
        assertEquals(255.0, ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_DIFF, BLACK, WHITE), 0.001);

        assertTrue(ColorDistanceUtil.matches(ColorDistanceUtil.TYPE_DIFF, RED, RED_SIMILAR, 5));
        assertFalse(ColorDistanceUtil.matches(ColorDistanceUtil.TYPE_DIFF, RED, RED_SIMILAR, 4));
    }

    @Test
    public void rgbTypesAreMonotonic() {
        double diff = ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_DIFF, BLACK, WHITE);
        double rgb = ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_RGB, BLACK, WHITE);
        double rgbPlus = ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_RGB_PLUS, BLACK, WHITE);

        // 黑到白：max 通道差 255，RMS 与加权都应是 255（三通道同值）
        assertEquals(255.0, diff, 0.001);
        assertEquals(255.0, rgb, 0.001);
        assertEquals(255.0, rgbPlus, 0.001);

        // 红与绿：两通道互换，RMS = 255·√(2/3)
        assertEquals(255.0 * Math.sqrt(2.0 / 3.0), ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_RGB, RED, GREEN), 0.001);
    }

    @Test
    public void hueTypeIgnoresBrightnessButNotHue() {
        // 同色相不同明度：色相距离应为 0
        assertEquals(0.0, ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_HUE, 0xFFFF0000, 0xFF800000), 0.001);
        // 红与绿：色相差 120，映射到 170
        assertEquals(120.0 / 180.0 * 255.0, ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_HUE, RED, GREEN), 0.5);
        // 灰阶无色相：退回通道差值（白 255 与灰 128 相差 127）
        assertEquals(127.0, ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_HUE, WHITE, GRAY), 0.001);
    }

    @Test
    public void hueSatTypeAddsSaturationTerm() {
        // 同色相、同饱和度 → 0
        assertEquals(0.0, ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_HUE_SAT, RED, 0xFFFF0000), 0.001);
        // 红与浅红：色相相同、饱和度不同，距离应为正
        assertTrue(ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_HUE_SAT, RED, 0xFFFF8080) > 0);
    }

    @Test
    public void oklabTypeIsPerceptual() {
        assertEquals(0.0, ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_OKLAB, RED, RED), 0.001);

        // 感知上「红→暗红」比「红→绿」更接近
        double redDark = ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_OKLAB, RED, 0xFF800000);
        double redGreen = ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_OKLAB, RED, GREEN);
        assertTrue(redDark < redGreen);

        // 归一化后不超过 255
        assertTrue(ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_OKLAB, BLACK, WHITE) <= 255.0);
    }

    @Test
    public void matchesRespectsThresholdBoundary() {
        double distance = ColorDistanceUtil.distance(ColorDistanceUtil.TYPE_RGB_PLUS, RED, GREEN);
        assertTrue(ColorDistanceUtil.matches(ColorDistanceUtil.TYPE_RGB_PLUS, RED, GREEN, distance));
        assertFalse(ColorDistanceUtil.matches(ColorDistanceUtil.TYPE_RGB_PLUS, RED, GREEN, distance - 1));
    }

    @Test
    public void typeNamesAreStable() {
        assertEquals("equal", ColorDistanceUtil.typeName(ColorDistanceUtil.TYPE_EQUAL));
        assertEquals("diff", ColorDistanceUtil.typeName(ColorDistanceUtil.TYPE_DIFF));
        assertEquals("rgb", ColorDistanceUtil.typeName(ColorDistanceUtil.TYPE_RGB));
        assertEquals("rgb+", ColorDistanceUtil.typeName(ColorDistanceUtil.TYPE_RGB_PLUS));
        assertEquals("h", ColorDistanceUtil.typeName(ColorDistanceUtil.TYPE_HUE));
        assertEquals("hs", ColorDistanceUtil.typeName(ColorDistanceUtil.TYPE_HUE_SAT));
        assertEquals("oklab", ColorDistanceUtil.typeName(ColorDistanceUtil.TYPE_OKLAB));
    }

    @Test
    public void negativeThresholdTreatedAsZero() {
        assertTrue(ColorDistanceUtil.matches(ColorDistanceUtil.TYPE_EQUAL, RED, RED, -10));
        assertFalse(ColorDistanceUtil.matches(ColorDistanceUtil.TYPE_DIFF, RED, RED_SIMILAR, -1));
    }
}
