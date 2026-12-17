package top.bogey.touch_tool.runtime.engine;

import android.app.Activity;
import android.app.Presentation;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Display;
import android.view.View;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.InnerStartAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCapabilities;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.DisplayFlags;
import top.bogey.touch_tool.service.display.DisplayKeepAlivePolicy;
import top.bogey.touch_tool.service.display.DisplayProfile;
import top.bogey.touch_tool.utils.thread.BranchMonitor;

import static org.junit.Assert.*;

/** R15 并行任务或 Rust 与私有虚拟屏共存。每秒一次根任务，每个周期分别核对执行路径、工作量和释放。 */
public class EngineCoexistDeviceTest {
    private interface Workload extends AutoCloseable {
        void tick(int index) throws Exception;
        void stats(JSONObject row) throws Exception;
    }

    // 在主线程完成屏幕展示和服务对象创建，拒绝无期限等待。
    private static <T> T main(Callable<T> work) throws Exception {
        FutureTask<T> task = new FutureTask<>(work);
        assertTrue(new Handler(Looper.getMainLooper()).post(task));
        return task.get(10, TimeUnit.SECONDS);
    }

    @Test public void runLong() throws Exception {
        Bench.require("enginesoak");
        String phase = Bench.args.getString("phase", "");
        int seconds = Integer.parseInt(Bench.args.getString("seconds", "7200"));
        int period = Integer.parseInt(Bench.args.getString("period", "60"));
        assertTrue("parallel".equals(phase) || "display".equals(phase));
        assertTrue(seconds >= 1 && seconds <= 7200 && period >= 1 && period <= 600);
        Activity activity = Bench.foreground(true);
        Bench.environment();
        assertTrue(RustCore.capabilities().supports(RustCapabilities.ALLOCATIONS | RustCapabilities.VM
                | RustCapabilities.FRAMES | RustCapabilities.CONTROL));
        PowerManager.WakeLock wake = Bench.app.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TouchTool:R15-Coexist");
        long baseline = RustCore.activeHandles();
        boolean tracing = RustCore.DIAGNOSTICS;
        wake.acquire((seconds + 120L) * 1000);
        try {
            EngineOptions.configure(true);
            RustCore.DIAGNOSTICS = true;
            try (Workload workload = phase.equals("parallel") ? new Parallel() : new Virtual(activity)) {
                collect(phase, workload, seconds, period);
            }
            EngineOptions.configure(false);
            assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
            assertEquals(baseline, RustCore.activeHandles());
            Bench.emit(SoakSample.finish(phase));
        } finally {
            if (wake.isHeld()) wake.release();
            RustCore.DIAGNOSTICS = tracing;
            EngineOptions.configure(false);
        }
    }

    // 记录开始时点与每分钟的累计业务量，慢轮不以补跑掩盖吞吐下降。
    private static void collect(String phase, Workload workload, int seconds, int period) throws Exception {
        int cycles = 0;
        long active = 0;
        var initial = EngineDiagnostics.snapshot();
        long start = SystemClock.elapsedRealtime(), next = start;
        for (int until = 0; ; until = Math.min(seconds, until + period)) {
            int completed = cycles;
            long deadline = start + 1000L * until;
            while (SystemClock.elapsedRealtime() < deadline) {
                long now = SystemClock.elapsedRealtime();
                if (now < next) {
                    SystemClock.sleep(Math.min(deadline, next) - now);
                    continue;
                }
                long begin = System.nanoTime();
                workload.tick(cycles);
                active += System.nanoTime() - begin;
                cycles++;
                next = Math.max(next + 1000, now + 1);
            }
            long elapsed = until == 0 ? 0 : SystemClock.elapsedRealtime() - start;
            JSONObject row = SoakSample.row(phase, until, elapsed, cycles - completed)
                    .put("cycles", cycles).put("activeNs", active);
            workload.stats(row);
            Bench.emit(row);
            var current = EngineDiagnostics.snapshot();
            assertEquals(initial.javaRuns(), current.javaRuns());
            assertEquals(initial.fallbacks(), current.fallbacks());
            assertEquals(initial.errors(), current.errors());
            assertEquals(0, current.activeRuns());
            assertTrue("任务吞吐低于每秒 0.98 次", cycles >= until * .98);
            if (until >= seconds) return;
        }
    }

