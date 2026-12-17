package top.bogey.touch_tool.utils.sensor;

/**
 * 翻转判定：把重力向量 z 轴归一成「屏幕朝上 / 屏幕朝下 / 过渡带」三种朝向，
 * 新朝向要稳定一小段时间才认可，只在稳定迁移时给出方向掩码，供「传感器 / 翻转」按所选方向过滤。
 */
public class FlipDetector {
    // 方向掩码：与「翻转方向」下拉的三项对应，一次迁移可以同时命中多项（朝上→朝下也算任意方向→朝下）
    public final static int UP_TO_DOWN = 1;       // 屏幕朝上 → 屏幕朝下
    public final static int DOWN_TO_UP = 1 << 1;  // 屏幕朝下 → 屏幕朝上
    public final static int ANY_TO_DOWN = 1 << 2; // 任意方向 → 屏幕朝下

    // 朝下判定收紧到「设备正面与水平面夹角 ≤ 15°」：平放朝下 z≈-9.8，15° 时 z≈-9.47；
    // 16.6°≈-9.4、20°≈-9.2、30°≈-8.5、52°≈-6.0 都落在过渡带，不再算扣下。
    public final static float DOWN_MAX_TILT_DEG = 15f;
    private final static float GRAVITY_EARTH = 9.80665f;
    private final static float DOWN_Z = -(float) (GRAVITY_EARTH * Math.cos(Math.toRadians(DOWN_MAX_TILT_DEG)));
    // 朝上只要屏幕不再朝下即可（z ≥ -2），用于「屏幕朝下 → 屏幕朝上」的拿起判定
    private final static float UP_Z = -2f;
    // 新朝向稳定这么久才认可：入袋、甩动这类瞬时过冲不触发
    private final static long DWELL_MS = 300;

    private final static int ORIENT_UNKNOWN = 0;
    private final static int ORIENT_UP = 1;
    private final static int ORIENT_DOWN = 2;
    private final static int ORIENT_OTHER = 3;

    private final long cooldown;
    // 是否收到过采样：首次采样只定朝向不触发，避免服务刚起来时误报
    private boolean hasSample;
    // 已确认朝向与待确认朝向：候选朝向连续保持 DWELL_MS 才提交
    private int currentOrient = ORIENT_UNKNOWN;
    private int candidateOrient = ORIENT_UNKNOWN;
    private long candidateSince;
    // 最近一次确认的朝上/朝下：过渡带不更新它，所以「朝上 → 过渡带 → 朝下」仍算朝上→朝下
    private int lastStableOrient = ORIENT_UNKNOWN;
    private boolean hasEvent;
    private long lastEventTime;

    public FlipDetector(long cooldown) {
        this.cooldown = Math.max(cooldown, 0);
    }

    // 喂一次重力 z 轴采样，返回本次命中的方向掩码；0 表示不触发
    public int update(float z, long now) {
        int orient = z >= UP_Z ? ORIENT_UP : (z <= DOWN_Z ? ORIENT_DOWN : ORIENT_OTHER);
        if (!hasSample) {
            hasSample = true;
            currentOrient = orient;
            candidateOrient = orient;
            candidateSince = now;
            if (orient != ORIENT_OTHER) lastStableOrient = orient;
            return 0;
        }
        // 候选朝向一变就重新计时：反复抖动时永远等不到稳定窗口
        if (orient != candidateOrient) {
            candidateOrient = orient;
            candidateSince = now;
            return 0;
        }
        if (candidateOrient == currentOrient) return 0;
        if (now - candidateSince < DWELL_MS) return 0;

        int from = lastStableOrient;
        currentOrient = candidateOrient;
        if (candidateOrient == ORIENT_OTHER) return 0; // 过渡带只用来隔开上下，本身不触发

        lastStableOrient = candidateOrient;
        if (hasEvent && now - lastEventTime < cooldown) return 0;

        int mask = 0;
        if (candidateOrient == ORIENT_DOWN) {
            if (from == ORIENT_UP) mask |= UP_TO_DOWN;
            mask |= ANY_TO_DOWN;
        } else if (from == ORIENT_DOWN) {
            mask |= DOWN_TO_UP;
        }
        if (mask != 0) {
            hasEvent = true;
            lastEventTime = now;
        }
        return mask;
    }
}
