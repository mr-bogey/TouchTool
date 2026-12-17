package top.bogey.touch_tool.perf;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.engine.NotificationText;
import top.bogey.touch_tool.runtime.engine.TaskSnapshot;
import top.bogey.touch_tool.runtime.nativecore.RustCompiler;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.runtime.nativecore.RustHandle;
import top.bogey.touch_tool.runtime.nativecore.RustVm;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 对齐 R0 工作量。独立针脚、完整业务图、仅 VM 三种范围分别报告，不混成同一基线。 */
public class EngineEquivalentDeviceTest {
    private final Handler main = new Handler(Looper.getMainLooper());
    private static final String[] ADD = {"direct", "java", "reuse", "rust", "vm"};
    private static final String[] VARIABLE = {"direct", "java", "rust"};

    @Test public void compare() throws Exception {
        Bench.require("engineequivalent");
        Bench.foreground(true);
        Bench.environment();
        long handles = RustCore.activeHandles();
        boolean diagnostics = RustCore.DIAGNOSTICS;
        RustCore.DIAGNOSTICS = true;
        var worker = Executors.newSingleThreadExecutor(job -> new Thread(null, job, "R0-bench", 16L * 1024 * 1024));
        try {
            worker.submit(() -> {
                for (int n : new int[]{10000, 100000}) {
                    for (boolean add : new boolean[]{true, false}) matrix(n, add);
                }
                return null;
            }).get();
        } finally {
            worker.shutdownNow();
            EngineOptions.configure(false);
            RustCore.DIAGNOSTICS = diagnostics;
        }
        assertEquals(handles, RustCore.activeHandles());
    }

    // T02 的初值是 0.0，每轮加 1.0。T03 每轮只写 i 一次，不再增加镜像变量及其通知。
    private Task program(int n, boolean add) {
        Task task = new Task();
        Variable v = new Variable(add ? new PinDouble(0.0) : new PinInteger(0));
        task.addVariable(v);
        ManualStartAction start = new ManualStartAction();
        ForLoopAction loop = new ForLoopAction();
        SetVariableAction store = new SetVariableAction(v);
        task.addAction(start);
        task.addAction(loop);
        task.addAction(store);
        start.getExecutePin().mutualAddLink(task, loop.getInPin());
        loop.getOutPin().mutualAddLink(task, store.getInPin());
        loop.getPins().get(3).setValue(new PinInteger(0));
        loop.getPins().get(4).setValue(new PinInteger(n - 1));
        if (add) {
            GetVariableAction load = new GetVariableAction(v);
            NumberAddAction sum = new NumberAddAction();
            task.addAction(load);
            task.addAction(sum);
            load.getPins().get(0).mutualAddLink(task, sum.getPins().get(0));
            sum.getPins().get(1).setValue(new PinDouble(1.0));
            sum.getPins().get(2).mutualAddLink(task, store.getPinByUid(v.getId()));
        } else {
            loop.getPins().get(6).mutualAddLink(task, store.getPinByUid(v.getId()));
        }
        return task;
    }

    // 隔离针脚口径沿用 R0 的上下文和动作。逐项检查值递增，因此总和相同也无法掩盖乱序。
    private static final class Direct {
        final Task task = new Task();
        final NumberAddAction plus = new NumberAddAction();
        final Variable v = new Variable(new PinInteger());
        final SetVariableAction write;
        final GetVariableAction read;
        final TaskRunnable run;

        Direct(boolean add) {
            if (!add) task.addVariable(v);
            write = new SetVariableAction(v);
            read = new GetVariableAction(v);
            run = Bench.context(task);
        }

        long execute(int n, boolean add) {
            if (add) return Bench.sum(run, plus, n);
            task.cleanVariableSave();
            long sum = 0;
            for (int i = 0; i < n; i++) {
                write.getPinByUid(v.getId()).setValue(new PinInteger(i));
                write.execute(run, write.getInPin());
                sum += checked(run, read, i);
            }
            assertEquals(n - 1, ((PinInteger) task.upFindVariable(v.getId()).getSaveValue()).intValue());
            assertEquals(0, ((PinInteger) v.getValue()).intValue());
            return sum;
        }
    }

    private static int checked(TaskRunnable run, GetVariableAction read, int expected) {
        int actual = read.<PinInteger>getPinValue(run, read.getPins().get(0)).intValue();
        if (actual != expected) throw new AssertionError("读取值 " + actual + " 应为 " + expected);
        return actual;
    }

    // 在下一张写变量卡正式执行之前读取上一次已提交的值。最后一次在退出后读取。
    private static final class Readback extends TaskRunnable {
        final GetVariableAction read;
        int writes, reads;
        long sum;

        Readback(Task task, ManualStartAction start) {
            super(task, start);
            read = new GetVariableAction(task.getVariables().get(0));
        }

        @Override public void addExecuteProgress(Action action) {
            if (action instanceof SetVariableAction && writes++ > 0) consume();
            super.addExecuteProgress(action);
        }

        void consume() { sum += checked(this, read, reads++); }
    }

    // 对齐数值格式器复用策略，仍按 Java 原始执行图求值、通知和调度。
    private static final class Reuse extends TaskRunnable implements NotificationText.Owner {
        private final NotificationText text = new NotificationText();

        Reuse(Task task, ManualStartAction start) { super(task, start); }
        @Override public NotificationText notificationText() { return text; }
    }