    // 只替换提交入口，分支走实际 TaskRunnable 与 Rust 帧；测试不会设置系统无障碍服务。
    private static final class BranchService extends MainAccessibilityService {
        final ExecutorService workers = Executors.newFixedThreadPool(8);
        final List<TaskRunnable> branches = new ArrayList<>();

        @Override public TaskRunnable runTask(Task task, StartAction entry, ITaskListener listener, TaskRunnable parent) {
            assertNotNull(((InnerStartAction) entry).getBranch());
            TaskRunnable child = new TaskRunnable(task, entry);
            child.setDebug(false);
            child.setRoot(parent);
            child.addListener(listener);
            branches.add(child);
            child.setFuture(workers.submit(child));
            return child;
        }
    }

    private static final class Parallel implements Workload {
        final Task[] roots = {program(2), program(4), program(8)};
        final BranchService service;
        long completed;

        Parallel() throws Exception {
            MainApplication app = MainApplication.getInstance();
            assertNull("隔离包已连接真实服务，不能替换", app.getService());
            service = main(BranchService::new);
            app.setService(service);
        }

        // 同时覆盖默认分支和动态扩展分支，所有分支执行一次 5ms 延时。
        private static Task program(int n) {
            Task root = new Task();
            ManualStartAction entry = new ManualStartAction();
            ParallelExecuteAction parallel = new ParallelExecuteAction();
            root.addAction(entry);
            root.addAction(parallel);
            entry.getExecutePin().mutualAddLink(root, parallel.getInPin());
            parallel.getPins().get(2).setValue(new PinInteger(n));
            parallel.getPins().get(3).setValue(new PinInteger(5000));
            for (int i = 2; i < n; i++) parallel.addPin(4, new Pin(new PinExecute(), 0, true, true));
            for (Pin pin : parallel.getDynamicPins()) {
                DelayAction delay = new DelayAction();
                delay.getDelay().setValue(new PinValueArea(5, 5));
                root.addAction(delay);
                pin.mutualAddLink(root, delay.getInPin());
            }
            return root;
        }

        @Override public void tick(int index) throws Exception {
            int n = 2 << (index % roots.length);
            Task task = roots[index % roots.length];
            service.branches.clear();
            ManualStartAction entry = (ManualStartAction) task.getActions().get(0);
            TaskRunnable run = new TaskRunnable(task, entry);
            run.setDebug(false);
            run.run();
            assertTrue(run.isFinished());
            assertEquals("RUST_FRAMES", run.getExecutionPath());
            assertEquals(1, run.getProgress());
            assertFalse(run.isStopped());
            assertEquals(n, service.branches.size());
            for (TaskRunnable branch : service.branches) {
                branch.getDone().get(5, TimeUnit.SECONDS);
                assertEquals("RUST_FRAMES", branch.getExecutionPath());
                assertEquals(1, branch.getProgress());
                assertFalse(branch.isStopped());
                assertTrue(branch.isFinished());
                completed++;
            }
            var action = run.getTask().getActions().get(1);
            List<Pin> pins = action.getPins();
            assertTrue(pins.get(pins.size() - 2).getValue(PinBoolean.class).getValue());
            assertEquals(0, BranchMonitor.getRunning(action.getId()));
            assertEquals(0, RustCore.activeHandles());
        }

        @Override public void stats(JSONObject row) throws Exception { row.put("branches", completed); }

        @Override public void close() throws Exception {
            MainApplication app = MainApplication.getInstance();
            if (app.getService() == service) app.setService(null);
            for (TaskRunnable branch : service.branches) if (!branch.isFinished()) branch.stop();
            service.workers.shutdownNow();
            assertTrue(service.workers.awaitTermination(10, TimeUnit.SECONDS));
            service.branches.clear();
        }
    }

