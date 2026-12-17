package top.bogey.touch_tool.utils.tree;

import java.util.HashMap;
import java.util.Map;

// 无障碍事件节流（G8）：按事件类型分桶限频，防止窗口内容变化等洪泛事件打满总线与订阅方
public class EventThrottle {
    // 事件时间源：可注入，JVM 单测里用假时钟
    public interface Clock {
        long now();
    }

    private final long minIntervalMs;
    private final Clock clock;
    private final Map<Integer, Long> lastEmit = new HashMap<>();

    public EventThrottle(long minIntervalMs) {
        this(minIntervalMs, System::currentTimeMillis);
    }

    public EventThrottle(long minIntervalMs, Clock clock) {
        this.minIntervalMs = Math.max(minIntervalMs, 0);
        this.clock = clock;
    }

    // 同类型事件距上次放行不足最小间隔时丢弃；不同类型各自分桶互不影响
    public synchronized boolean allow(int type) {
        long now = clock.now();
        Long last = lastEmit.get(type);
        if (last != null && now - last < minIntervalMs) return false;
        lastEmit.put(type, now);
        return true;
    }

    // 调试用：已登记分桶数
    public synchronized int bucketCount() {
        return lastEmit.size();
    }
}
