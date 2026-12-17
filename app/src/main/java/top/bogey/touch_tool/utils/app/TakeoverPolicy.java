package top.bogey.touch_tool.utils.app;

import java.util.ArrayDeque;

import top.bogey.touch_tool.service.display.TakeoverSnapshot;

// 每次任务独立计时。重复窗口事件不延长等待，拖动小窗或改变模式才重新计时。
final class TakeoverPolicy {
    static final int CONFIRM_MS = 2000;
    static final int GUARD_MS = 1500;
    private static final int[] RETRIES = {500, 1500};
    private final ArrayDeque<Long> returns = new ArrayDeque<>();
    private TakeoverSnapshot pending;
    private long due;
    private int delay;
    private int failures;

    long waitUntil(TakeoverSnapshot snapshot, int seconds, long now) {
        int ms = Math.min(10, Math.max(0, seconds)) * 1000;
        if (!snapshot.equals(pending) || delay != ms) {
            pending = snapshot;
            delay = ms;
            due = now + ms;
        }
        return due;
    }

    // 点击倒计时只提前复查，若用户又切换了窗口，仍按新状态重新等待。
    void expedite() {
        if (pending != null) due = 0;
    }

    // 只在新一轮接管或明确取消时清理重试次数。
    void cancel() {
        pending = null;
        failures = 0;
    }

    long retry(long now) {
        if (failures == RETRIES.length) return -1;
        due = now + RETRIES[failures++];
        return due;
    }

    // 仅统计移回成功后再次回到主屏的次数，普通窗口抖动和移动失败不计。
    boolean repeatedReturn(long now) {
        while (!returns.isEmpty() && now - returns.peekFirst() >= 30_000) returns.removeFirst();
        returns.addLast(now);
        return returns.size() >= 3;
    }

    void reset() {
        returns.clear();
        cancel();
    }
}
