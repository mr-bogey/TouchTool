package top.bogey.touch_tool.bean.save.log;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** 不依赖 Android 的有序写入、清空和错误恢复契约。 */
public class DetailWritesTest {
    @Test public void updateRetainsRootPositionAndIdentity() {
        List<String> rows = new ArrayList<>();
        var q = new DetailWrites((key, json, count) -> rows.add(key + json + count));
        Object owner = new Object();
        q.offer("1", owner, "start", 1);
        q.offer("child", new Object(), "body", 0);
        assertEquals(1, q.count());
        assertEquals("start", q.get("1"));
        assertThrows(IllegalStateException.class, () -> q.offer("1", new Object(), "stale", 0));
        q.offer("1", owner, "end", 0);
        assertEquals("end", q.get("1"));
        q.drain();
        assertEquals(List.of("1end1", "childbody0"), rows);
        assertEquals(0, q.count());
        assertNull(q.get("1"));
    }

    @Test public void pendingClearDropsOldGeneration() {
        List<String> rows = new ArrayList<>();
        var q = new DetailWrites((key, json, count) -> rows.add(json));
        q.offer("1", new Object(), "original", 1);
        q.clear();
        q.offer("1", new Object(), "replacement", 1);
        q.drain();
        q.drain();
        assertEquals(List.of("replacement"), rows);
    }

    @Test public void capacityAndOversizeAreLossless() {
        List<Integer> rows = new ArrayList<>();
        var q = new DetailWrites((key, json, count) -> rows.add(count));
        for (int n = 1; n <= 1024; n++) {
            q.offer(String.valueOf(n), new Object(), "x", n);
        }
        q.offer("1025", new Object(), "x".repeat(DetailWrites.MAX_BYTES / 2), 1025);
        q.offer("1026", new Object(), "x".repeat(DetailWrites.MAX_BYTES), 1026);
        q.drain();
        for (int i = 0; i < 1026; i++) assertEquals(i + 1, rows.get(i).intValue());
        assertEquals(DetailWrites.MAX_RECORDS, q.stats()[2]);
        assertEquals(DetailWrites.MAX_BYTES, q.stats()[3]);
        assertEquals(0, q.stats()[0]);
        assertEquals(0, q.stats()[1]);
    }

    @Test public void failedPayloadDoesNotBlockLaterRows() {
        AtomicInteger calls = new AtomicInteger();
        List<String> saved = new ArrayList<>();
        var q = new DetailWrites((key, json, index) -> {
            if (calls.incrementAndGet() == 1) throw new IllegalStateException();
            return !key.equals("2") && saved.add(json);
        });
        q.offer("1", new Object(), "first", 1);
        q.offer("2", new Object(), "bad", 2);
        q.offer("3", new Object(), "last", 3);
        q.drain();
        assertEquals(List.of("first", "last"), saved);
        assertEquals(5, calls.get());
        assertEquals(3, q.stats()[6]);
        assertEquals(1, q.stats()[7]);
    }
}
