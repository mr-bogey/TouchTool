package top.bogey.touch_tool.utils.tree;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

// 读屏质量阈值与 OCR 行合并
public class TreeQualityTest {
    @Test
    public void qualityThresholds() {
        assertEquals(TreeQuality.Quality.GOOD,
                TreeQuality.evaluateCounts(10, 6, 5, 0).quality);
        assertEquals(TreeQuality.Quality.PARTIAL,
                TreeQuality.evaluateCounts(4, 6, 2, 1).quality);
        assertEquals(TreeQuality.Quality.POOR,
                TreeQuality.evaluateCounts(1, 3, 1, 2).quality);
        TreeQuality.Metrics metrics = TreeQuality.evaluateCounts(4, 4, 1, 0);
        assertEquals(0.25f, metrics.namedClickableRatio(), 0.001f);
        assertTrue(metrics.shouldOcr());
    }

    @Test
    public void goodTreeIgnoresSmallOcrAdditions() {
        TreeQuality.MergeResult result = TreeQuality.mergeOcr("首页\n设置", Collections.singletonList("搜索"), true);
        assertEquals(0, result.addedLines);
        assertEquals("首页\n设置", result.text);
    }

    @Test
    public void poorTreeMergesFilteredOcrLines() {
        TreeQuality.MergeResult result = TreeQuality.mergeOcr("", Arrays.asList(
                "首页", "搜索", "!!!", "设置", "首页"), false);
        assertEquals(3, result.addedLines);
        assertTrue(result.text.contains("首页"));
        assertTrue(result.text.contains("设置"));
        assertFalse(result.text.contains("!!!"));
    }

    @Test
    public void chineseTreeFiltersShortAlnumNoise() {
        TreeQuality.MergeResult result = TreeQuality.mergeOcr("设置\n网络", Arrays.asList(
                "WLAN", "1234", "蓝牙"), false);
        // WLAN 是纯西文短串被滤掉；1234 也滤掉；只补“蓝牙”
        assertEquals(1, result.addedLines);
        assertTrue(result.text.contains("蓝牙"));
        assertFalse(result.text.contains("WLAN"));
    }
}
