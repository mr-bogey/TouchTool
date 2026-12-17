package top.bogey.touch_tool.utils.selfcheck;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.service.display.FakeDisplayService;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck.Channel;

public class CompatibilityChannelTest {
    // 切回 Shizuku 后第一次取值时还未收到连接回调。
    @Test
    public void waitsForShizukuBinder() {
        Channel pending = new Channel("Shizuku", false, null);
        Channel ready = new Channel("Shizuku", true, new FakeDisplayService());
        AtomicInteger reads = new AtomicInteger();
        assertSame(ready, CompatibilityCheck.awaitChannel(
                () -> reads.getAndIncrement() == 0 ? pending : ready, () -> false, 1000));
        assertEquals(2, reads.get());
    }

    // Root 命令会话已可用时还要等显示助手，超时仍保留命令会话的真实状态。
    @Test
    public void waitsForRootDisplayAndKeepsPartialResultAtTimeout() {
        Channel shell = new Channel("Root", true, null);
        Channel ready = new Channel("Root", true, new FakeDisplayService());
        AtomicInteger reads = new AtomicInteger();
        assertSame(ready, CompatibilityCheck.awaitChannel(
                () -> reads.getAndIncrement() == 0 ? shell : ready, () -> false, 1000));
        assertSame(shell, CompatibilityCheck.awaitChannel(() -> shell, () -> false, 0));
    }

    // 关闭超级用户后直接返回，断连超过期限也不能计作通过。
    @Test
    public void disabledOrDisconnectedIsNotSuccess() {
        Channel disabled = new Channel(null, false, null);
        AtomicInteger reads = new AtomicInteger();
        assertSame(disabled, CompatibilityCheck.awaitChannel(() -> {
            reads.incrementAndGet();
            return disabled;
        }, () -> false, 1000));
        assertEquals(1, reads.get());
        Channel missing = new Channel("Shizuku", false, null);
        assertSame(missing, CompatibilityCheck.awaitChannel(() -> missing, () -> false, 0));
    }

    // 用户关闭等待中的报告后不再读取通道或继续检测。
    @Test
    public void dismissalStopsPendingCheck() {
        AtomicInteger reads = new AtomicInteger();
        assertNull(CompatibilityCheck.awaitChannel(() -> {
            reads.incrementAndGet();
            return new Channel("Root", false, null);
        }, () -> reads.get() > 0, 1000));
        assertEquals(1, reads.get());
    }
}
