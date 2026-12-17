package top.bogey.touch_tool.ui.blueprint;

import org.json.JSONObject;

import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutEngine;

/** 只由 R15 隔离包设置。每个对照组运行在独立 instrumentation 进程中。 */
public final class ReleaseComparison {
    private static String group;

    public static void configure() {
        group = Bench.args.getString("group", "");
        if (group.isEmpty()) return;
        if (!group.equals("C") && !group.equals("D") && !group.equals("E")) {
            throw new AssertionError("原始基线必须使用对应 APK");
        }
        boolean editor = !group.equals("D");
        boolean rust = !group.equals("C");
        BlueprintRenderer.CANVAS_RENDERER = editor;
        BlueprintSpatialIndex.SPATIAL_INDEX = editor;
        CardLayoutEngine.GEOMETRY_ENGINE = editor;
        EngineOptions.configure(rust);
        RustCore.DIAGNOSTICS = rust;
        if (rust && !RustCore.isAvailable()) throw new AssertionError("Rust 库不可用");
    }

    // 在正式计时外记录运行路径，区分 Java 直接调用、回退和实际进入 Rust 的执行。
    public record Sample(EngineDiagnostics.Snapshot state, long jni, long bytes, long nanos, long handles,
                         RustCore.Allocations memory) {
        public void finish(JSONObject row) throws Exception {
            var end = begin();
            var after = end.state;
            long java = after.javaRuns() - state.javaRuns();
            long rust = after.nativeRuns() - state.nativeRuns();
            if (memory != null) {
                row.put("rustLiveBytes", end.memory.liveBytes()).put("rustPeakBytes", end.memory.peakBytes())
                        .put("rustAllocBytes", end.memory.allocatedBytes() - memory.allocatedBytes())
                        .put("rustFreeBytes", end.memory.freedBytes() - memory.freedBytes())
                        .put("rustAllocations", end.memory.allocs() - memory.allocs());
            }
            row.put("engine", rust > 0 ? (java > 0 ? "mixed" : "rust") : java > 0 ? "java" : "java-direct")
                    .put("javaRuns", java).put("nativeRuns", rust)
                    .put("fallbacks", after.fallbacks() - state.fallbacks())
                    .put("active", after.activeRuns()).put("cachedBytes", after.cachedBytes())
                    .put("hits", after.planHits() - state.planHits()).put("compiles", after.compiles() - state.compiles())
                    .put("planNs", after.compileNanos() - state.compileNanos())
                    .put("prepareTotalNs", after.prepareNanos() - state.prepareNanos())
                    .put("jniCalls", end.jni - jni).put("jniNs", end.nanos - nanos)
                    .put("jniBytes", end.bytes - bytes).put("handleStart", handles).put("handleEnd", end.handles)
                    .put("nativeErrors", after.errors() - state.errors());
        }
    }

    public static Sample begin() {
        if (group == null || group.isEmpty()) return null;
        long handles = EngineOptions.enabled() ? RustCore.activeHandles() : -1;
        return new Sample(EngineDiagnostics.snapshot(), RustCore.jniCalls(), RustCore.transferBytes(),
                RustCore.jniNanos(), handles, EngineOptions.enabled() ? RustCore.allocations() : null);
    }

    public static void label(JSONObject row) throws Exception {
        if (group == null || group.isEmpty()) return;
        row.put("group", group).put("canvas", BlueprintRenderer.CANVAS_RENDERER)
                .put("rustEnabled", EngineOptions.enabled());
    }
}
