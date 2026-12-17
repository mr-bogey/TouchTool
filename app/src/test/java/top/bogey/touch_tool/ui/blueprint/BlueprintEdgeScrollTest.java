package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// 边缘自动滚动：中间不动、两侧向外、越靠边越快
public class BlueprintEdgeScrollTest {

    private static final float SIZE = 1080f;
    private static final float ZONE = 126f;      // 48dp @ 2.625
    private static final float MIN = 5.25f;      // 2dp
    private static final float MAX = 26.25f;     // 10dp

    @Test
    public void noScrollInMiddle() {
        assertEquals(0f, BlueprintEdgeScroll.step(SIZE / 2f, SIZE, ZONE, MIN, MAX), 0.0001f);
        assertEquals(0f, BlueprintEdgeScroll.step(ZONE, SIZE, ZONE, MIN, MAX), 0.0001f);
        assertEquals(0f, BlueprintEdgeScroll.step(SIZE - ZONE, SIZE, ZONE, MIN, MAX), 0.0001f);
    }

    @Test
    public void scrollDirectionPointsInward() {
        // 靠近左边：画布往正方向推（露出左侧内容）
        assertTrue(BlueprintEdgeScroll.step(10f, SIZE, ZONE, MIN, MAX) > 0f);
        // 靠近右边：反向
        assertTrue(BlueprintEdgeScroll.step(SIZE - 10f, SIZE, ZONE, MIN, MAX) < 0f);
    }

    @Test
    public void speedGrowsTowardEdge() {
        float atEntry = BlueprintEdgeScroll.step(ZONE - 1f, SIZE, ZONE, MIN, MAX);
        float midZone = BlueprintEdgeScroll.step(ZONE / 2f, SIZE, ZONE, MIN, MAX);
        float atEdge = BlueprintEdgeScroll.step(0f, SIZE, ZONE, MIN, MAX);
        assertTrue(atEntry < midZone);
        assertTrue(midZone < atEdge);
        assertEquals(MAX, atEdge, 0.0001f);
    }

    @Test
    public void pointerOutsideViewStillScrollsAtMax() {
        // 手指滑出画布（负坐标 / 超出尺寸）时按贴边处理，不能反过来把画布推回去
        assertEquals(MAX, BlueprintEdgeScroll.step(-200f, SIZE, ZONE, MIN, MAX), 0.0001f);
        assertEquals(-MAX, BlueprintEdgeScroll.step(SIZE + 200f, SIZE, ZONE, MIN, MAX), 0.0001f);
    }

    @Test
    public void zoneIsClampedToHalfSize() {
        // 画布很窄时两侧感应带不重叠，中线附近不留「双向都命中」的区间
        assertEquals(0f, BlueprintEdgeScroll.step(50f, 100f, 500f, MIN, MAX), 0.0001f);
        assertTrue(BlueprintEdgeScroll.step(0f, 100f, 500f, MIN, MAX) > 0f);
        assertTrue(BlueprintEdgeScroll.step(100f, 100f, 500f, MIN, MAX) < 0f);
        // 非法尺寸不滚动
        assertEquals(0f, BlueprintEdgeScroll.step(10f, 0f, ZONE, MIN, MAX), 0.0001f);
    }
}
