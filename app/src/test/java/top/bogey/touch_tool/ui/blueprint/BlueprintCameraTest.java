package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

// 相机数学：缩放锚点不跑偏、倍数边界
public class BlueprintCameraTest {

    // 锚点下的内容在缩放前后落在同一屏幕位置（算错就是「双指一捏画面乱跳」）
    @Test
    public void anchoredOffsetKeepsFocusContent() {
        float offset = 37.5f;
        float focus = 421f;
        float oldScale = 0.75f;
        float content = (focus - offset) / oldScale;

        float newOffset = BlueprintCamera.anchoredOffset(offset, focus, oldScale, 1.4f);
        assertEquals(focus, content * 1.4f + newOffset, 0.01f);

        float offsetOut = BlueprintCamera.anchoredOffset(offset, focus, oldScale, 0.2f);
        assertEquals(focus, content * 0.2f + offsetOut, 0.01f);
    }

    @Test
    public void anchoredOffsetIsNoOpAtSameScale() {
        assertEquals(123.4f, BlueprintCamera.anchoredOffset(123.4f, 800f, 0.75f, 0.75f), 0.0001f);
        // 缩放为 0 属于非法输入，保持原偏移，不能把画面甩到无穷远
        assertEquals(123.4f, BlueprintCamera.anchoredOffset(123.4f, 800f, 0f, 0.5f), 0.0001f);
    }

    @Test
    public void movingPinchMidpointCarriesItsContentAtEveryScale() {
        float offset = 37.5f;
        float previousFocus = 420f;
        float movedFocus = 463f;
        float oldScale = 0.75f;
        float content = (previousFocus - offset) / oldScale;
        for (float scale : new float[]{0.2f, oldScale, 1.4f}) {
            float result = BlueprintCamera.movingFocusOffset(offset, previousFocus, movedFocus, oldScale, scale);
            assertEquals(movedFocus, content * scale + result, 0.01f);
        }
    }

    @Test
    public void clampScaleCapsBothEnds() {
        assertEquals(BlueprintCamera.MIN_SCALE, BlueprintCamera.clampScale(0.01f), 0.0001f);
        assertEquals(BlueprintCamera.MAX_SCALE, BlueprintCamera.clampScale(9f), 0.0001f);
        assertEquals(1.25f, BlueprintCamera.clampScale(1.25f), 0.0001f);
    }

    // 连续缩放（放大→缩小→到边界）不产生累计漂移
    @Test
    public void repeatedZoomKeepsFocusStable() {
        float offset = -60f;
        float focus = 300f;
        float scale = 0.75f;
        float content = (focus - offset) / scale;

        for (float target : new float[]{1.6f, 0.4f, 2f, 0.2f, 1f}) {
            offset = BlueprintCamera.anchoredOffset(offset, focus, scale, target);
            scale = target;
            assertEquals(focus, content * scale + offset, 0.05f);
        }
    }
}