    // FOR 分支跑完整业务流程。T03 的读由独立 GET 完成，两端均保留 Java 的读取和求和。
    private long graph(Task task, int n, boolean add, String side) {
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        TaskRunnable run = !add ? new Readback(task, start)
                : side.equals("reuse") ? new Reuse(task, start) : new TaskRunnable(task, start);
        run.setDebug(false);
        task.execute(run, start, ok -> assertTrue(ok));
        assertEquals(EngineDiagnostics.lastFallback(), side.equals("rust") ? "RUST_COMPUTE" : "JAVA", run.getExecutionPath());
        assertEquals(n + 1, run.getProgress());
        var value = run.getTask().getVariables().get(0).getSaveValue();
        if (add) {
            assertEquals((double) n, ((PinDouble) value).doubleValue(), 0.0);
            return n;
        }
        Readback readback = (Readback) run;
        readback.consume();
        assertEquals(n, readback.writes);
        assertEquals(n, readback.reads);
        assertEquals(n - 1, ((PinInteger) value).intValue());
        return readback.sum;
    }

    // 只作分解诊断。计入构建、编译、推进、轨迹和关闭，不执行 Java 变量通知或应用调度。
    private long vm(Task task, int n) {
        int rows = 0;
        try (RustHandle plan = RustCompiler.compile(TaskSnapshot.capture(task).payload());
             RustHandle run = RustVm.start(plan, 0)) {
            while (true) {
                RustVm.Event e = RustVm.advance(run, 512);
                long[] trace = RustVm.trace(run);
                assertEquals(0, trace.length % 4);
                for (int i = 0; i < trace.length; i += 4) {
                    if (rows++ == 0) {
                        assertEquals(1, trace[i]);
                        assertEquals(-1, trace[i + 1]);
                    } else if (trace[i] != 2 || trace[i + 1] != 0 || trace[i + 3] != rows - 2
                            || Double.longBitsToDouble(trace[i + 2]) != rows - 1)
                        throw new AssertionError("轨迹不匹配 " + rows);
                }
                assertEquals(rows, e.steps());
                if (e.status() == RustVm.END) break;
                assertEquals(RustVm.YIELD, e.status());
                assertTrue(rows <= n + 1 && trace.length != 0);
            }
        }
        assertEquals(n + 1, rows);
        return rows - 1;
    }

    // 每条路径预热一次。T02 轮换 15 次，T03 轮换 12 次，输出同步返回及主线程队列屏障的时间。
    private void matrix(int n, boolean add) throws Exception {
        Direct direct = new Direct(add);
        Task task = program(n, add);
        String[] paths = add ? ADD : VARIABLE;
        for (int round = -1; round < (add ? 15 : 12); round++) {
            for (int pos = 0; pos < paths.length; pos++) {
                String path = paths[(round + pos + paths.length) % paths.length];
                EngineOptions.configure(path.equals("rust"));
                var before = EngineDiagnostics.snapshot();
                long bytes = RustCore.transferBytes(), calls = RustCore.jniCalls(), ns = RustCore.jniNanos();
                long allocated = Bench.art("bytes-allocated");
                long handles = RustCore.activeHandles();
                long start = System.nanoTime();
                long result = switch (path) {
                    case "direct" -> direct.execute(n, add);
                    case "vm" -> vm(task, n);
                    default -> graph(task, n, add, path);
                };
                long end = System.nanoTime();
                CountDownLatch done = new CountDownLatch(1);
                assertTrue(main.post(done::countDown));
                assertTrue(done.await(60, TimeUnit.SECONDS));
                long finish = System.nanoTime();
                var after = EngineDiagnostics.snapshot();
                long count = RustCore.jniCalls() - calls;
                if (path.equals("rust") || path.equals("vm")) {
                    // 每批固定为推进、取长度和取数据三次；其余仅为编译、创建和释放。
                    assertTrue(count > 0 && count <= 8 + 3L * ((n + 512) / 512));
                } else assertEquals(0, count);
                assertEquals(handles + (path.equals("rust") ? 1 : 0), RustCore.activeHandles());
                assertEquals(path.equals("rust") ? 1 : 0, after.compiles() - before.compiles());
                assertEquals(add ? n : (long) n * (n - 1) / 2, result);
                assertEquals(before.fallbacks(), after.fallbacks());
                assertEquals(before.errors(), after.errors());
                assertEquals(0, after.activeRuns());
                assertEquals(path.equals("rust") ? 1 : 0, after.nativeRuns() - before.nativeRuns());
                assertEquals(path.equals("java") || path.equals("reuse") ? 1 : 0, after.javaRuns() - before.javaRuns());
                if (!add) {
                    var notice = TaskInfoSummary.getInstance().getVariableChangeInfo();
                    assertNotNull(notice);
                    assertEquals(path.equals("direct") ? direct.v.getId() : task.getVariables().get(0).getId(), notice.varId());
                    assertEquals(Integer.toString(n - 1), notice.value());
                }
                Bench.emit(new JSONObject().put("kind", "equivalent").put("case", add ? "T02" : "T03")
                        .put("path", path).put("n", n).put("round", round).put("result", result)
                        .put("ns", end - start).put("drainedNs", finish - start)
                        .put("alloc", Bench.art("bytes-allocated") - allocated)
                        .put("nativeRuns", after.nativeRuns() - before.nativeRuns())
                        .put("javaRuns", after.javaRuns() - before.javaRuns())
                        .put("steps", after.steps() - before.steps())
                        .put("ops", after.ops() - before.ops())
                        .put("prepareNs", after.prepareNanos() - before.prepareNanos())
                        .put("compileNs", after.compileNanos() - before.compileNanos())
                        .put("jniCalls", count).put("jniNs", RustCore.jniNanos() - ns)
                        .put("bytes", RustCore.transferBytes() - bytes)
                        .put("resources", Bench.resources()));
            }
        }
    }
}
