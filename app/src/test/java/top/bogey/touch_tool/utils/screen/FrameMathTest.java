package top.bogey.touch_tool.utils.screen;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// 画面变化/换页阈值
public class FrameMathTest {
    @Test
    public void thresholds() {
        FrameMath.Result two = FrameMath.ofCounts(2, 288);
        assertFalse(two.changed);
        assertFalse(two.pageChanged);

        FrameMath.Result three = FrameMath.ofCounts(3, 288);
        assertTrue(three.changed);
        assertFalse(three.pageChanged);
        assertEquals(3, three.changedCells);
        assertEquals(288, three.totalCells);

        FrameMath.Result page = FrameMath.ofCounts(72, 288);
        assertTrue(page.pageChanged);
        assertEquals(0.25f, page.ratio, 0.001f);
    }

    @Test
    public void emptyFrame() {
        FrameMath.Result result = FrameMath.ofCounts(0, 0);
        assertFalse(result.changed);
        assertFalse(result.pageChanged);
        assertEquals(0f, result.ratio, 0.001f);
    }

    // C2：dHash 汉明距离与阈值常量
    @Test
    public void hashDistance() {
        assertEquals(0, FrameMath.hammingDistance(0L, 0L));
        assertEquals(64, FrameMath.hammingDistance(0L, -1L));
        assertEquals(1, FrameMath.hammingDistance(0b1010L, 0b1000L));
        assertTrue(FrameMath.HASH_CHANGED > 0);
    }
}
