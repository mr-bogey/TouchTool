package top.bogey.touch_tool.ui.blueprint.card;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.After;
import org.junit.Test;

// 卡片尺寸缓存：打包/解包、空值处理、容量上限
public class CardMeasureCacheTest {

    @After
    public void tearDown() {
        CardMeasureCache.clear();
    }

    @Test
    public void putAndGetRoundTripsBothDimensions() {
        CardMeasureCache.put("key-1", 320, 180);
        Long packed = CardMeasureCache.get("key-1");
        assertNotNull(packed);
        assertEquals(320, CardMeasureCache.getWidth(packed));
        assertEquals(180, CardMeasureCache.getHeight(packed));
    }

    @Test
    public void missingOrInvalidEntriesAreIgnored() {
        assertNull(CardMeasureCache.get(null));
        assertNull(CardMeasureCache.get("missing"));
        CardMeasureCache.put(null, 100, 100);
        CardMeasureCache.put("zero", 0, 100);
        CardMeasureCache.put("negative", -5, 10);
        assertNull(CardMeasureCache.get("zero"));
        assertNull(CardMeasureCache.get("negative"));
    }

    @Test
    public void cacheKeepsAtMostLimitEntries() {
        for (int i = 0; i < 600; i++) {
            CardMeasureCache.put("k" + i, 100 + i, 50);
        }
        // 超上限后最早的条目被淘汰，最新的仍在
        assertNull(CardMeasureCache.get("k0"));
        assertNotNull(CardMeasureCache.get("k599"));
    }

    @Test
    public void overwriteReplacesSize() {
        CardMeasureCache.put("k", 100, 60);
        CardMeasureCache.put("k", 200, 90);
        Long packed = CardMeasureCache.get("k");
        assertNotNull(packed);
        assertEquals(200, CardMeasureCache.getWidth(packed));
        assertEquals(90, CardMeasureCache.getHeight(packed));
    }
}
