package top.bogey.touch_tool.runtime.engine;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.runtime.adapter.AdapterRequest;

import static org.junit.Assert.*;

public class AdapterRequestTest {
    @Test public void rejectStaleAndDuplicateResults() {
        AtomicInteger freed = new AtomicInteger();
        try (var call = new AdapterRequest<Integer>("one", 7, ignored -> freed.incrementAndGet())) {
            assertFalse(call.complete("two", 7, 1));
            assertFalse(call.complete("one", 6, 2));
            assertTrue(call.complete("one", 7, 3));
            assertFalse(call.complete("one", 7, 4));
            assertEquals(Integer.valueOf(3), call.take());
            assertThrows(IllegalStateException.class, call::take);
            assertFalse(call.complete("one", 7, 5));
        }
        assertEquals(4, freed.get());
    }

    // 并发完成和取消最多只向调度方交接一次，未交接的结果全部释放。
    @Test public void cancellationRaces() throws Exception {
        for (int round = 0; round < 40; round++) {
            AtomicInteger freed = new AtomicInteger();
            var request = new AdapterRequest<Integer>("run", 1, ignored -> freed.incrementAndGet());
            CountDownLatch start = new CountDownLatch(1);
            Thread[] workers = new Thread[8];
            for (int i = 0; i < workers.length; i++) {
                workers[i] = new Thread(() -> {
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    request.complete("run", 1, 2);
                });
                workers[i].start();
            }
            start.countDown();
            request.close();
            for (Thread worker : workers) worker.join(2000);
            assertEquals(8, freed.get());
            assertThrows(IllegalStateException.class, request::take);
        }
    }
}
