package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.*;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class BlueprintSpatialIndexTest {
    private final boolean old = BlueprintSpatialIndex.SPATIAL_INDEX;

    @After public void reset() {
        BlueprintSpatialIndex.SPATIAL_INDEX = old;
    }

    // 外部顺序表独立生成参考答案，同时检查同值不同实例、跨格重复与空位压缩。
    private record Box(float l, float t, float r, float b) {}

    @Test public void compareTwelveThousandQueriesAndEdits() {
        Random rng = new Random(0x52330001L);
        BlueprintSpatialIndex<Box> index = new BlueprintSpatialIndex<>(64);
        List<Box> boxes = new ArrayList<>();
        List<Box> expected = new ArrayList<>();
        for (int i = 0; i < 1200; i++) {
            float x = rng.nextInt(8000) - 4000, y = rng.nextInt(8000) - 4000;
            Box box = new Box(x, y, x + (i % 100 == 0 ? 6000 : 140), y + 48);
            boxes.add(box);
            index.put(box, box.l, box.t, box.r, box.b);
        }
        for (int i = 0; i < 12000; i++) {
            if (i % 13 == 0) {
                Box removed = boxes.remove(rng.nextInt(boxes.size()));
                assertTrue(index.remove(removed));
                Box twin = new Box(0, 0, 64, 64);
                boxes.add(twin);
                index.put(twin, 0, 0, 64, 64);
            }
            float l = rng.nextInt(8000) - 4000, t = rng.nextInt(8000) - 4000;
            float r = l + rng.nextInt(500) + 1, b = t + rng.nextInt(500) + 1;
            expected.clear();
            for (Box box : boxes)
                if (box.l < r && box.r > l && box.t < b && box.b > t) expected.add(box);
            List<Box> actual = index.find(l, t, r, b);
            assertEquals(expected.size(), actual.size());
            for (int j = 0; j < expected.size(); j++) assertSame(expected.get(j), actual.get(j));
        }
        assertEquals(boxes, index.find(-Float.MAX_VALUE, -Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE));
        assertTrue(index.stats().scanned);
    }

    @Test public void moveResizeDeleteAndLongCrossings() {
        BlueprintSpatialIndex<Object> index = new BlueprintSpatialIndex<>(32);
        for (int i = 0; i < 80; i++) index.put(new Object(), i*80, 700, i*80+4, 704);
        Object first = new Object(), second = new Object(), line = new Object(), huge = new Object();
        index.put(first, -64, -64, -32, -32);
        index.put(second, -64, -64, -32, -32);
        index.put(line, -1e20f, -1, 1e20f, 1);
        index.put(huge, 1e17f, 1e17f, 1e18f, 1e18f);
        assertEquals(1, index.wideCount());
        assertEquals(List.of(huge), index.find(1e17f, 1e17f, 3e17f, 3e17f));
        assertEquals(List.of(line), index.find(-20, -20, 20, 20));
        assertEquals(List.of(first, second), index.find(-64, -64, -32, -32));
        assertTrue(index.find(-32, -64, 0, -32).isEmpty());
        index.put(first, 12, 12, 32, 32);
        assertEquals(List.of(second), index.find(-64, -64, -32, -32));
        index.put(first, 12, 12, 230, 230);
        assertEquals(List.of(first), index.find(200, 200, 231, 231));
        index.put(first, 12, 12, 14, 14);
        assertTrue(index.find(200, 200, 231, 231).isEmpty());
        assertFalse(index.put(first, 12, 12, 14, 14));
        index.remove(line);
        index.remove(first);
        assertTrue(index.find(-20, -20, 20, 20).isEmpty());
        assertEquals(0, index.wideCount());
        BlueprintSpatialIndex.SPATIAL_INDEX = false;
        assertEquals(List.of(second), index.find(-64, -64, -32, -32));
        assertTrue(index.stats().scanned);
    }
}
