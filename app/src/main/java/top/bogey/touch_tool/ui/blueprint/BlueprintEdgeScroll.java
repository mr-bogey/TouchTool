package top.bogey.touch_tool.ui.blueprint;

/**
 * 蓝图拖动的边缘自动滚动（纯数学）：指针进入边缘带后，每帧给画布一个带符号的位移，
 * 越靠近边缘越快。只算数值、不碰 View，便于单测把「中间不动、边缘向外、越靠边越快」钉死。
 */
public final class BlueprintEdgeScroll {
    // 边缘感应带宽度（dp）
    public static final float ZONE_DP = 48f;
    // 刚进入感应带与贴到边缘时的每帧位移（dp）
    public static final float MIN_STEP_DP = 2f;
    public static final float MAX_STEP_DP = 10f;
    // 每帧间隔，约 60fps
    public static final long INTERVAL_MS = 16L;

    private BlueprintEdgeScroll() {
    }

    /**
     * 计算某个轴上的画布位移。
     *
     * @param pointer    指针在该轴上的屏幕坐标
     * @param size       画布在该轴上的尺寸
     * @param zonePx     边缘感应带宽度（像素），超过尺寸一半时按一半算
     * @param minStepPx  刚进入感应带的每帧位移
     * @param maxStepPx  贴边时的每帧位移
     * @return 正数表示把画布往正方向推（露出左边/上边的更多内容），负数相反，0 表示不滚动
     */
    public static float step(float pointer, float size, float zonePx, float minStepPx, float maxStepPx) {
        if (size <= 0f || zonePx <= 0f || maxStepPx <= 0f) return 0f;
        float zone = Math.min(zonePx, size / 2f);
        float min = Math.max(0f, Math.min(minStepPx, maxStepPx));
        float max = Math.max(min, maxStepPx);

        if (pointer < zone) {
            float depth = clamp01((zone - pointer) / zone);
            return min + (max - min) * depth;
        }
        if (pointer > size - zone) {
            float depth = clamp01((pointer - (size - zone)) / zone);
            return -(min + (max - min) * depth);
        }
        return 0f;
    }

    private static float clamp01(float value) {
        if (value < 0f) return 0f;
        if (value > 1f) return 1f;
        return value;
    }
}
