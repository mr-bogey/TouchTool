package top.bogey.touch_tool.ui.blueprint.card;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// 拖动跟手换算：整格位移 × 屏幕格距 + 余量恒等于指针位移（1:1 跟手），余量不超半格
public class CardDragMathTest {

    private static final float CONTENT_GRID = 36f;   // 12dp × 密度 3

    // 一个拖动序列走下来，卡片视觉位移必须与指针位移一致；缩放不为 1 时最容易算错
    @Test
    public void trackingIsOneToOneInScreenPixels() {
        for (float scale : new float[]{0.2f, 0.5f, 0.75f, 1f, 1.3f, 2f}) {
            float step = CardDragMath.screenStep(CONTENT_GRID, scale);
            CardDragMath.Tracker tracker = new CardDragMath.Tracker();
            tracker.start(0f, 0f);
            int cells = 0;
            // 指针以 7px 步长单向走 600px：既有换格，也有大量「不足一格」的帧
            for (float pointer = 7f; pointer <= 600f; pointer += 7f) {
                tracker.update(pointer, pointer / 2f, CONTENT_GRID, scale);
                cells += tracker.getDx();
                assertEquals("缩放 " + scale + " 时卡片没跟上指针",
                        pointer, cells * step + tracker.getRestX(), 0.01f);
                assertTrue("余量不能超过半格", Math.abs(tracker.getRestX()) <= step / 2f + 0.01f);
                assertTrue("余量不能超过半格", Math.abs(tracker.getRestY()) <= step / 2f + 0.01f);
            }
        }
    }

    // 反方向、来回走也不积累漂移（余量随换格正负翻转，不能留着上一次的符号）
    @Test
    public void trackingHasNoDriftWhenReversing() {
        float scale = 0.75f;
        float step = CardDragMath.screenStep(CONTENT_GRID, scale);
        CardDragMath.Tracker tracker = new CardDragMath.Tracker();
        tracker.start(-120f, 0f);
        int cells = 0;
        for (float pointer : new float[]{-120f, -80f, -200f, 40f, -30f, 900f, -900f}) {
            tracker.update(pointer, 0f, CONTENT_GRID, scale);
            cells += tracker.getDx();
            assertEquals(pointer + 120f, cells * step + tracker.getRestX(), 0.01f);
        }
    }

    // 网格/缩放非正数属于非法状态：不换格、余量就是全部位移，不能除零
    @Test
    public void degenerateStepMovesNothing() {
        CardDragMath.Tracker tracker = new CardDragMath.Tracker();
        tracker.start(0f, 0f);
        tracker.update(100f, 40f, 0f, 0.75f);
        assertEquals(0, tracker.getDx());
        assertEquals(0, tracker.getDy());
        assertEquals(100f, tracker.getRestX(), 0.0001f);
        assertEquals(40f, tracker.getRestY(), 0.0001f);

        tracker.update(100f, 40f, CONTENT_GRID, 0f);
        assertEquals(0, tracker.getDx());
        assertEquals(100f, tracker.getRestX(), 0.0001f);
    }

    // 起拖时对齐基准：之前那段起拖门槛（slop）不再补跳给卡片
    @Test
    public void startResetsBaselineWithoutJump() {
        CardDragMath.Tracker tracker = new CardDragMath.Tracker();
        tracker.start(10f, 10f);
        tracker.update(10f, 10f, CONTENT_GRID, 0.75f);
        assertEquals(0, tracker.getDx());
        assertEquals(0f, tracker.getRestX(), 0.0001f);

        // 已经走掉 slop 之后再对齐一次：卡片从这里重新算，不把 20px 一次性补给卡片
        tracker.start(30f, 10f);
        tracker.update(30f, 10f, CONTENT_GRID, 0.75f);
        assertEquals(0, tracker.getDx());
        assertEquals(0f, tracker.getRestX(), 0.0001f);
    }
}
