package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.*;

import android.os.SystemClock;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.util.List;
import java.util.Random;

import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.bean.save.task.TaskSaver;

/** 同一真机交错测量顺序遍历与网格查询，不混入窗口加载和卡片构造。 */
public class SpatialBenchTest {
    private final boolean enabled = BlueprintSpatialIndex.SPATIAL_INDEX;
    private final boolean verify = BlueprintSpatialIndex.VERIFY_SPATIAL_INDEX;
    private static final int N = 10000, QUERIES = 128;
    private final Object[] values = new Object[N];
    private final float[] x = new float[QUERIES], y = new float[QUERIES];
    private BlueprintSpatialIndex<Object> cards, links;

    @After public void reset() {
        BlueprintSpatialIndex.SPATIAL_INDEX = enabled;
        BlueprintSpatialIndex.VERIFY_SPATIAL_INDEX = verify;
    }

    // 取回收后的已用堆，索引之外的对象已在基准点前生成。
    private long live() {
        Runtime runtime = Runtime.getRuntime();
        long count = Bench.art("gc-count");
        runtime.gc();
        SystemClock.sleep(180);
        assertTrue(Bench.art("gc-count") > count);
        return runtime.totalMemory() - runtime.freeMemory();
    }

    private void build(int cell, boolean dense) {
        cards = new BlueprintSpatialIndex<>(cell);
        links = new BlueprintSpatialIndex<>(cell);
        int dx = dense ? 3 : 70, dy = dense ? 7 : 50;
        for (int i = 0; i < N; i++) {
            float l = (i % 100 - 50) * dx, t = (i / 100 - 50) * dy;
            cards.put(values[i], l, t, l + 24, t + 12);
            // 横跨整行的线与普通邻接线都保留，共一万条。
            links.put(values[i], i % 100 == 99 ? -50 * dx : l, t - 1, l + dx, t + 4);
        }
        Random random = new Random(0x52330001L);
        for (int i = 0; i < QUERIES; i++) {
            x[i] = random.nextInt(96 * dx) - 48 * dx;
            y[i] = random.nextInt(96 * dy) - 48 * dy;
        }
    }

    // 坐标使用内容网格单位。稀疏视口 64×96，密集视口 160×220。
    private long batch(int mask, boolean dense, boolean full, int round) throws Exception {
        BlueprintSpatialIndex.SPATIAL_INDEX = mask == 1;
        int count = full ? 16 : QUERIES;
        long hits = 0, candidates = 0, scanned = 0;
        long bytes = Bench.art("bytes-allocated"), gc = Bench.art("gc-count");
        long start = System.nanoTime();
        for (int i = 0; i < count; i++) {
            float l = full ? -10000 : x[i], t = full ? -10000 : y[i];
            List<Object> result = cards.find(l, t, full ? 10000 : l + (dense ? 160 : 64),
                    full ? 10000 : t + (dense ? 220 : 96));
            hits += result.size();
            candidates += cards.stats().candidates;
            if (cards.stats().scanned) scanned++;
        }
        long ns = System.nanoTime() - start;
        long allocated = Bench.art("bytes-allocated") - bytes;
        long collections = Bench.art("gc-count") - gc;
        if (round >= 0) Bench.emit(new JSONObject().put("kind", "spatial").put("case", full ? "whole" : dense ? "dense" : "sparse")
                .put("round", round).put("index", mask == 1).put("queries", count).put("ns", ns)
                .put("hits", hits).put("candidates", candidates).put("scanned", scanned)
                .put("bytes", allocated).put("gc", collections));
        return hits;
    }

    @Test public void spatial() throws Exception {
        Bench.require("spatial");
        Bench.foreground(true);
        Bench.environment();
        int savedBefore = TaskSaver.getInstance().getTaskIds().size();
        for (int i = 0; i < N; i++) values[i] = new Object();
        // 首次创建窗口、类加载和异步初始化不应被算到第一个分块尺寸的常驻堆。
        build(32, false);
        SystemClock.sleep(3000);
        cards = links = null;
        live();
        for (boolean dense : new boolean[]{false, true}) {
            for (int cell : new int[]{32, 128, 64}) {
                cards = links = null;
                long before = live();
                long start = System.nanoTime();
                build(cell, dense);
                long buildNs = System.nanoTime() - start;
                BlueprintSpatialIndex.SPATIAL_INDEX = BlueprintSpatialIndex.VERIFY_SPATIAL_INDEX = true;
                long candidates = 0;
                for (int i = 0; i < QUERIES; i++) {
                    cards.find(x[i], y[i], x[i] + (dense ? 160 : 64), y[i] + (dense ? 220 : 96));
                    candidates += cards.stats().candidates;
                    links.find(x[i], y[i], x[i] + 64, y[i] + 96);
                }
                BlueprintSpatialIndex.VERIFY_SPATIAL_INDEX = false;
                long retained = live() - before;
                Bench.emit(Bench.resources().put("kind", "spatial").put("case", "memory")
                        .put("savedTaskCount", savedBefore)
                        .put("dense", dense).put("cell", cell).put("retained", retained)
                        .put("buildNs", buildNs).put("candidates", candidates).put("queries", QUERIES)
                        .put("cells", cards.cellCount() + links.cellCount())
                        .put("refs", cards.memberships() + links.memberships()).put("wide", links.wideCount()));
                if (cell != BlueprintSpatialIndex.CELL_GRIDS) continue;
                for (boolean full : dense ? new boolean[]{false} : new boolean[]{false, true}) {
                    for (int round = -4; round < 30; round++) {
                        int first = round & 1;
                        assertEquals(batch(first, dense, full, round), batch(1-first, dense, full, round));
                    }
                }
            }
        }
    }
}
