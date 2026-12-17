package top.bogey.touch_tool.runtime.engine;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class PlanCacheTest {
    private static final class MockPlan implements PlanCache.Plan {
        final AtomicInteger closed = new AtomicInteger();
        @Override public long retainedBytes() { return 9; }
        @Override public void close() { assertEquals(1, closed.incrementAndGet()); }
    }

    private static PlanCache<String, MockPlan> cache(long budget) {
        return new PlanCache<>(budget, new PlanCache.Versions<>() {
            @Override public boolean equivalent(String a, String b) { return a.equals(b); }
            @Override public long retainedBytes(String s) { return s.length(); }
        });
    }

    // 100 个实例重复使用同一版本，参数变动后新旧租约互不影响。
    @Test public void versionsAndEviction() {
        var cache = cache(20);
        MockPlan a = new MockPlan();
        var first = cache.acquire("task", "a", v -> a);
        for (int i = 0; i < 100; i++) {
            try (var hit = cache.acquire("task", "a", v -> { throw new AssertionError(); })) {
                assertSame(a, hit.plan());
                assertTrue(hit.reused());
            }
        }
        MockPlan b = new MockPlan();
        try (var second = cache.acquire("task", "b", v -> b)) {
            assertFalse(second.reused());
            assertSame(a, first.plan());
            assertEquals(0, a.closed.get());
            first.close();
            first.close();
            assertEquals(1, a.closed.get());
            assertThrows(IllegalStateException.class, first::plan);
            cache.invalidate("task");
            assertEquals(0, cache.cachedBytes());
            assertEquals(0, b.closed.get());
        }
        assertEquals(1, b.closed.get());
        cache.close();
        assertThrows(IllegalStateException.class, () -> cache.acquire("task", "a", v -> a));
    }

    // 迟到的编译结果不能穿过失效边界。
    @Test public void trimDuringCompile() throws Exception {
        var cache = cache(10);
        var worker = Executors.newSingleThreadExecutor();
        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        MockPlan a = new MockPlan();
        try {
            var pending = worker.submit(() -> cache.acquire("task", "a", v -> {
                started.countDown();
                try {
                    assertTrue(finish.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) { throw new AssertionError(e); }
                return a;
            }));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            cache.clear();
            finish.countDown();
            try (var old = pending.get(5, TimeUnit.SECONDS)) { assertSame(a, old.plan()); }
            assertEquals(1, a.closed.get());
            assertEquals(0, cache.cachedBytes());
        } finally {
            finish.countDown();
            worker.shutdownNow();
            cache.close();
        }
    }

    @Test public void budgetAndFailedCompile() {
        var cache = cache(10);
        MockPlan first = new MockPlan();
        cache.acquire("one", "a", v -> first).close();
        assertEquals(10, cache.cachedBytes());
        MockPlan second = new MockPlan();
        cache.acquire("two", "b", v -> second).close();
        assertEquals(1, first.closed.get());
        MockPlan huge = new MockPlan();
        cache.acquire("three", "cc", v -> huge).close();
        assertEquals(1, huge.closed.get());
        assertThrows(IllegalArgumentException.class, () -> cache.acquire("two", "z", v -> {
            throw new IllegalArgumentException();
        }));
        assertEquals(10, cache.cachedBytes());
        cache.close();
        assertEquals(1, second.closed.get());
    }
}
