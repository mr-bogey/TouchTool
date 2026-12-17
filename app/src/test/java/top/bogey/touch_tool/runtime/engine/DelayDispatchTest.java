package top.bogey.touch_tool.runtime.engine;

import org.junit.Test;

import static org.junit.Assert.*;

public class DelayDispatchTest {
    private static class Probe implements DelayDispatch.Host {
        int calls;
        int stopAfter = Integer.MAX_VALUE;
        int depth;
        int last;
        long total;
        @Override public boolean interrupted() { return calls >= stopAfter; }
        @Override public void execute(int action, int ms) {
            calls++;
            last = action;
            total += ms;
            if (calls == 1 || calls == 50000) {
                int current = Thread.currentThread().getStackTrace().length;
                if (depth != 0) assertEquals(depth, current);
                depth = current;
            }
        }
    }

    // 包含无动作、整批结束、尾批和深链，确认每步只交付一次，调用深度恒定。
    @Test public void completeTailAndLongChain() {
        for (int n : new int[]{0, 1, 256, 1000, 3000, 10000, 50000}) {
            int[] next = new int[n + 1];
            for (int i = 0; i < n; i++) next[i] = i + 1;
            next[n] = -1;
            Probe probe = new Probe();
            DelayDispatch run = new DelayDispatch(next, new int[n + 1], 0, probe);
            for (int end = 256; end <= n; end += 256)
                run.accept(DelayDispatch.Kind.YIELD, -1, 0, end, end + 1, 256);
            run.accept(DelayDispatch.Kind.END, -1, 0, n, n + 2, 256);
            assertTrue(run.closed());
            assertEquals(n, probe.calls);
            assertEquals(n, probe.last);
            assertEquals(n + 2, run.ops());
        }
    }

    // 动作数组与连线顺序不同，等待恢复按出口走，重入同一计划的两个游标互不污染。
    @Test public void waitAndIsolation() {
        int[] next = {3, 2, -1, 1};
        int[] delay = {0, 15, 0, -2};
        Probe a = new Probe(), b = new Probe();
        DelayDispatch first = new DelayDispatch(next, delay, 0, a);
        DelayDispatch second = new DelayDispatch(next, delay, 0, b);
        first.accept(DelayDispatch.Kind.WAIT, 1, 15, 2, 5, 16);
        assertEquals(2, first.next());
        assertEquals(3, second.next());
        second.accept(DelayDispatch.Kind.YIELD, -1, 0, 1, 2, 1);
        first.accept(DelayDispatch.Kind.END, -1, 0, 3, 6, 16);
        assertEquals(13, a.total);
        assertEquals(-2, b.total);
        assertEquals(1, second.steps());
    }

    // 步数上限保留旧路径「进度超限，进入末个动作」语义。
    @Test public void stepLimit() {
        Probe host = new Probe();
        DelayDispatch run = new DelayDispatch(new int[]{1, 1}, new int[2], 0, host);
        for (int i = 1; i <= 199999; ) {
            int count = Math.min(512, 200000 - i);
            i += count;
            run.accept(DelayDispatch.Kind.YIELD, 1, 0, i - 1, i, 512);
        }
        assertEquals(199999, host.calls);
        run.accept(DelayDispatch.Kind.YIELD, 1, 0, 200000, 200001, 1);
        assertFalse(run.closed());
        run.accept(DelayDispatch.Kind.LIMIT, 1, 0, 200001, 200002, 1);
        assertEquals(200001, host.calls);
        assertTrue(run.closed());
    }

    @Test public void discardOnStop() {
        Probe host = new Probe();
        host.stopAfter = 17;
        DelayDispatch run = new DelayDispatch(new int[]{1, 1}, new int[2], 0, host);
        run.accept(DelayDispatch.Kind.YIELD, 1, 0, 256, 260, 256);
        assertEquals(17, run.steps());
        assertEquals(17, host.calls);
        assertTrue(run.closed());
    }

    // 事件含错误的等待位置、值、出口或累计步数时，不执行前面看似正确的动作。
    @Test public void rejectMalformedBatchBeforeAnyEffects() {
        Probe host = new Probe();
        for (DelayDispatch.Kind kind : DelayDispatch.Kind.values()) {
            DelayDispatch run = new DelayDispatch(new int[]{1, 2, -1}, new int[]{0, 0, 9}, 0, host);
            assertThrows(IllegalStateException.class, () -> run.accept(kind, 2, 8, 2, 3, 8));
            assertTrue(run.closed());
        }
        DelayDispatch run = new DelayDispatch(new int[]{1, 2, -1}, new int[3], 0, host);
        assertThrows(IllegalStateException.class, () -> run.accept(DelayDispatch.Kind.END, 1, 0, 1, 2, 8));
        assertEquals(0, host.calls);
    }

    @Test public void neverRetryAfterHostFailure() {
        Probe host = new Probe() {
            @Override public void execute(int action, int ms) {
                super.execute(action, ms);
                throw new IllegalArgumentException("业务失败");
            }
        };
        DelayDispatch run = new DelayDispatch(new int[]{1, -1}, new int[2], 0, host);
        Runnable batch = () -> run.accept(DelayDispatch.Kind.END, 1, 0, 1, 2, 8);
        assertThrows(IllegalArgumentException.class, batch::run);
        assertThrows(IllegalStateException.class, batch::run);
        assertEquals(1, host.calls);
    }
}
