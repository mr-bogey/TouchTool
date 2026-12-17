package top.bogey.touch_tool.runtime.engine;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import org.junit.Test;

import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCapabilities;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.MatchResult;

import static org.junit.Assert.*;

/** R15 仅供隔离真机包。数学、局部变量、独立线程识图与 Rust 同时运行。 */
public class EngineSoakDeviceTest {
    private static final int N = 1024;
    private static final int TERMS = 16;
    private final Handler main = new Handler(Looper.getMainLooper());

    @Test public void runLong() throws Exception {
        Bench.require("enginesoak");
        String phase = Bench.args.getString("phase");
        boolean vision = "vision".equals(phase), variables = "variables".equals(phase);
        assertTrue(vision || variables || "math".equals(phase));
        int duration = Integer.parseInt(Bench.args.getString("seconds", vision ? "7200" : "1800"));
        int period = Integer.parseInt(Bench.args.getString("period", "60"));
        assertTrue(period > 0 && duration > 0 && duration <= 7200 && duration % period == 0);
        assertTrue(RustCore.capabilities().supports(RustCapabilities.COMPUTE | RustCapabilities.ALLOCATIONS));
        Bench.foreground(true);
        Bench.environment();
        long live = RustCore.activeHandles();
        boolean previous = RustCore.DIAGNOSTICS;
        PowerManager.WakeLock wake = Bench.app.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TouchTool:R15-Compute");
        wake.acquire((duration + 120L) * 1000);
        try (Vision probe = new Vision(vision)) {
            RustCore.DIAGNOSTICS = true;
            EngineOptions.configure(true);
            Task task = variables ? variables() : arithmetic();
            execute(task, variables);
            probe.check();
            long cycles = 0;
            long handles = RustCore.activeHandles();
            var baseline = EngineDiagnostics.snapshot();
            Bench.emit(SoakSample.row(phase, 0, 0, 0).put("cycles", 0).put("n", N)
                    .put("terms", variables ? 0 : TERMS).put("bitmapBytes", probe.bitmapBytes)
                    .put("frames", probe.count.get()).put("visionNs", probe.nanos.get()));
            long start = SystemClock.elapsedRealtime();
            for (int target = period; target <= duration; target += period) {
                long previousCycles = cycles;
                long previousFrames = probe.count.get();
                while (SystemClock.elapsedRealtime() - start < target * 1000L) {
                    execute(task, variables);
                    probe.check();
                    cycles++;
                }
                long elapsed = SystemClock.elapsedRealtime() - start;
                long work = cycles - previousCycles;
                assertTrue(work > 0);
                if (vision) assertTrue(probe.count.get() > previousFrames);
                var now = EngineDiagnostics.snapshot();
                assertEquals(cycles, now.nativeRuns() - baseline.nativeRuns());
                assertEquals(baseline.javaRuns(), now.javaRuns());
                assertEquals(baseline.errors(), now.errors());
                assertEquals(baseline.fallbacks(), now.fallbacks());
                assertEquals(0, now.activeRuns());
                assertEquals(handles, RustCore.activeHandles());
                Bench.emit(SoakSample.row(phase, target, elapsed, work).put("cycles", cycles)
                        .put("n", N).put("terms", variables ? 0 : TERMS)
                        .put("bitmapBytes", probe.bitmapBytes).put("frames", probe.count.get())
                        .put("visionNs", probe.nanos.get()));
            }
        } finally {
            if (wake.isHeld()) wake.release();
            RustCore.DIAGNOSTICS = previous;
            EngineOptions.configure(false);
        }
        assertEquals(live, RustCore.activeHandles());
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        Bench.emit(SoakSample.finish(phase));
    }

    // FOR → 写 i → 写 sum。每次按动态针脚顺序做 16 项加法。
    private Task arithmetic() {
        NumberAddAction add = new NumberAddAction();
        for (int i = 2; i < TERMS; i++)
            add.addPin(add.getPins().size() - 1, new Pin(new PinDouble(1), 0, false, true));
        return EngineComputeDeviceTest.program(1, N, 1, add);
    }

