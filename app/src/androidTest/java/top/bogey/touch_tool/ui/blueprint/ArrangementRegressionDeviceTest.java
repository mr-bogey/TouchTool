package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.*;
import static top.bogey.touch_tool.ui.blueprint.CanvasDeviceTest.*;

import android.graphics.Point;
import android.util.Size;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.ui.blueprint.CardLayoutHelper.ArrangeCard;
import top.bogey.touch_tool.ui.blueprint.CardLayoutHelper.ArrangeLink;
import top.bogey.touch_tool.ui.blueprint.CardLayoutHelper.Arrangement;

/** 长链、共享参数、分支、环、锁定及断开的动作。 */
public class ArrangementRegressionDeviceTest {
    // 基准取自原递归实现的完整有序坐标序列，含多根、重复边、环和失效目标。
    @Test public void reproducesFiveThousandOriginalArrangements() throws Exception {
        Random random = new Random(0x71ae339L);
        var digest = MessageDigest.getInstance("SHA-256");
        for (int sample = 0; sample < 5000; sample++) {
            var map = new LinkedHashMap<String, ArrangeCard>();
            int count = 1 + random.nextInt(100);
            var roots = new ArrayList<String>();
            for (int i = 0; i < count; i++) {
                String id = String.valueOf(i);
                if (i == 0 || random.nextInt(10) == 0) roots.add(id);
                var links = new ArrayList<ArrangeLink>();
                int n = random.nextInt(6);
                for (int k = 0; k < n; k++) {
                    links.add(new ArrangeLink(String.valueOf(random.nextInt(count + 1)), random.nextBoolean()));
                }
                map.put(id, new ArrangeCard(id, random.nextInt(10) == 0,
                        new Size(random.nextInt(1000), random.nextInt(1000)), links));
            }
            float grid = 2 + random.nextFloat() * 80;
            var positions = new Arrangement(map, roots, grid, random.nextInt(20)).calculate();
            StringBuilder canonical = new StringBuilder("{");
            for (Map.Entry<String, Point> entry : positions.entrySet()) {
                if (canonical.length() > 1) canonical.append(", ");
                canonical.append(entry.getKey()).append('=').append(entry.getValue().x).append(',').append(entry.getValue().y);
            }
            digest.update(canonical.append('}').toString().getBytes(StandardCharsets.UTF_8));
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", b));
        assertEquals("f39b4da0fa6a0ed534ab47f26d985e08a495409964e2f7a4f3643be1dccb888f", hex.toString());
    }

    // 真实任务从开始动作出发贯通一万张，快照不得将可见自绘卡提升为编辑器。
    @Test public void denseChainUsesMountedSizesWithoutEditors() throws Exception {
        var task = Bench.chain(10_000, true);
        var view = mount(task);
        var first = task.getActions().get(1);
        try {
            await(() -> find(view, first) instanceof BlueprintRenderer.Layer layer && layer.painted);
            var snapshot = ui(() -> {
                var current = find(view, first);
                int editors = view.temporaryEditors();
                int count = view.getChildCount();
                var graph = CardLayoutHelper.captureArrangement(view, task, List.of(task.getActions().get(0)));
                assertSame(current, find(view, first));
                assertEquals(editors, view.temporaryEditors());
                assertEquals(count, view.getChildCount());
                assertEquals(new Size(current.getMeasuredWidth(), current.getMeasuredHeight()),
                        graph.cards().get(first.getId()).size());
                return graph;
            });
            var positions = snapshot.calculate();
            assertEquals(10_001, positions.size());
            int previous = Integer.MIN_VALUE;
            for (var action : task.getActions()) {
                Point next = positions.get(action.getId());
                assertNotNull(next);
                assertTrue(next.y > previous);
                previous = next.y;
            }
        } finally {
            unmount(view);
        }
    }
}
