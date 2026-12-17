package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

// 悬浮窗坐标 → 虚拟屏坐标反算：按比例映射并夹紧边界（窗口化预览与悬停点击共用）
public class DisplayTouchMapTest {
    @Test
    public void mapsProportionally() {
        assertArrayEquals(new int[]{0, 0},
                DisplayTouchMap.map(0, 0, 300, 400, 1200, 1600));
        assertArrayEquals(new int[]{600, 800},
                DisplayTouchMap.map(150, 200, 300, 400, 1200, 1600));
        assertArrayEquals(new int[]{1199, 1599},
                DisplayTouchMap.map(300, 400, 300, 400, 1200, 1600));
    }

    @Test
    public void clampsOutOfRangeAndInvalidSize() {
        int[] beyond = DisplayTouchMap.map(999, -5, 300, 400, 1200, 1600);
        assertEquals(1199, beyond[0]);
        assertEquals(0, beyond[1]);
        assertArrayEquals(new int[]{0, 0},
                DisplayTouchMap.map(10, 10, 0, 0, 1200, 1600));
    }

    @Test
    public void mapsRotationForLandscapeVirtualDisplay() {
        // 逻辑中心 (600,800) 在 90/270 度旋转下都落到物理 (800,600)（宽高交换后的中心）
        assertArrayEquals(new int[]{800, 600},
                DisplayTouchMap.map(150, 200, 300, 400, 1200, 1600, 1));
        assertArrayEquals(new int[]{800, 600},
                DisplayTouchMap.map(150, 200, 300, 400, 1200, 1600, 3));
        assertArrayEquals(new int[]{600, 800},
                DisplayTouchMap.map(150, 200, 300, 400, 1200, 1600, 2));
        // rotation 0/非法值走原映射
        assertArrayEquals(new int[]{600, 800},
                DisplayTouchMap.map(150, 200, 300, 400, 1200, 1600, 0));
        assertArrayEquals(new int[]{600, 800},
                DisplayTouchMap.map(150, 200, 300, 400, 1200, 1600, 9));
    }

    @Test
    public void rotationMappingClampsToPhysicalBounds() {
        // 90°：物理宽=1600、高=1200；右上角逻辑 (1199,0) -> 物理 (0,1)
        assertArrayEquals(new int[]{0, 1},
                DisplayTouchMap.map(300, 0, 300, 400, 1200, 1600, 1));
        // 270°：左上角逻辑 (0,0) -> 物理 (1600,0) 夹到 1599
        assertArrayEquals(new int[]{1599, 0},
                DisplayTouchMap.map(0, 0, 300, 400, 1200, 1600, 3));
    }
}
