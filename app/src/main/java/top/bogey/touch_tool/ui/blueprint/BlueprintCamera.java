package top.bogey.touch_tool.ui.blueprint;

/**
 * 蓝图画布相机的纯数学部分（偏移 + 缩放）。
 * 只做数值推导、不碰 View，便于单测把「缩放时锚点下的内容不动」这条不变量钉死：
 * 画布内容按 内容坐标 * 缩放 + 偏移 绘制，锚点缩放若算错，就会出现「双指一捏画面乱飞」。
 */
public final class BlueprintCamera {
    public static final float MIN_SCALE = 0.2f;
    public static final float MIN_OVERVIEW_SCALE = 0.025f;
    public static final float MAX_SCALE = 2f;

    private BlueprintCamera() {
    }

    // 缩放倍数夹取：缩小到 0.2、放大到 2 倍封顶
    public static float clampScale(float scale) {
        return Math.max(MIN_SCALE, Math.min(MAX_SCALE, scale));
    }

    // 手势允许进入总览。超大蓝图以适配整图后的倍率作为下限。
    static float clampGestureScale(float scale, float overviewFloor) {
        return Math.max(overviewFloor, Math.min(MAX_SCALE, scale));
    }

    // 把 offset 从 oldScale 换到 newScale：锚点 focus（屏幕坐标）下的内容在缩放前后保持不动
    public static float anchoredOffset(float offset, float focus, float oldScale, float newScale) {
        if (oldScale <= 0f || oldScale == newScale) return offset;
        return offset + (focus - offset) * (1f - newScale / oldScale);
    }

    // 两指同时移动时，让上帧中点下的内容跟到新的中点。
    static float movingFocusOffset(float offset, float previousFocus, float focus,
                                   float oldScale, float newScale) {
        return anchoredOffset(offset, previousFocus, oldScale, newScale) + focus - previousFocus;
    }
}
