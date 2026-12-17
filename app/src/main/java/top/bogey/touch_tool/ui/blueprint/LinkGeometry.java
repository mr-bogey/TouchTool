package top.bogey.touch_tool.ui.blueprint;

/**
 * 连线几何的纯数学：内容坐标与屏幕坐标的换算、几何版本比较。
 * 画布内容按「内容坐标 × 缩放 + 偏移」绘制，连线路径一旦改用内容坐标构建，
 * 平移/缩放就只改画布矩阵、不再重建路径；这条换算式抽出来才能单测把「不漂」钉死。
 */
public final class LinkGeometry {
    // 同一套算式重算出来的坐标，留一点浮点误差余量即可判等
    public static final float POINT_EPSILON = 0.01f;

    private LinkGeometry() {
    }

    /** 屏幕坐标 → 内容坐标：{@code screen = content * scale + offset + pan} 的反解 */
    public static float toContent(float screen, float offset, float pan, float scale) {
        if (scale <= 0f) return 0f;
        return (screen - offset - pan) / scale;
    }

    /** 内容坐标 → 屏幕坐标 */
    public static float toScreen(float content, float offset, float pan, float scale) {
        return content * scale + offset + pan;
    }

    /** 两次算出来的同一坐标是否一致 */
    public static boolean samePoint(float left, float right) {
        return Math.abs(left - right) < POINT_EPSILON;
    }

    /** 连线的四个端点坐标是否都没变（路径可以复用） */
    public static boolean sameLine(float x1, float y1, float x2, float y2,
                                   float cx1, float cy1, float cx2, float cy2) {
        return samePoint(x1, cx1) && samePoint(y1, cy1)
                && samePoint(x2, cx2) && samePoint(y2, cy2);
    }
}
