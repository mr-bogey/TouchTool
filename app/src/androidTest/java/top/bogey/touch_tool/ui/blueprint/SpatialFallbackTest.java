package top.bogey.touch_tool.ui.blueprint;

import org.junit.Test;

import top.bogey.touch_tool.perf.Bench;

/** 同一 APK、同一蓝图夹具对照，使用全量候选收集。 */
public class SpatialFallbackTest {
    @Test public void scan() throws Exception {
        Bench.require("blueprint");
        boolean old = BlueprintSpatialIndex.SPATIAL_INDEX;
        try {
            BlueprintSpatialIndex.SPATIAL_INDEX = false;
            new BlueprintBenchTest().blueprint();
        } finally {
            BlueprintSpatialIndex.SPATIAL_INDEX = old;
        }
    }
}
