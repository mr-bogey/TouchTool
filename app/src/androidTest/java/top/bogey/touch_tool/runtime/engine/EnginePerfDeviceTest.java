package top.bogey.touch_tool.runtime.engine;

import android.os.Debug;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** R10～R12 真机专项，仅采集独立压测包。所有耗时均为纳秒。 */
public class EnginePerfDeviceTest {
    private long handles;
    private boolean active;

    @Before public void start() throws Exception {
        Bench.require("engineperf");
        Bench.foreground(true);
        Bench.environment();
        handles = RustCore.activeHandles();
        EngineOptions.configure(true);
        RustCore.DIAGNOSTICS = true;
        active = true;
    }

    @After public void end() {
        if (!active) return;
        EngineOptions.configure(false);
        RustCore.DIAGNOSTICS = false;
        assertEquals(handles, RustCore.activeHandles());
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
    }

    private static class Observed extends TaskRunnable {
        long pushed;
        long last;
        long waitNs;
        long logNs;
        int calls;
        int firstDepth;
        int lastDepth;
        final int n;
        final boolean measureDepth;

        Observed(Task task, int n, boolean measureDepth) {
            super(task, (ManualStartAction) task.getActions().get(0));
            this.n = n;
            this.measureDepth = measureDepth;
        }

        @Override public void pushStack(Task task, Action action) {
            pushed = System.nanoTime();
            super.pushStack(task, action);
        }

        @Override public void sleep(long ms) {
            long start = System.nanoTime();
            super.sleep(ms);
            waitNs += System.nanoTime() - start;
            calls++;
            if ((measureDepth && calls == 1) || calls == n) {
                int depth = Thread.currentThread().getStackTrace().length;
                if (calls == 1) firstDepth = depth;
                else lastDepth = depth;
            }
        }

        @Override public void addDebugLog(Action action, int option) {
            long start = System.nanoTime();
            super.addDebugLog(action, option);
            logNs += System.nanoTime() - start;
            if (option == -1 && calls == n) last = System.nanoTime();
        }
    }

    // 启动、执行和收尾计时互不相加，另记录编译子区间。采集、断言和写报告均放在计时外。
    private void sample(Task task, int n, String name, int round, boolean cold, boolean depth) throws Exception {
        if (cold) EngineOptions.trim();
        var before = EngineDiagnostics.snapshot();
        long bytes = RustCore.transferBytes(), calls = RustCore.jniCalls(), jniNs = RustCore.jniNanos();
        var rustBefore = RustCore.allocations();
        long nativeBefore = Debug.getNativeHeapAllocatedSize(), gc = Bench.art("gc-count");
        long allocation = Bench.art("bytes-allocated");
        long start = System.nanoTime();
        Observed run = new Observed(task, n, depth);
        run.setDebug(false);
        long ready = System.nanoTime();
        run.run();
        long end = System.nanoTime();
        long allocated = Bench.art("bytes-allocated") - allocation;
        long nativeAfter = Debug.getNativeHeapAllocatedSize();
        var rustAfter = RustCore.allocations();
        var after = EngineDiagnostics.snapshot();
        long hit = after.planHits() - before.planHits();
        long compiles = after.compiles() - before.compiles();
        Bench.emit(new JSONObject().put("kind", "engine").put("path", run.getExecutionPath()).put("case", name).put("round", round)
                .put("n", n).put("actual", run.getProgress()).put("sleeps", run.calls)
                .put("ns", end - start).put("runNs", end - ready).put("toStackNs", run.pushed - start)
                .put("prepareNs", after.prepareNanos() - before.prepareNanos())
                .put("compileNs", after.compileNanos() - before.compileNanos())
                .put("executeNs", run.last - run.pushed).put("finishNs", end - run.last)
                .put("waitNs", run.waitNs).put("logNs", run.logNs)
                .put("nativeRuns", after.nativeRuns() - before.nativeRuns())
                .put("hits", hit).put("compiles", compiles).put("cachedBytes", after.cachedBytes())
                .put("firstDepth", run.firstDepth).put("lastDepth", run.lastDepth)
                .put("steps", after.steps() - before.steps()).put("ops", after.ops() - before.ops())
                .put("jniCalls", RustCore.jniCalls() - calls).put("jniNs", RustCore.jniNanos() - jniNs)
                .put("bytes", RustCore.transferBytes() - bytes).put("handles", RustCore.activeHandles())
                .put("alloc", allocated).put("gc", Bench.art("gc-count") - gc)
                .put("nativeBefore", nativeBefore).put("nativeAfter", nativeAfter)
                .put("rustLive", rustAfter.liveBytes()).put("rustPeak", rustAfter.peakBytes())
                .put("rustAllocated", rustAfter.allocatedBytes() - rustBefore.allocatedBytes())
                .put("rustFreed", rustAfter.freedBytes() - rustBefore.freedBytes())
                .put("rustAllocs", rustAfter.allocs() - rustBefore.allocs())
                .put("resources", Bench.resources()));
        assertEquals(EngineDiagnostics.lastFallback(), before.nativeRuns() + 1, after.nativeRuns());
        assertEquals(after.activeRuns(), before.activeRuns());
        assertEquals(n, run.getProgress());
        assertEquals(n, run.calls);
        assertEquals(n, after.steps() - before.steps());
        assertTrue(run.last > run.pushed && run.pushed >= ready);
        assertFalse(run.isStopped());
        assertTrue(run.isFinished());
        if (cold) assertEquals(1, compiles);
        if (round >= 0 && name.equals("T13")) assertEquals(1, hit);
        assertTrue(after.cachedBytes() <= 16L * 1024 * 1024);
        if (depth) assertTrue(Math.abs(run.firstDepth - run.lastDepth) <= 2);
    }