    // FOR → 写 i → 读 i 写 mirror。变量通知和业务进度均通过真实应用入口。
    private Task variables() {
        Task task = new Task();
        Variable i = new Variable(new PinInteger()), mirror = new Variable(new PinInteger());
        task.addVariable(i);
        task.addVariable(mirror);
        ManualStartAction start = new ManualStartAction();
        ForLoopAction loop = new ForLoopAction();
        SetVariableAction write = new SetVariableAction(i), copy = new SetVariableAction(mirror);
        GetVariableAction read = new GetVariableAction(i);
        task.addAction(start);
        task.addAction(loop);
        task.addAction(write);
        task.addAction(copy);
        task.addAction(read);
        loop.getPins().get(4).setValue(new PinInteger(N));
        start.getExecutePin().mutualAddLink(task, loop.getInPin());
        loop.getOutPin().mutualAddLink(task, write.getInPin());
        loop.getPins().get(6).mutualAddLink(task, write.getPinByUid(i.getId()));
        write.getOutPin().mutualAddLink(task, copy.getInPin());
        read.getPins().get(0).mutualAddLink(task, copy.getPinByUid(mirror.getId()));
        return task;
    }

    private void execute(Task task, boolean variables) throws Exception {
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        TaskRunnable run = new TaskRunnable(task, start);
        run.setDebug(false);
        task.execute(run, start, ok -> assertTrue(ok));
        assertEquals(EngineDiagnostics.lastFallback(), "RUST_COMPUTE", run.getExecutionPath());
        assertFalse(run.isStopped());
        assertEquals(2 * N + 1, run.getProgress());
        var state = run.getTask().getVariables();
        assertEquals(N, ((PinInteger) state.get(0).getSaveValue()).intValue());
        if (variables) {
            assertEquals(N, ((PinInteger) state.get(1).getSaveValue()).intValue());
        } else {
            double expected = 3.0 + N * (N + 1) / 2.0 + N * (TERMS - 2);
            assertEquals(expected, ((PinDouble) state.get(1).getSaveValue()).doubleValue(), 0.0);
        }
        // 每次确认主线程已消费本轮通知，避免负载发生器本身产生无限消息积压。
        CountDownLatch drained = new CountDownLatch(1);
        assertTrue(main.post(drained::countDown));
        assertTrue(drained.await(30, TimeUnit.SECONDS));
    }

    // 独立执行应用的原生识图入口。固定图使每帧都有确切答案，不触碰屏幕和用户数据。
    private static final class Vision implements AutoCloseable {
        private final AtomicBoolean stop = new AtomicBoolean();
        private final AtomicLong count = new AtomicLong(), nanos = new AtomicLong();
        private final ExecutorService pool;
        private final Future<?> future;
        private final int bitmapBytes;

        Vision(boolean enabled) {
            if (!enabled) {
                pool = null;
                future = null;
                bitmapBytes = 0;
                return;
            }
            int[] pixels = new int[384 * 216];
            Random random = new Random(20261217);
            for (int i = 0; i < pixels.length; i++) pixels[i] = random.nextInt() | 0xff000000;
            Bitmap source = Bitmap.createBitmap(pixels, 384, 216, Bitmap.Config.ARGB_8888);
            Bitmap template = Bitmap.createBitmap(source, 123, 72, 32, 32);
            bitmapBytes = source.getAllocationByteCount() + template.getAllocationByteCount();
            pool = Executors.newSingleThreadExecutor();
            future = pool.submit(() -> {
                Rect expected = new Rect(123, 72, 155, 104);
                double[] scales = {1.0};
                try {
                    while (!stop.get()) {
                        long begin = System.nanoTime();
                        MatchResult hit = DisplayUtil.nativeMatchTemplate(source, template, 1, scales, false);
                        long elapsed = System.nanoTime() - begin;
                        assertNotNull(hit);
                        assertEquals(expected, hit.area);
                        assertTrue(hit.value >= 0.90);
                        assertFalse(source.isRecycled());
                        assertFalse(template.isRecycled());
                        nanos.addAndGet(elapsed);
                        count.incrementAndGet();
                        // 目标上限约 30 帧每秒，超时帧不补发。
                        long sleep = 33 - elapsed / 1_000_000;
                        if (sleep > 0) SystemClock.sleep(sleep);
                    }
                } finally {
                    template.recycle();
                    source.recycle();
                }
            });
        }

        void check() throws Exception {
            if (future != null && future.isDone()) {
                future.get();
                fail("识图线程提前退出");
            }
        }

        @Override public void close() throws Exception {
            if (future == null) return;
            stop.set(true);
            pool.shutdown();
            try {
                future.get(10, TimeUnit.SECONDS);
                assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
            } finally {
                pool.shutdownNow();
            }
        }
    }
}
