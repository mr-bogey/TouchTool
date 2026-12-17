package top.bogey.touch_tool.vision;

import android.graphics.Bitmap;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;

import top.bogey.touch_tool.utils.MatchResult;

// 调用方在一次 search 返回前持有同一帧，不得原位修改来源、模板和参数。
public final class VisionBatch {
    private VisionBatch() {}

    public enum Policy { EACH, ANY, ALL, BEST }
    public record Item(Bitmap template, VisionEngine.Options options, int priority) {}
    public record Hit(int index, MatchResult match) {}
    public record Result(List<Hit> hits, boolean cancelled, long elapsedMs) {}

    private static native boolean begin(Bitmap source, int count);
    private static native void end();

    // 索引始终按输入列表从零计。优先级越高越先查，同级保持输入顺序。
    public static Result search(Bitmap source, List<Item> items, Policy policy, int limit, BooleanSupplier cancel) {
        long start = SystemClock.elapsedRealtime();
        if (source == null || source.isRecycled() || items.isEmpty() || limit < 1)
            return new Result(List.of(), false, 0);
        var order = new ArrayList<Integer>(items.size());
        for (int i = 0; i < items.size(); ++i) order.add(i);
        order.sort(Comparator.comparingInt((Integer i) -> items.get(i).priority()).reversed());
        var hits = new ArrayList<Hit>();
        // 同一模板和参数组合只计算一次，保留各自的原始索引。
        var computed = new java.util.HashMap<Item, List<MatchResult>>();
        boolean shared = begin(source, items.size());
        try {
            for (int index : order) {
                if (cancel != null && cancel.getAsBoolean()) return finish(List.of(), true, start);
                var item = items.get(index);
                var key = new Item(item.template(), item.options(), 0);
                List<MatchResult> matches = computed.get(key);
                if (matches == null) {
                    var request = new VisionEngine.Request(source, item.template(), item.options(), null, cancel);
                    matches = VisionEngine.search(request).hits();
                    if (cancel != null && cancel.getAsBoolean()) return finish(List.of(), true, start);
                    computed.put(key, matches);
                }
                if (matches.isEmpty() && policy == Policy.ALL) return finish(List.of(), false, start);
                for (var match : matches) {
                    var area = match.area;
                    var hit = new Hit(index, new MatchResult(match.value, area.left, area.top,
                            area.width(), area.height(), match.scale));
                    if (policy == Policy.ANY) return finish(List.of(hit), false, start);
                    if (policy == Policy.BEST) {
                        if (hits.isEmpty()) hits.add(hit);
                        else if (match.value > hits.get(0).match().value) hits.set(0, hit);
                    } else if (hits.size() < limit) hits.add(hit);
                }
                if (policy == Policy.EACH && hits.size() >= limit) break;
            }
            return finish(hits, false, start);
        } finally {
            if (shared) end();
        }
    }

    private static Result finish(List<Hit> hits, boolean cancelled, long start) {
        return new Result(hits, cancelled, SystemClock.elapsedRealtime()-start);
    }
}
