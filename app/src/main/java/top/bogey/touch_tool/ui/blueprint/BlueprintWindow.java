package top.bogey.touch_tool.ui.blueprint;

/**
 * 蓝图视口窗口的纯数学：什么时候窗口化、首批物化多少张、窗口外扩多少。
 * 只做数值推导、不碰 View，便于单测把「首批上限不随总卡数增长」这条钉死。
 */
public final class BlueprintWindow {
    // 超过该数量启用视口窗口：小任务仍全量物化，行为与旧版一致
    public static final int VIRTUALIZE_THRESHOLD = 80;
    // 窗口相对视口每边的外扩比例：0.35 屏，约半屏预取
    public static final float MARGIN_RATIO = 0.35f;
    // 首批在「一屏可见卡」之外多建的张数
    public static final int PREFETCH_COUNT = 8;
    // 首批上限的下界（视口里一张卡都没有时也要能把画面撑起来）与上界（密集网格不把窗口撑回百张）
    public static final int MIN_LIMIT = 8;
    public static final int MAX_LIMIT = 48;

    // 编辑缩放下限以上仍可保留真实卡片，只省略难以操作的针脚值控件。
    public static final float WIDGET_SCALE = 0.35f;
    public static final int WIDGET_PREFETCH_COUNT = 3;

    // 用离视口最近的边计算距离，角落按较远的轴判断。单位与画布偏移一致。
    public static float distance(float left, float top, float right, float bottom, float width, float height) {
        return Math.max(0f, Math.max(Math.max(-right, left - width), Math.max(-bottom, top - height)));
    }

    // 仅为紧邻屏幕的少量卡片预建值控件，外圈只建骨架。
    public static boolean prefetchWidgets(float scale, float distance, float margin, int rank) {
        return scale >= WIDGET_SCALE && distance <= margin / 3f && rank < WIDGET_PREFETCH_COUNT;
    }

    private BlueprintWindow() {
    }

    /**
     * 首批物化上限：一屏可见卡 + 半屏预取，再夹到 [MIN_LIMIT, MAX_LIMIT]。
     * 上限与任务总卡数无关，1000 卡与 100 卡的首帧物化量接近。
     */
    public static int windowLimit(int visibleCount) {
        int visible = Math.max(0, visibleCount);
        return Math.max(MIN_LIMIT, Math.min(MAX_LIMIT, visible + PREFETCH_COUNT));
    }

    /** 窗口外扩边距（像素）：按屏幕长边取比例，横竖屏一致 */
    public static float margin(float width, float height) {
        return Math.max(width, height) * MARGIN_RATIO;
    }

    /** 两矩形是否相交；任一边为空（宽或高为 0）都算不相交（与 RectF.intersects 一致） */
    public static boolean intersects(float l1, float t1, float r1, float b1,
                                     float l2, float t2, float r2, float b2) {
        if (l1 >= r1 || t1 >= b1 || l2 >= r2 || t2 >= b2) return false;
        return l1 < r2 && l2 < r1 && t1 < b2 && t2 < b1;
    }
}
