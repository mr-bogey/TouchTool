package top.bogey.touch_tool.utils.sensor;

/**
 * 倒立判定：把重力向量归一成「顶部朝下程度」u = -y / |g|，
 * u ≥ cos θ 视为倒立（θ 为允许偏离完全倒立的角度）；带释放滞回与持续时长确认。
 * 纯 Java 实现，供 JVM 单测直接构造。
 */
public class InvertDetector {
    public final static float GRAVITY_EARTH = 9.80665f;
    // 角度档：下标与 R.array.invert_angle 逐位对应（0=严格 30°、1=适中 40°、2=宽松 55°）
    // 三档都取较宽的值：手持倒立时手机平面通常相对重力方向再倾斜 20°~40°，
    // 窄带会要求「摆得正」才触发；宽带的代价由释放滞回与熔断兜住
    public final static int[] ANGLE_DEGREES = {30, 40, 55};
    public final static int DEFAULT_ANGLE_INDEX = 1;
    // 重力模长窗口：甩动、自由落体、碰撞瞬态的数据不可信，直接丢弃
    private final static float MIN_MAG = GRAVITY_EARTH * 0.75f;
    private final static float MAX_MAG = GRAVITY_EARTH * 1.25f;

    private final float triggerCos;
    private final float releaseCos;
    private final long dwellMs;

    // 是否允许触发：触发一次后要明显离开倒立带才重新武装
    private boolean armed = true;
    // 倒立候选开始时间，-1 表示当前不在候选
    private long candidateSince = -1;

    public InvertDetector(float triggerDeg, float releaseDeg, long dwellMs) {
        this.triggerCos = (float) Math.cos(Math.toRadians(triggerDeg));
        // 释放角比触发角大 releaseDeg：阈值附近抖动时不会反复触发；0 表示离开触发带即可重新武装
        this.releaseCos = (float) Math.cos(Math.toRadians(triggerDeg + Math.max(0f, releaseDeg)));
        this.dwellMs = Math.max(dwellMs, 0);
    }

    // 喂一次重力向量（m/s²）与时间戳（ms），返回 true 表示应执行息屏
    public boolean update(float x, float y, float z, long now) {
        if (!valid(x, y, z)) {
            candidateSince = -1;
            return false;
        }
        float u = -y / magnitude(x, y, z);
        if (u >= triggerCos) {
            if (candidateSince < 0) candidateSince = now;
            if (armed && now - candidateSince >= dwellMs) {
                armed = false;
                candidateSince = -1;
                return true;
            }
        } else {
            candidateSince = -1;
            if (u <= releaseCos) armed = true;
        }
        return false;
    }

    // 当前帧是否落在倒立带：亮屏快判用，连续多帧命中才确认
    public boolean inBand(float x, float y, float z) {
        if (!valid(x, y, z)) return false;
        return -y / magnitude(x, y, z) >= triggerCos;
    }

    // 重新武装并清掉候选计时（用户取消、姿态恢复时调用）
    public void reset() {
        armed = true;
        candidateSince = -1;
    }

    // 外部已经确认过触发（如亮屏快判命中）时调用：保持未武装，直到明显离开倒立带才重新允许触发
    public void disarm() {
        armed = false;
        candidateSince = -1;
    }

    public boolean isArmed() {
        return armed;
    }

    private static boolean valid(float x, float y, float z) {
        float mag = magnitude(x, y, z);
        return mag >= MIN_MAG && mag <= MAX_MAG;
    }

    private static float magnitude(float x, float y, float z) {
        return (float) Math.sqrt(x * x + y * y + z * z);
    }
}
