package top.bogey.touch_tool.ui.blueprint;

/**
 * 蓝图网格的纯数学：极缩小步长降级（LOD）与细线渐隐。
 * 只做数值推导、不碰 View，避免把「缩小到 0.2 倍时一格只有两三像素」的判断散落在绘制代码里。
 */
public final class BlueprintGrid {
    // 生效步长下限：缩放后的步长低于它就把步长乘 10，避免极缩放下线条过密
    public static final float MIN_STEP_DP = 4f;
    // 一次降级放大 10 倍，最多降 2 级（本画布最小缩放 0.2，一级就够）
    public static final int LOD_FACTOR = 10;
    public static final int MAX_LOD = 2;
    // 细线在最大降级后的透明度系数，避免完全消失后看不出网格
    public static final float MIN_ALPHA_SCALE = 0.2f;

    // 三档线宽与基准透明度，跟旧版逐条 drawLine 时的取值保持一致
    public static final float THIN_STROKE = 0.5f;
    public static final float BIG_STROKE = 2f;
    public static final float CENTER_STROKE = 5f;
    public static final int BASE_ALPHA = 50;
    // 每隔多少格画一条粗线
    public static final int BIG_EVERY = 10;

    private BlueprintGrid() {
    }

    // 缩放后的基础步长 → 实际绘制步长（按 10 倍逐级降级，直到不小于 minStepPx）
    public static float step(float baseStepPx, float minStepPx) {
        return baseStepPx * (float) Math.pow(LOD_FACTOR, lodLevel(baseStepPx, minStepPx));
    }

    // 降级级数：0 表示按原步长绘制
    public static int lodLevel(float baseStepPx, float minStepPx) {
        if (baseStepPx <= 0f || minStepPx <= 0f) return 0;
        int level = 0;
        float step = baseStepPx;
        while (step < minStepPx && level < MAX_LOD) {
            step *= LOD_FACTOR;
            level++;
        }
        return level;
    }

    // 细线透明度系数：没有降级时保持原样，降级后随级数渐隐
    public static float thinAlphaScale(int lodLevel) {
        if (lodLevel <= 0) return 1f;
        float level = Math.min(lodLevel, MAX_LOD);
        return MIN_ALPHA_SCALE + (1f - MIN_ALPHA_SCALE) * (1f - level / MAX_LOD);
    }

    // 细线实际透明度（0~255）
    public static int thinAlpha(int lodLevel) {
        return Math.round(BASE_ALPHA * thinAlphaScale(lodLevel));
    }
}
