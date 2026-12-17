package top.bogey.touch_tool.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

// 金字塔层数档位（G9）：层数解析必须满足「0 且开关真=自动档；显式 1–4 按层数；越界收敛」
public class PyramidLevelResolveTest {
    @Test
    public void levelZeroWithSwitchOffIsZero() {
        assertEquals(0, ImageMatchUtil.resolvePyramidLevel(false, 0, 4, 4));
    }

    @Test
    public void levelZeroWithSwitchOnIsAutoLevel() {
        assertEquals(4, ImageMatchUtil.resolvePyramidLevel(true, 0, 4, 4));
    }

    @Test
    public void explicitLevelWinsOverSwitch() {
        // 显式 1–4 按层数走，与开关无关
        assertEquals(2, ImageMatchUtil.resolvePyramidLevel(false, 2, 4, 4));
        assertEquals(2, ImageMatchUtil.resolvePyramidLevel(true, 2, 4, 4));
    }

    @Test
    public void levelClampedToBounds() {
        assertEquals(4, ImageMatchUtil.resolvePyramidLevel(true, 99, 4, 4));
        assertEquals(0, ImageMatchUtil.resolvePyramidLevel(false, -3, 4, 4));
        // 负数在开关打开时仍按「0 → 自动档」处理
        assertEquals(4, ImageMatchUtil.resolvePyramidLevel(true, -3, 4, 4));
    }

    @Test
    public void autoLevelAlsoClamped() {
        assertEquals(3, ImageMatchUtil.resolvePyramidLevel(true, 0, 99, 3));
    }
}
