package top.bogey.touch_tool.utils.sensor;

/**
 * 倒立开始卡的判定参数：角度档、释放滞回、持续确认、亮屏快判窗口与熔断三项。
 * 纯 Java 实现，构造时统一夹紧到合法范围；同一组参数算出同一个 signature，
 * 用来把「监控服务按某组参数判定出的事件」和「卡片自己的参数」对上。
 */
public final class InvertConfig {
    // 默认值：释放滞回 3°、持续确认 200ms、快判窗口 400ms；
    // 熔断默认关闭（窗口 0 秒、次数 5），熔断窗口与次数任一为 0 都不熔断
    public static final int DEFAULT_RELEASE_DEG = 3;
    public static final int DEFAULT_DWELL_MS = 200;
    public static final int DEFAULT_QUICK_WINDOW_MS = 400;
    public static final int DEFAULT_FUSE_WINDOW_MS = 0;
    public static final int DEFAULT_FUSE_COUNT = 5;
    public static final int DEFAULT_FUSE_PAUSE_MS = 30_000;

    // 可调上界：超出按边界取值（熔断窗口/暂停在卡上以秒填写，换算成毫秒后再夹紧）
    public static final int MAX_RELEASE_DEG = 90;
    public static final int MAX_DWELL_MS = 10_000;
    public static final int MAX_QUICK_WINDOW_MS = 10_000;
    public static final int MAX_FUSE_WINDOW_MS = 600_000;
    public static final int MAX_FUSE_COUNT = 1000;
    public static final int MAX_FUSE_PAUSE_MS = 600_000;

    private final int angleIndex;
    private final int releaseDeg;
    private final int dwellMs;
    private final int quickWindowMs;
    private final int fuseWindowMs;
    private final int fuseCount;
    private final int fusePauseMs;

    public InvertConfig(int angleIndex, int releaseDeg, int dwellMs, int quickWindowMs,
                        int fuseWindowMs, int fuseCount, int fusePauseMs) {
        this.angleIndex = Math.clamp(angleIndex, 0, InvertDetector.ANGLE_DEGREES.length - 1);
        this.releaseDeg = Math.clamp(releaseDeg, 0, MAX_RELEASE_DEG);
        this.dwellMs = Math.clamp(dwellMs, 0, MAX_DWELL_MS);
        this.quickWindowMs = Math.clamp(quickWindowMs, 0, MAX_QUICK_WINDOW_MS);
        this.fuseWindowMs = Math.clamp(fuseWindowMs, 0, MAX_FUSE_WINDOW_MS);
        this.fuseCount = Math.clamp(fuseCount, 0, MAX_FUSE_COUNT);
        this.fusePauseMs = Math.clamp(fusePauseMs, 0, MAX_FUSE_PAUSE_MS);
    }

    public int angleIndex() {
        return angleIndex;
    }

    // 触发角：偏离完全倒立多少度算进入倒立带
    public int triggerDeg() {
        return InvertDetector.ANGLE_DEGREES[angleIndex];
    }

    public int releaseDeg() {
        return releaseDeg;
    }

    public int dwellMs() {
        return dwellMs;
    }

    public int quickWindowMs() {
        return quickWindowMs;
    }

    // 熔断统计窗口；0 表示不熔断（与 fuseCount 任一为 0 即可）
    public int fuseWindowMs() {
        return fuseWindowMs;
    }

    // 熔断次数；0 表示不熔断（与 fuseWindowMs 任一为 0 即可）
    public int fuseCount() {
        return fuseCount;
    }

    public int fusePauseMs() {
        return fusePauseMs;
    }

    // 参数指纹：同一组参数只跑一条判定规则，卡片也只响应自己这组参数的事件
    public String signature() {
        return angleIndex + "|" + releaseDeg + "|" + dwellMs + "|" + quickWindowMs
                + "|" + fuseWindowMs + "|" + fuseCount + "|" + fusePauseMs;
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) return true;
        if (!(object instanceof InvertConfig that)) return false;
        return signature().equals(that.signature());
    }

    @Override
    public int hashCode() {
        return signature().hashCode();
    }

    @Override
    public String toString() {
        return "InvertConfig{" + signature() + "}";
    }
}