    @Test public void chainMatrix() throws Exception {
        int rounds = Integer.parseInt(Bench.args.getString("rounds", "10"));
        for (int n : new int[]{1000, 3000, 10000}) {
            Task task = Bench.chain(n, false);
            for (int i = -1; i < rounds; i++) sample(task, n, "compile", i, true, false);
            for (int i = -1; i < (n == 1000 ? Math.max(30, rounds) : rounds); i++)
                sample(task, n, "T01-probe", i, false, false);
            if (n == 1000) {
                EngineOptions.trim();
                for (int i = -1; i < 100; i++) sample(task, n, "T13", i, false, false);
            }
            EngineOptions.trim();
            assertEquals(handles, RustCore.activeHandles());
        }
    }

    // 独立读取到压栈为止的 ART 分配。R0 只有整次任务计数，所以另用同 APK 的 Java 路径交错对照。
    @Test public void startupAllocation() throws Exception {
        Task task = Bench.chain(1000, false);
        for (int round = -1; round < 10; round++) {
            for (int side = 0; side < 2; side++) {
                boolean rust = ((round + side) & 1) == 0;
                EngineOptions.configure(rust);
                // 切换开关会清空缓存。每个样本在相应引擎上单独预热，压栈读计数的成本独立于时延组。
                Observed warm = new Observed(task, 1000, false);
                warm.setDebug(false);
                warm.run();
                assertEquals(1000, warm.getProgress());
                var before = EngineDiagnostics.snapshot();
                long[] atStack = {-1};
                long baseline = Bench.art("bytes-allocated");
                Observed run = new Observed(task, 1000, false) {
                    @Override public void pushStack(Task copy, Action action) {
                        atStack[0] = Bench.art("bytes-allocated");
                        super.pushStack(copy, action);
                    }
                };
                run.setDebug(false);
                run.run();
                long end = Bench.art("bytes-allocated");
                long hits = EngineDiagnostics.snapshot().planHits() - before.planHits();
                assertTrue(baseline >= 0 && atStack[0] >= baseline && end >= atStack[0]);
                assertEquals(rust ? 1 : 0, hits);
                assertEquals(rust ? "RUST_VM" : "JAVA", run.getExecutionPath());
                assertEquals(1000, run.getProgress());
                assertEquals(1000, run.calls);
                assertFalse(run.isStopped());
                Bench.emit(new JSONObject().put("kind", "startup").put("case", "T13-start")
                        .put("path", run.getExecutionPath()).put("engine", rust ? "rust" : "java")
                        .put("n", 1000).put("actual", run.getProgress()).put("round", round)
                        .put("hits", hits).put("startupAlloc", atStack[0] - baseline)
                        .put("alloc", end - baseline).put("resources", Bench.resources()));
            }
        }
    }

    // 用不同位置的 50,000 张卡核对首末栈深。独立用例避免预热缓存挤占大图空间。
    @Test public void distinctLongChain() throws Exception {
        Task task = Bench.chain(50000, false);
        sample(task, 50000, "depth", 0, true, true);
    }

    // 仅在内存组轮询 Native heap。此轮不计入性能分布，退出及清理后再采一次。
    @Test public void nativeMemory() throws Exception {
        Task task = Bench.chain(10000, false);
        var rustBefore = RustCore.allocations();
        assertTrue("采样构建缺少分配计数", rustBefore.liveBytes() >= 0);
        long baseline = Debug.getNativeHeapAllocatedSize();
        AtomicBoolean sampling = new AtomicBoolean(true);
        AtomicLong peak = new AtomicLong(baseline);
        Thread sampler = new Thread(() -> {
            while (sampling.get()) {
                peak.accumulateAndGet(Debug.getNativeHeapAllocatedSize(), Math::max);
                android.os.SystemClock.sleep(5);
            }
        });
        sampler.start();
        try {
            for (int i = 0; i < 5; i++) sample(task, 10000, "memory", i, true, false);
        } finally {
            sampling.set(false);
            sampler.join(2000);
        }
        long cached = Debug.getNativeHeapAllocatedSize();
        EngineOptions.trim();
        long cleaned = Debug.getNativeHeapAllocatedSize();
        var rustAfter = RustCore.allocations();
        Bench.emit(new JSONObject().put("kind", "memory").put("n", 10000).put("baseline", baseline)
                .put("peak", peak.get()).put("cached", cached).put("cleaned", cleaned)
                .put("handles", RustCore.activeHandles()).put("resources", Bench.resources())
                .put("rustBaseline", rustBefore.liveBytes()).put("rustPeak", rustAfter.peakBytes())
                .put("rustCleaned", rustAfter.liveBytes()));
        assertTrue(rustAfter.liveBytes() - rustBefore.liveBytes() <= 8 * 1024 * 1024);
        assertEquals(handles, RustCore.activeHandles());
    }
}
