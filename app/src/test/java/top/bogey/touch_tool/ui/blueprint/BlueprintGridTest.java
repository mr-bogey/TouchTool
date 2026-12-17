package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// 网格 LOD：缩小到极限时按 10 倍降级，细线随之渐隐
public class BlueprintGridTest {

    @Test
    public void noLodAtNormalScale() {
        // 12dp 基础网格在 1 倍缩放：步长不变、细线满透明度
        assertEquals(0, BlueprintGrid.lodLevel(12f, 4f));
        assertEquals(12f, BlueprintGrid.step(12f, 4f), 0.0001f);
        assertEquals(BlueprintGrid.BASE_ALPHA, BlueprintGrid.thinAlpha(0));
    }

    @Test
    public void lodGrowsTenTimesWhenTooDense() {
        // 0.2 倍缩放下 12dp 只有 2.4dp，降一级到 24dp
        assertEquals(1, BlueprintGrid.lodLevel(2.4f, 4f));
        assertEquals(24f, BlueprintGrid.step(2.4f, 4f), 0.01f);
    }

    @Test
    public void lodIsCappedAndLevelNeverGrowsWithBaseStep() {
        // 极端情况最多降 MAX_LOD 级，不再无限放大
        assertEquals(BlueprintGrid.MAX_LOD, BlueprintGrid.lodLevel(0.01f, 4f));
        // 基础步长越大，需要的降级级数只会更少（放大到阈值以上后网格变密是预期行为）
        int previousLevel = BlueprintGrid.MAX_LOD;
        for (float base = 0.1f; base <= 40f; base += 0.1f) {
            int level = BlueprintGrid.lodLevel(base, 4f);
            assertTrue(level <= previousLevel);
            previousLevel = level;
            // 步长一定是基础步长的 10 的整数次幂倍
            float ratio = BlueprintGrid.step(base, 4f) / base;
            assertEquals(Math.round(ratio), ratio, 0.0001f);
            // 降级后不小于下限；已经用尽 LOD 级数时只能保持原倍数的步长
            assertTrue(BlueprintGrid.step(base, 4f) >= 4f || level == BlueprintGrid.MAX_LOD);
        }
    }

    @Test
    public void thinLineFadesWithLod() {
        int full = BlueprintGrid.thinAlpha(0);
        int first = BlueprintGrid.thinAlpha(1);
        int second = BlueprintGrid.thinAlpha(2);
        assertTrue(full > first);
        assertTrue(first > second);
        // 再降级也不会低于下限透明度
        assertEquals(blueprintMinAlpha(), BlueprintGrid.thinAlpha(BlueprintGrid.MAX_LOD));
        assertEquals(blueprintMinAlpha(), BlueprintGrid.thinAlpha(9));
    }

    private int blueprintMinAlpha() {
        return Math.round(BlueprintGrid.BASE_ALPHA * BlueprintGrid.MIN_ALPHA_SCALE);
    }
}
