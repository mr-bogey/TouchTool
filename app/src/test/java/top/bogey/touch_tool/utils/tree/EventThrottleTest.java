package top.bogey.touch_tool.utils.tree;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicLong;

// 无障碍事件节流（G8）：同类型限频、不同类型分桶，保障洪泛事件最多 10 次/秒
public class EventThrottleTest {
    @Test
    public void sameTypeThrottledToRateLimit() {
        AtomicLong clock = new AtomicLong(0);
        EventThrottle throttle = new EventThrottle(100, clock::get);

        int allowed = 0;
        for (int i = 0; i < 100; i++) {
            if (throttle.allow(32)) allowed++;
            clock.addAndGet(10); // 每 10ms 来一次 → 每 100ms 放行一次
        }
        // 100 个事件跨 1000ms，每 100ms 一个 → 10 次放行
        assertEquals(10, allowed);
    }

    @Test
    public void differentTypesHaveOwnBuckets() {
        AtomicLong clock = new AtomicLong(0);
        EventThrottle throttle = new EventThrottle(100, clock::get);

        assertTrue(throttle.allow(32));
        clock.addAndGet(10);
        // 类型不同不受对方桶影响
        assertTrue(throttle.allow(33));
        clock.addAndGet(10);
        assertFalse(throttle.allow(32));
        assertFalse(throttle.allow(33));
    }

    @Test
    public void zeroIntervalNeverDrops() {
        AtomicLong clock = new AtomicLong(0);
        EventThrottle throttle = new EventThrottle(0, clock::get);
        for (int i = 0; i < 100; i++) {
            assertTrue(throttle.allow(32));
        }
    }

    @Test
    public void bucketCountGrowsWithTypes() {
        AtomicLong clock = new AtomicLong(0);
        EventThrottle throttle = new EventThrottle(100, clock::get);
        throttle.allow(1);
        throttle.allow(2);
        assertEquals(2, throttle.bucketCount());
    }
}
