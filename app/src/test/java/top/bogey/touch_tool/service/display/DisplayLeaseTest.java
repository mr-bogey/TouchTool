package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

// 屏租借（G1）：申请/复用/上限/归还策略/超时回收，注入假时钟不依赖真实时间
public class DisplayLeaseTest {
    @Test
    public void namedScreenIsNeverTakenByAutomaticOrEvicted() {
        var pool = lease(1);
        String id = DisplayLease.NAMED + "fixed";
        var fixed = pool.acquire(id, null);
        pool.retain(id, 0);
        assertFalse(pool.release(fixed, DisplayLease.POLICY_DESTROY, 0));
        assertNull(pool.acquireExclusive("sameProfile", value -> true));
        assertFalse(pool.evictIdle());
        now.addAndGet(86400000);
        assertTrue(pool.sweep().isEmpty());
        assertEquals(fixed.value, pool.peek(id));
        pool.retain(id, 2);
        assertEquals(120000, pool.remaining(id));
        now.addAndGet(120001);
        assertEquals(1, pool.sweep().size());
    }

    @Test
    public void controllerTimerSurvivesReadOnlyMirror() {
        var pool = lease(2);
        String id = DisplayLease.NAMED + "fixed";
        var fixed = pool.acquire(id, null);
        var mirror = pool.acquireAny(value -> true);
        pool.retain(id, 1);
        pool.release(fixed, DisplayLease.POLICY_DESTROY, 0);
        now.addAndGet(30000);
        pool.release(mirror, DisplayLease.POLICY_DESTROY, 0);
        assertEquals(30000, pool.remaining(id));
        pool.retain(id, 0);
        now.addAndGet(60000);
        assertTrue(pool.sweep().isEmpty());
    }

    private final AtomicInteger created = new AtomicInteger();
    private final AtomicInteger destroyed = new AtomicInteger();
    private final List<String> destroyedKeys = new ArrayList<>();
    private final AtomicLong now = new AtomicLong(1_000_000L);

    private DisplayLease<String> lease(int max) {
        return new DisplayLease<>(max, new DisplayLease.Factory<>() {
            @Override
            public String create(String key) {
                created.incrementAndGet();
                return "screen-" + key;
            }

            @Override
            public void destroy(String key, String value) {
                destroyed.incrementAndGet();
                destroyedKeys.add(key);
            }
        }, now::get);
    }

