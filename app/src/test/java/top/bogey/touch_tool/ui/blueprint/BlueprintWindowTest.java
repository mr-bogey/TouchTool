package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// 视口窗口的纯数学：首批上限不随总卡数增长，窗口外扩按屏幕长边算
public class BlueprintWindowTest {

    @Test
    public void windowLimitIsVisibleCountPlusPrefetchAndClamped() {
        // 一屏 + 半屏预取，上下都夹住：小视口不会只建一两张，密集网格也不会把窗口撑回百张
        assertEquals(BlueprintWindow.MIN_LIMIT, BlueprintWindow.windowLimit(0));
        assertEquals(8 + BlueprintWindow.PREFETCH_COUNT, BlueprintWindow.windowLimit(8));
        assertEquals(20 + BlueprintWindow.PREFETCH_COUNT, BlueprintWindow.windowLimit(20));
        assertEquals(BlueprintWindow.MAX_LIMIT, BlueprintWindow.windowLimit(200));
        // 上限只跟视口内可见卡数有关：可见 20 张就是 20 + 预取，再多也只到 MAX_LIMIT
        assertEquals(20 + BlueprintWindow.PREFETCH_COUNT, BlueprintWindow.windowLimit(20));
        assertEquals(BlueprintWindow.MAX_LIMIT, BlueprintWindow.windowLimit(1000));
        // 负数（尺寸未就绪/统计异常）也按 0 处理，不返回负上限
        assertEquals(BlueprintWindow.MIN_LIMIT, BlueprintWindow.windowLimit(-5));
    }

    @Test
    public void windowLimitNeverExceedsItselfAtBoundaries() {
        int previous = -1;
        for (int visible = 0; visible <= 200; visible++) {
            int limit = BlueprintWindow.windowLimit(visible);
            assertTrue("上限必须单调不减", limit >= previous);
            previous = limit;
            assertTrue(limit >= BlueprintWindow.MIN_LIMIT);
            assertTrue(limit <= BlueprintWindow.MAX_LIMIT);
        }
    }

    @Test
    public void marginUsesLongerScreenSideWithFixedRatio() {
        assertEquals(1000f * BlueprintWindow.MARGIN_RATIO, BlueprintWindow.margin(1000f, 500f), 0.0001f);
        // 横屏同理：取长边，四边外扩一致，不随方向抖动
        assertEquals(1000f * BlueprintWindow.MARGIN_RATIO, BlueprintWindow.margin(500f, 1000f), 0.0001f);
    }

    // 屏内和贴边距离为零，四边及斜角都按屏幕像素计算。
    @Test
    public void distanceToViewportUsesNearestEdges() {
        assertEquals(0, BlueprintWindow.distance(-5, -5, 10, 10, 100, 200), 0);
        assertEquals(0, BlueprintWindow.distance(100, 20, 110, 40, 100, 200), 0);
        assertEquals(12, BlueprintWindow.distance(-22, 20, -12, 40, 100, 200), 0);
        assertEquals(21, BlueprintWindow.distance(105, -32, 120, -21, 100, 200), 0);
        assertEquals(30, BlueprintWindow.distance(110, 230, 140, 240, 100, 200), 0);
    }

    // 同时约束倍率、距离和数量，防止密集卡片把预加载区撑满。
    @Test
    public void editorPrefetchRequiresAllThreeLimits() {
        assertTrue(BlueprintWindow.prefetchWidgets(0.35f, 100, 300, 2));
        assertFalse(BlueprintWindow.prefetchWidgets(0.34f, 0, 300, 0));
        assertFalse(BlueprintWindow.prefetchWidgets(1, 101, 300, 0));
        assertFalse(BlueprintWindow.prefetchWidgets(1, 0, 300, 3));
    }

    @Test
    public void intersectsIgnoresEmptyRectanglesAndTouchingEdges() {
        assertTrue(BlueprintWindow.intersects(0, 0, 10, 10, 5, 5, 15, 15));
        assertTrue(BlueprintWindow.intersects(0, 0, 10, 10, -5, -5, 5, 5));
        // 贴边不算相交（与 RectF.intersects 一致），否则窗口边界会多圈一批卡
        assertFalse(BlueprintWindow.intersects(0, 0, 10, 10, 10, 0, 20, 10));
        assertFalse(BlueprintWindow.intersects(0, 0, 10, 10, 20, 20, 30, 30));
        // 零宽/零高的矩形不算相交
        assertFalse(BlueprintWindow.intersects(0, 0, 10, 10, 5, 5, 5, 5));
        assertFalse(BlueprintWindow.intersects(5, 5, 5, 5, 0, 0, 10, 10));
    }
}
