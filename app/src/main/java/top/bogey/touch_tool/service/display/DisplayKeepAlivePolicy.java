package top.bogey.touch_tool.service.display;

// 屏生命周期策略（A3）：销毁 / 保留到空闲 / 保留指定分钟。
// flags 在建屏时定死，所以「是否销毁内容」必须在建屏前由本策略决定。纯 Java，可单测。
public final class DisplayKeepAlivePolicy {
    public static final int MODE_DESTROY = 0;
    public static final int MODE_KEEP_UNTIL_IDLE = 1;
    public static final int MODE_KEEP_MINUTES = 2;

    public static final int DEFAULT_MINUTES = 5;

    private final int mode;
    private final int minutes;

    private DisplayKeepAlivePolicy(int mode, int minutes) {
        this.mode = clampMode(mode);
        this.minutes = Math.max(1, Math.min(120, minutes <= 0 ? DEFAULT_MINUTES : minutes));
    }

    public static DisplayKeepAlivePolicy destroy() {
        return new DisplayKeepAlivePolicy(MODE_DESTROY, DEFAULT_MINUTES);
    }

    public static DisplayKeepAlivePolicy keepUntilIdle() {
        return new DisplayKeepAlivePolicy(MODE_KEEP_UNTIL_IDLE, DEFAULT_MINUTES);
    }

    public static DisplayKeepAlivePolicy keepMinutes(int minutes) {
        return new DisplayKeepAlivePolicy(MODE_KEEP_MINUTES, minutes);
    }

    public static DisplayKeepAlivePolicy of(int mode, int minutes) {
        return new DisplayKeepAlivePolicy(mode, minutes);
    }

    public int getMode() {
        return mode;
    }

    public int getMinutes() {
        return minutes;
    }

    // 建屏时是否需要带 DESTROY_CONTENT_ON_REMOVAL：只有「用完即销毁」才带
    public boolean destroyContentOnRemoval() {
        return mode == MODE_DESTROY;
    }

    // 归还时传给 DisplayLease 的策略编号
    public int leasePolicy() {
        return switch (mode) {
            case MODE_KEEP_UNTIL_IDLE -> DisplayLease.POLICY_KEEP_UNTIL_IDLE;
            case MODE_KEEP_MINUTES -> DisplayLease.POLICY_KEEP_MINUTES;
            default -> DisplayLease.POLICY_DESTROY;
        };
    }

    public String label() {
        return switch (mode) {
            case MODE_KEEP_UNTIL_IDLE -> "保留到空闲";
            case MODE_KEEP_MINUTES -> "保留 " + minutes + " 分钟";
            default -> "任务结束销毁";
        };
    }

    public String toJson() {
        return mode + ":" + minutes;
    }

    // 任务代码/设置里的字符串：mode:minutes；空或非法回退销毁（旧任务行为不变）
    public static DisplayKeepAlivePolicy fromJson(String json) {
        if (json == null || json.isEmpty()) return destroy();
        String[] parts = json.split(":");
        try {
            int mode = Integer.parseInt(parts[0]);
            int minutes = parts.length > 1 ? Integer.parseInt(parts[1]) : DEFAULT_MINUTES;
            return of(mode, minutes);
        } catch (Throwable ignored) {
            return destroy();
        }
    }

    private static int clampMode(int mode) {
        return Math.max(MODE_DESTROY, Math.min(MODE_KEEP_MINUTES, mode));
    }
}