    @Test
    public void concurrentIdenticalRequestsUseDifferentScreens() throws Exception {
        DisplayLease<String> lease = lease(3);
        var threads = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            var first = threads.submit(() -> {
                start.await();
                return lease.acquireExclusive("720p", null);
            });
            var second = threads.submit(() -> {
                start.await();
                return lease.acquireExclusive("720p", null);
            });
            start.countDown();
            var a = first.get(3, TimeUnit.SECONDS);
            var b = second.get(3, TimeUnit.SECONDS);
            assertFalse(a.value.equals(b.value));
            assertEquals(2, created.get());
            assertEquals(2, lease.size());
            var c = lease.acquireExclusive("1080p", null);
            assertNotNull(c);
            assertNull(lease.acquireExclusive("720p", null));
            lease.release(c, DisplayLease.POLICY_KEEP_UNTIL_IDLE, 0);
            lease.release(a, DisplayLease.POLICY_KEEP_UNTIL_IDLE, 0);
            assertEquals(c.value, lease.acquireExclusive("1080p", null).value);
            assertEquals(a.value, lease.acquireExclusive("720p", null).value);
            assertTrue(lease.isLeased(b.key));
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    public void staleScreenIsReplacedWithoutDisturbingOtherOwners() {
        var lease = lease(2);
        var old = lease.acquireExclusive("same", null);
        var live = lease.acquireExclusive("same", null);
        var replacement = lease.acquireExclusive("same", value -> value != old.value);
        assertNotNull(replacement);
        assertFalse(replacement.reused);
        assertFalse(lease.release(old, DisplayLease.POLICY_DESTROY, 0));
        assertTrue(lease.isLeased(replacement.key));
        assertTrue(lease.isLeased(live.key));
        assertEquals(1, destroyed.get());
    }

    @Test
    public void earlyRetentionSurvivesLaterDestroyAndDuplicateReturn() {
        DisplayLease<String> lease = lease(1);
        var keeping = lease.acquireExclusive("screen", null);
        var closing = lease.acquireAny(null);
        assertFalse(lease.release(keeping, DisplayLease.POLICY_KEEP_MINUTES, 30));
        assertFalse(lease.release(keeping, DisplayLease.POLICY_DESTROY, 0));
        assertTrue(lease.isLeased(keeping.key));
        assertFalse(lease.release(closing, DisplayLease.POLICY_DESTROY, 0));
        now.addAndGet(29 * 60_000);
        assertTrue(lease.sweep().isEmpty());
        now.addAndGet(60_000);
        assertEquals(1, lease.sweep().size());
    }

    @Test
    public void acquireCreatesThenReusesAndCountsRefs() {
        DisplayLease<String> lease = lease(3);
        DisplayLease.Lease<String> first = lease.acquire("a", null);
        assertNotNull(first);
        assertFalse(first.reused);
        assertEquals(1, created.get());

        DisplayLease.Lease<String> second = lease.acquire("a", null);
        assertNotNull(second);
        assertTrue(second.reused);
        assertEquals(1, created.get());
        assertTrue(lease.isLeased("a"));

        assertEquals(1, lease.size());
        assertFalse(lease.release(first, DisplayLease.POLICY_DESTROY, 0));
        assertEquals(0, destroyed.get());
        assertTrue(lease.release(second, DisplayLease.POLICY_DESTROY, 0));
        assertEquals(1, destroyed.get());
        assertEquals(0, lease.size());
    }

    @Test
    public void limitReturnsNullForNewKeyButReusesExisting() {
        DisplayLease<String> lease = lease(1);
        assertNotNull(lease.acquire("a", null));
        assertNotNull(lease.acquire("a", null));
        assertNull(lease.acquire("b", null));
        assertEquals(1, lease.size());
    }

    @Test
    public void keepUntilIdleSweepsAfterTimeout() {
        DisplayLease<String> lease = lease(2);
        DisplayLease.Lease<String> item = lease.acquire("a", null);
        lease.release(item, DisplayLease.POLICY_KEEP_UNTIL_IDLE, 0);
        assertEquals(1, lease.size());
        assertTrue(lease.sweep().isEmpty());
        now.addAndGet(DisplayLease.IDLE_TIMEOUT_MS + 1);
        assertEquals(1, lease.sweep().size());
        assertEquals(0, lease.size());
        assertEquals(1, destroyed.get());
    }

    @Test
    public void keepMinutesHonoursConfiguredMinutes() {
        DisplayLease<String> lease = lease(2);
        DisplayLease.Lease<String> item = lease.acquire("a", null);
        lease.release(item, DisplayLease.POLICY_KEEP_MINUTES, 2);
        now.addAndGet(2 * 60_000L - 1);
        assertTrue(lease.sweep().isEmpty());
        now.addAndGet(2);
        assertEquals(1, lease.sweep().size());
    }

    @Test
    public void deadSessionIsEvictedAndRecreated() {
        DisplayLease<String> lease = lease(2);
        assertNotNull(lease.acquire("a", null));
        assertEquals(1, created.get());
        // 会话失效：下一次申请先销毁旧屏再新建
        DisplayLease.Lease<String> recreated = lease.acquire("a", value -> false);
        assertNotNull(recreated);
        assertFalse(recreated.reused);
        assertEquals(2, created.get());
        assertEquals(1, destroyed.get());
    }

    @Test
    public void releaseUnknownLeaseAndDestroyAll() {
        DisplayLease<String> lease = lease(3);
        DisplayLease.Lease<String> item = lease.acquire("a", null);
        DisplayLease.Lease<String> fake = new DisplayLease.Lease<>("b", "x", false);
        assertFalse(lease.release(fake, DisplayLease.POLICY_DESTROY, 0));
        assertTrue(lease.destroy("a"));
        assertFalse(lease.destroy("a"));
        assertEquals(1, destroyed.get());
        assertNotNull(item);

        lease.acquire("c", null);
        lease.acquire("d", null);
        lease.destroyAll();
        assertEquals(0, lease.size());
        assertEquals(3, destroyed.get());
    }

    @Test
    public void setMaxOnlyRestrictsNewScreens() {
        DisplayLease<String> lease = lease(3);
        lease.acquire("a", null);
        lease.acquire("b", null);
        lease.setMax(1);
        assertNull(lease.acquire("c", null));
        assertEquals(2, lease.size());
        assertEquals(2, lease.leasedCount());
        assertEquals(1, lease.max());
    }

    // 变更回调：申请/复用/归还销毁/强制销毁各通知一次，注销后不再通知
    @Test
    public void changeListenerFiresOnMutationsAndStopsAfterRemoval() {
        DisplayLease<String> lease = lease(2);
        AtomicInteger events = new AtomicInteger();
        Runnable listener = events::incrementAndGet;
        lease.addChangeListener(listener);

        DisplayLease.Lease<String> first = lease.acquire("a", null);
        assertNotNull(first);
        assertEquals(1, events.get());

        DisplayLease.Lease<String> second = lease.acquire("a", null);
        assertNotNull(second);
        assertEquals(2, events.get());

        // 归还一个租约还没销毁（refs 仍 > 0），不通知；最后一个归还销毁时才通知
        assertFalse(lease.release(second, DisplayLease.POLICY_DESTROY, 0));
        assertEquals(2, events.get());
        assertTrue(lease.release(first, DisplayLease.POLICY_DESTROY, 0));
        assertEquals(3, events.get());

        assertNotNull(lease.acquire("b", null));
        assertEquals(4, events.get());
        assertTrue(lease.destroy("b"));
        assertEquals(5, events.get());

        lease.removeChangeListener(listener);
        assertNotNull(lease.acquire("c", null));
        assertEquals(5, events.get());
    }
}
