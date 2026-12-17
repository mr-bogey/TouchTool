package top.bogey.touch_tool.runtime.engine;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;

/** R15 长测共用累计计数与时点资源，进程原生堆已包含 Rust，不重复相加。 */
public final class SoakSample {
    private SoakSample() { }

    private static int frequency() {
        File[] cpus = new File("/sys/devices/system/cpu/cpufreq").listFiles();
        int max = -1;
        if (cpus != null) for (File cpu : cpus) {
            try (BufferedReader input = new BufferedReader(new FileReader(new File(cpu, "scaling_cur_freq")))) {
                String value = input.readLine();
                if (value != null) max = Math.max(max, Integer.parseInt(value.trim()));
            } catch (Exception ignored) {
                // ROM 拒绝访问时保留缺测值。
            }
        }
        return max;
    }

    public static JSONObject capture() throws Exception {
        var engine = EngineDiagnostics.snapshot();
        var rust = RustCore.allocations();
        return Bench.resources().put("frequencyKHz", frequency())
                .put("rustLive", rust.liveBytes()).put("rustPeak", rust.peakBytes())
                .put("rustAllocated", rust.allocatedBytes()).put("rustFreed", rust.freedBytes())
                .put("rustAllocs", rust.allocs()).put("handles", RustCore.activeHandles())
                .put("jniCalls", RustCore.jniCalls()).put("jniBytes", RustCore.transferBytes())
                .put("jniNs", RustCore.jniNanos()).put("activeRuns", engine.activeRuns())
                .put("nativeRuns", engine.nativeRuns()).put("javaRuns", engine.javaRuns())
                .put("errors", engine.errors()).put("cacheBytes", engine.cachedBytes())
                .put("planHits", engine.planHits()).put("compiles", engine.compiles())
                .put("fallbacks", engine.fallbacks()).put("steps", engine.steps()).put("ops", engine.ops());
    }

    // 首行 work=0。以后按周期记录工作量，其余计数由汇总脚本按实际经过时间差分。
    public static JSONObject row(String phase, int targetSec, long elapsedMs, long work) throws Exception {
        return new JSONObject().put("kind", "soak").put("phase", phase).put("targetSec", targetSec)
                .put("elapsedMs", elapsedMs).put("work", work).put("resources", capture());
    }

    public static JSONObject finish(String phase) throws Exception {
        return new JSONObject().put("kind", "finish").put("phase", phase).put("resources", capture());
    }
}
