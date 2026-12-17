package top.bogey.touch_tool.service.display;

// 全部时间用 uptimeMillis。连续操作结束后先恢复常规采集，长时间无请求再进入低频档。
final class DisplayFrameRate {
    static final int IDLE = 1;
    static final int NORMAL = 5;
    static final int ACTIVE = 10;
    private static final int BURST_INTERVAL_MS = 250;
    private static final int BURST_DURATION_MS = 1000;
    private static final int IDLE_AFTER_MS = 5000;
    private long lastActivity;
    private long activeUntil;
    private boolean hasRequest;

    DisplayFrameRate(long now) {
        reset(now);
    }

    // 重新租入或关掉最后一个窗口，从常规档重新计时。
    synchronized void reset(long now) {
        lastActivity = now;
        activeUntil = 0;
        hasRequest = false;
    }

    // 单次截图直接读取，短时间内重复截图或操作才升档。
    synchronized void request(long now) {
        if (hasRequest && now - lastActivity <= BURST_INTERVAL_MS) activeUntil = now + BURST_DURATION_MS;
        lastActivity = now;
        hasRequest = true;
    }

    // 录制单独要求 10 帧，不计入预览。黑屏探测期间保留足够样本。
    synchronized int fps(long now, boolean preview, boolean recording, boolean probing) {
        if (preview) return DisplaySession.PREVIEW_MAX_FPS;
        if (recording || now < activeUntil) return ACTIVE;
        return !probing && now - lastActivity >= IDLE_AFTER_MS ? IDLE : NORMAL;
    }
}