    private static final class Virtual implements Workload {
        final Task task;
        final PrivateDisplayChannel service = new PrivateDisplayChannel();
        final DisplaySession session;
        final int display;
        Presentation presentation;
        View pattern;
        int version;
        long frames;

        Virtual(Activity activity) throws Exception {
            task = Bench.chain(1000, false);
            int[] metrics = DisplaySession.mainMetrics();
            session = DisplaySession.create(service, DisplayProfile.custom(640, 480, 200),
                    DisplayFlags.PRESET_DEFAULT, DisplayKeepAlivePolicy.destroy(),
                    metrics[0], metrics[1], metrics[2]);
            display = session.getDisplayId();
            boolean ready = false;
            try {
                assertTrue(display > 0);
                session.addConsumer(this);
                main(() -> {
                    Display screen = service.manager.getDisplay(display);
                    assertNotNull(screen);
                    assertTrue((screen.getFlags() & Display.FLAG_PRIVATE) != 0);
                    presentation = new Presentation(activity, screen);
                    pattern = new View(presentation.getContext());
                    pattern.setBackgroundColor(Color.BLACK);
                    presentation.setContentView(pattern);
                    presentation.show();
                    return null;
                });
                ready = true;
            } finally {
                if (!ready) close();
            }
        }

        // 每轮让私有屏产生新颜色，同时推进千步链。读取对应帧并校验版本、归属和中心色。
        @Override public void tick(int index) throws Exception {
            boolean green = (index & 1) == 0;
            main(() -> {
                assertTrue(presentation.isShowing());
                pattern.setBackgroundColor(green ? Color.GREEN : Color.BLUE);
                return null;
            });
            ManualStartAction entry = (ManualStartAction) task.getActions().get(0);
            TaskRunnable run = new TaskRunnable(task, entry);
            run.setDebug(false);
            run.run();
            assertEquals("RUST_VM", run.getExecutionPath());
            assertEquals(1000, run.getProgress());
            assertTrue(run.isFinished());
            assertFalse(run.isStopped());
            long deadline = SystemClock.elapsedRealtime() + 3000;
            while (SystemClock.elapsedRealtime() < deadline) {
                DisplaySession.FrameSnapshot frame = session.awaitTaskFrame(100);
                if (frame == null) continue;
                try {
                    assertEquals(display, frame.info().displayId());
                    if (frame.info().version() > version) {
                        var bitmap = frame.bitmap();
                        int pixel = bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2);
                        int difference = Color.green(pixel) - Color.blue(pixel);
                        if (green ? difference > 128 : difference < -128) {
                            version = frame.info().version();
                            frames++;
                            return;
                        }
                    }
                } finally {
                    frame.bitmap().recycle();
                }
                SystemClock.sleep(20);
            }
            fail("私有虚拟屏未返回预期颜色，轮次 " + index + "，上次帧 " + version);
        }

        @Override public void stats(JSONObject row) throws Exception {
            row.put("displayId", display).put("frameVersion", version).put("frames", frames)
                    .put("channel", "androidPrivate").put("width", session.getWidth()).put("height", session.getHeight());
        }

        // 先收起自有展示窗口，再关闭实际 ImageReader 与虚拟屏。只清理当前通道持有的屏幕。
        @Override public void close() throws Exception {
            try {
                if (presentation != null) main(() -> {
                    presentation.dismiss();
                    return null;
                });
            } finally {
                try {
                    session.removeConsumer(this);
                    session.release();
                } finally {
                    service.releaseAllDisplays();
                }
            }
            long deadline = SystemClock.elapsedRealtime() + 2000;
            while (service.manager.getDisplay(display) != null && SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(20);
            assertTrue(session.isReleased());
            assertNull(service.manager.getDisplay(display));
        }
    }
}
