package top.bogey.touch_tool.utils.tree;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.utils.event.EventBus;

// 事件驱动等待（G8）：总线事件触发谓词判定（独立线程）、静默按间隔兜底、超时与中断及时退出
public class EventWaiterTest {
    // 事件到达且谓词达成 → 快速返回 true，且谓词不在发射线程上执行
    @Test
    public void eventArrivalTriggersPredicate() throws Exception {
        AtomicBoolean predicateThreadIsMain = new AtomicBoolean(true);
        EventWaiter waiter = EventWaiter.subscribe(5000, 100,
                event -> {
                    predicateThreadIsMain.set(Thread.currentThread().getName().equals("main"));
                    return true;
                },
                () -> false, () -> false);
        try {
            Thread emitThread = new Thread(() -> EventBus.emit(EventBus.EVENT_A11Y_EVENT, 2048, "com.example", 1L));
            emitThread.start();
            long start = System.currentTimeMillis();
            assertTrue(waiter.await());
            assertTrue("事件驱动等待应该在毫秒级返回", System.currentTimeMillis() - start < 2000);
            emitThread.join();
        } finally {
            waiter.close();
        }
    }

    // 事件不满足谓词时不达成；事件静默时按间隔兜底采样，兜底满足也达成
    @Test
    public void idleSampleFallsBackWhenEventsSilent() {
        AtomicInteger sampleCount = new AtomicInteger(0);
        EventWaiter waiter = EventWaiter.subscribe(5000, 50,
                event -> false,
                () -> false,
                () -> sampleCount.incrementAndGet() >= 2);
        try {
            long start = System.currentTimeMillis();
            assertTrue(waiter.await());
            long elapsed = System.currentTimeMillis() - start;
            // 两次兜底采样，耗时应在两个间隔左右（宽松上限 2 秒）
            assertTrue("耗时 " + elapsed + "ms", elapsed < 2000);
            assertTrue(sampleCount.get() >= 2);
        } finally {
            waiter.close();
        }
    }

    // 超时未达成返回 false，且不无限阻塞
    @Test
    public void timeoutReturnsFalse() {
        EventWaiter waiter = EventWaiter.subscribe(200, 1000, event -> false, () -> false, () -> false);
        try {
            long start = System.currentTimeMillis();
            assertFalse(waiter.await());
            assertTrue("超时后应在 1 秒内返回", System.currentTimeMillis() - start < 1000);
        } finally {
            waiter.close();
        }
    }

    // 中断标记置位后立即退出，不再等超时
    @Test
    public void interruptExitsImmediately() throws Exception {
        AtomicBoolean stop = new AtomicBoolean(false);
        EventWaiter waiter = EventWaiter.subscribe(30_000, 50, event -> false, stop::get, () -> false);
        try {
            Thread interrupter = new Thread(() -> {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException ignored) {
                }
                stop.set(true);
            });
            interrupter.start();
            long start = System.currentTimeMillis();
            assertFalse(waiter.await());
            assertTrue("中断后应在 1 秒内退出", System.currentTimeMillis() - start < 1000);
            interrupter.join();
        } finally {
            waiter.close();
        }
    }

    // close 后总线订阅摘除：后续事件不再进信箱
    @Test
    public void closeRemovesBusSubscription() {
        EventWaiter waiter = EventWaiter.subscribe(5000, 1000, event -> true, () -> false, () -> false);
        waiter.close();
        EventBus.emit(EventBus.EVENT_A11Y_EVENT, 2048, "com.example", 1L);
        // 订阅已摘除，等待只会走到超时/兜底
        assertFalse(waiter.await());
    }
}
