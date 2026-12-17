package top.bogey.touch_tool.perf;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Rect;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.bool.BooleanAndAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.action.task.CustomEndAction;
import top.bogey.touch_tool.bean.action.task.CustomStartAction;
import top.bogey.touch_tool.bean.action.task.ExecuteTaskAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.thread.BranchMonitor;

/** 只在专用测试进程内构造任务。测量、校验和报告不进入正式 APK。 */
public class RuntimeBenchTest {
    private final int rounds = Integer.parseInt(Bench.args.getString("rounds", "10"));
    private final String only = Bench.args.getString("only", "");
    private interface Work { long execute(JSONObject row) throws Exception; }

    // 按正式线程池的栈大小跑真执行链，避免把测试框架栈大小当成应用能力。
    @Test
    public void runtime() throws Exception {
        Bench.require("runtime");
        Bench.foreground(true);
        Bench.environment();
        ExecutorService worker = Executors.newSingleThreadExecutor(
                job -> new Thread(null, job, "R0-bench", 16L * 1024 * 1024));
        try {
            worker.submit(() -> {
                matrix();
                return null;
            }).get();
        } finally {
            worker.shutdownNow();
        }
    }

    // 预热样本保留但不计入分位数。异常保留原始规模及位置，不把失败换算成加速。
    private void measure(String name, int n, long expected, int count, Work work) throws Exception {
        for (int i = -1; i < count; i++) sample(name, n, expected, i, work);
    }

    private void sample(String name, int n, long expected, int i, Work work) throws Exception {
        JSONObject row = new JSONObject().put("kind", "runtime").put("case", name)
                .put("n", n).put("round", i).put("expected", expected);
        try {
            var engine = top.bogey.touch_tool.ui.blueprint.ReleaseComparison.begin();
            JSONObject before = Bench.resources();
            long t = System.nanoTime();
            long value = work.execute(row);
            long duration = System.nanoTime() - t;
            row.put("ns", duration).put("actual", value);
            assertEquals(expected, value);
            JSONObject after = Bench.resources();
            for (String k : List.of("alloc", "gc", "gcMs", "blockingGcMs", "cpuMs")) {
                if (before.getLong(k) >= 0 && after.getLong(k) >= 0)
                    row.put("delta_" + k, after.getLong(k) - before.getLong(k));
            }
            row.put("resources", after);
            if (engine != null) engine.finish(row);
        } catch (AssertionError | Exception | StackOverflowError e) {
            row.put("error", e.toString());
            if (e.getStackTrace().length > 0) row.put("at", e.getStackTrace()[0].toString());
        }
        Bench.emit(row);
    }

    private boolean selected(String name) {
        return only.isEmpty() || only.equals(name);
    }

    // 每轮使用相同的规模和输入，系统边界由固定值替身取代。
    private void matrix() throws Exception {
        if (selected("T01")) {
            for (int n : new int[]{1000, 3000, 10000}) {
                int count = n == 1000 ? Math.max(30, rounds) : rounds;
                Task task = Bench.chain(n, false);
                // AB/BA 交错，保持同一任务实例与相同预热次数。
                for (int i = -1; i < count; i++) {
                    for (int side = 0; side < 2; side++) {
                        boolean probe = ((i + side) & 1) != 0;
                        chainRound(probe ? "T01-probe" : "T01", task, n, i, probe, false);
                    }
                }
            }
            measure("T01-wait", 5, 1, rounds, row -> {
                TaskRunnable run = Bench.context(new Task());
                long t = System.nanoTime();
                delay(5).execute(run, null);
                row.put("waitNs", System.nanoTime() - t);
                return 1;
            });
            measure("T01-limit", 200001, 200001, rounds, row -> {
                TaskRunnable run = Bench.context(new Task());
                DelayAction action = delay(0);
                for (int j = 1; j <= 200000; j++) run.addExecuteProgress(action);
                assertFalse(run.isStopped());
                run.addExecuteProgress(action);
                assertTrue(run.isStopped());
                return run.getProgress();
            });
            segments();
        }
        for (int n : new int[]{10000, 100000}) {
            if (selected("T02")) {
                NumberAddAction add = new NumberAddAction();
                TaskRunnable run = Bench.context(new Task());
                measure("T02", n, n, rounds, row -> Bench.sum(run, add, n));
            }
            if (selected("T03")) variable(n);
        }
        if (selected("T04")) for (int n : new int[]{10, 50, 100}) conditions(n);
        if (selected("T05")) for (int n : new int[]{10, 50, 100}) dynamic(n);
        if (selected("T06")) for (int n : new int[]{1000, 10000}) collections(n);
        if (selected("T07")) for (int n : new int[]{100, 1000}) {
            Child child = new Child();
            measure("T07", n, n, rounds, row -> {
                long t = System.nanoTime();
                int calls = child.call(n);
                row.put("callNs", System.nanoTime() - t).put("copies", calls);
                return calls;
            });
        }
        if (selected("T08")) parallel();
        if (selected("T11")) {
            chain("T11-off", 50, rounds, true, false);
            chain("T11-on", 50, rounds, true, true);
        }
        if (selected("T13")) chain("T13", 1000, Math.max(100, rounds), true, false);
        if (selected("T15")) mixed();
    }

    // 固定零延迟、固定分支的真实卡片。
    private static DelayAction delay(int ms) {
        DelayAction action = new DelayAction();
        action.getDelay().setValue(new PinValueArea(ms, ms));
        return action;
    }

    private void chain(String name, int n, int count, boolean probe, boolean debug) throws Exception {
        Task task = Bench.chain(n, false);
        for (int i = -1; i < count; i++) chainRound(name, task, n, i, probe, debug);
    }

    private void chainRound(String name, Task task, int n, int index, boolean probe, boolean debug) throws Exception {
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        sample(name, n, n, index, row -> {
            long t = System.nanoTime();
            TaskRunnable run = probe ? new Observed(task, start, n) : new TaskRunnable(task, start);
            run.setDebug(debug);
            long ready = System.nanoTime();
            run.run();
            long end = System.nanoTime();
            row.put("startupNs", ready - t).put("runNs", end - ready)
                    .put("actions", run.getProgress()).put("stopped", run.isStopped());
            if (Bench.args.containsKey("group")) {
                row.put("chainEngine", String.valueOf(run.getExecutionPath()))
                        .put("chainFallback", String.valueOf(run.getExecutionFallback()));
            }
            if (run instanceof Observed observed) observed.write(row, ready, end);
            row.put("termination", run.isStopped() ? "stopped" : run.getProgress() != n ? "incomplete" : "finished");
            assertTrue(run.isFinished());
            assertFalse(run.isStopped());
            if (name.startsWith("T11")) {
                var store = LogSaver.getInstance().getLogSave(task.getId());
                int logs = store.getLogCount();
                row.put("logs", logs);
                assertEquals(debug, logs > 0);
                assertTrue(store.livePath().isEmpty());
                if (debug) {
                    assertEquals(n + 2, logs);
                    for (int i = 1; i <= logs; i++) {
                        var item = store.getLog(String.valueOf(i));
                        assertNotNull(item);
                        assertEquals(String.valueOf(i), item.getUid());
                        assertNotNull(item.getLogObject());
                    }
                }
                LogSaver.getInstance().clearLog(task.getId());
            }
            return run.getProgress();
        });
    }

    // 仅诊断轮装入计时子类。用 pushStack 记录整任务复制完毕，用最后一张卡的出栈测量收尾。
    private static final class Observed extends TaskRunnable {
        final int target;
        long pushed, last, waitNs, logNs;
        int stack, sleeps;

        Observed(Task task, ManualStartAction start, int target) {
            super(task, start);
            this.target = target;
        }

        @Override public void pushStack(Task task, Action start) {
            pushed = System.nanoTime();
            super.pushStack(task, start);
        }

        @Override public void sleep(long ms) {
            long t = System.nanoTime();
            super.sleep(ms);
            waitNs += System.nanoTime() - t;
            if (++sleeps == target) stack = Thread.currentThread().getStackTrace().length;
        }

        @Override public void addDebugLog(Action action, int option) {
            long t = System.nanoTime();
            super.addDebugLog(action, option);
            logNs += System.nanoTime() - t;
            if (option == -1 && sleeps == target) last = System.nanoTime();
        }

        void write(JSONObject row, long begin, long end) throws Exception {
            row.put("prepareNs", pushed - begin).put("toStackNs", pushed - begin + row.getLong("startupNs"))
                    .put("executeNs", last - pushed)
                    .put("finishNs", end - last).put("waitNs", waitNs).put("logNs", logNs)
                    .put("maxStack", stack).put("pins", sleeps);
            assertEquals(target, sleeps);
            assertTrue(last > pushed && pushed >= begin);
        }
    }

    // 隔离同一任务的主要操作，避免将嵌套计时相加。复制次数为本专项显式调用次数。
    private void segments() throws Exception {
        Task task = Bench.chain(1000, false);
        for (int i = 0; i < 100; i++) task.addVariable(new Variable(new PinInteger(i)));
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        Pin pin = ((DelayAction) task.getActions().get(1)).getInPin();
        String text = GsonUtil.gson.toJson(task);
        measure("T01-segments", 1000, 1000, Math.max(30, rounds), row -> {
            long t = System.nanoTime();
            Task copy = task.copy();
            long t1 = System.nanoTime();
            String encoded = GsonUtil.gson.toJson(task);
            long t2 = System.nanoTime();
            Task decoded = GsonUtil.gson.fromJson(text, Task.class);
            long t3 = System.nanoTime();
            copy.cleanVariableSave();
            long t4 = System.nanoTime();
            int pins = 0, links = 0;
            for (int i = 0; i < 1000; i++) if (task.getActions().get(1).getPinById(pin.getId()) == pin) pins++;
            long t5 = System.nanoTime();
            for (int i = 0; i < 1000; i++) if (start.getExecutePin().getLinkedPin(task) == pin) links++;
            long t6 = System.nanoTime();
            int copies = 0;
            PinDouble value = new PinDouble(7);
            for (int i = 0; i < 1000; i++) if (((PinDouble) value.copy()).doubleValue() == 7) copies++;
            long t7 = System.nanoTime();
            row.put("copyNs", t1-t).put("encodeNs", t2-t1).put("decodeNs", t3-t2)
                    .put("variableInitNs", t4-t3).put("pinLookupNs", t5-t4)
                    .put("linkLookupNs", t6-t5).put("valueCopyNs", t7-t6)
                    .put("pins", pins).put("copies", copies).put("links", links);
            assertEquals(text.length(), encoded.length());
            assertEquals(1001, decoded.getActions().size());
            assertEquals(1000, copies);
            assertEquals(1000, pins);
            return links;
        });
    }

    // 每轮先重置局部值，一次写卡配一次读卡，累加校验防止中间结果被跳过。
    private void variable(int n) throws Exception {
        Task task = new Task();
        Variable v = new Variable(new PinInteger());
        task.addVariable(v);
        SetVariableAction set = new SetVariableAction(v);
        GetVariableAction get = new GetVariableAction(v);
        TaskRunnable run = Bench.context(task);
        measure("T03", n, (long) n * (n - 1) / 2, rounds, row -> {
            task.cleanVariableSave();
            long sum = 0;
            for (int i = 0; i < n; i++) {
                set.getPinByUid(v.getId()).setValue(new PinInteger(i));
                set.execute(run, set.getInPin());
                sum += get.<PinInteger>getPinValue(run, get.getPins().get(0)).intValue();
            }
            row.put("pins", 2L * n);
            assertEquals(n - 1, ((PinInteger) task.upFindVariable(v.getId()).getSaveValue()).intValue());
            assertEquals(0, ((PinInteger) v.getValue()).intValue());
            return sum;
        });
    }

    // 每层真分支递归进入下一层，末尾另验证短路与不会求取第二输入。
    private void conditions(int n) throws Exception {
        Task task = new Task();
        IfConditionAction first = null, previous = null;
        for (int i = 0; i < n; i++) {
            IfConditionAction next = new IfConditionAction();
            next.getPins().get(2).setValue(new PinBoolean(true));
            task.addAction(next);
            if (previous != null) previous.getOutPin().mutualAddLink(task, next.getInPin());
            else first = next;
            previous = next;
        }
        BooleanAndAction gate = new BooleanAndAction();
        BooleanAndAction second = new BooleanAndAction();
        task.addAction(gate);
        task.addAction(second);
        gate.getPins().get(4).setValue(new PinBoolean(true));
        second.getPins().get(5).mutualAddLink(task, gate.getPins().get(1));
        IfConditionAction entry = first;
        measure("T04", n, n, rounds, row -> {
            TaskRunnable run = Bench.context(task);
            int[] calls = {0};
            run.addListener(new ITaskListener() {
                @Override public void onCalculate(TaskRunnable r, Action a) {
                    if (a == second) calls[0]++;
                }
            });
            entry.execute(run, entry.getInPin());
            assertFalse(gate.<PinBoolean>getPinValue(run, gate.getPins().get(5)).getValue());
            row.put("shortCalls", calls[0]);
            assertEquals(0, calls[0]);
            gate.getPins().get(4).setValue(new PinBoolean(false));
            try {
                gate.getPinValue(run, gate.getPins().get(5));
                assertEquals("关闭短路后应读取第二输入", 1, calls[0]);
            } finally {
                gate.getPins().get(4).setValue(new PinBoolean(true));
            }
            return run.getProgress() + 1;
        });
    }

    // 固定输入和动态输入分别位于结果针脚两侧。
    private void dynamic(int n) throws Exception {
        NumberAddAction add = new NumberAddAction();
        for (int i = 2; i < n; i++)
            add.addPin(add.getPins().size() - 1, new Pin(new PinDouble(), 0, false, true));
        List<Pin> inputs = add.getDynamicPins();
        for (int i = 0; i < inputs.size(); i++) inputs.get(i).setValue(new PinDouble(i + 1));
        TaskRunnable run = Bench.context(new Task());
        measure("T05", n, n * (n + 1L) / 2, Math.max(30, rounds), row -> {
            assertEquals(inputs, add.getDynamicPins());
            long t = System.nanoTime();
            double result = add.<PinDouble>getPinValue(run, add.getPins().get(2)).doubleValue();
            row.put("computeNs", System.nanoTime() - t).put("pins", n);
            return (long) result;
        });
    }

    // 两个容器指向同一个元素，更新一个引用后从另一个验证。
    private void collections(int n) throws Exception {
        measure("T06", n, (long) n * (n + 1) / 2, rounds, row -> {
            PinList list = new PinList(new PinInteger());
            PinMap map = new PinMap(new PinInteger(), new PinInteger());
            for (int i = 0; i < n; i++) {
                PinInteger value = new PinInteger(i);
                list.add(value);
                map.put(new PinInteger(i), value);
            }
            long total = 0;
            for (int i = 0; i < n; i++) {
                PinInteger v = (PinInteger) list.get(i);
                v.setValue(i + 1);
                PinInteger read = (PinInteger) map.get(new PinInteger(i));
                assertSame(v, read);
                total += read.intValue();
            }
            return total;
        });
    }

    // 自定义输入、返回针脚用真实动作同步 UID，重复调用后检查回到父帧。
    static final class Child {
        final Task parent = new Task();
        final ExecuteTaskAction invoke = new ExecuteTaskAction();
        final Pin input;
        final Pin result;

        Child() {
            Task sub = new Task();
            sub.setTitle("R0-child");
            parent.addTask(sub);
            CustomStartAction begin = new CustomStartAction();
            CustomEndAction end = new CustomEndAction();
            Pin value = new Pin(new PinInteger(17), 0, false, true);
            end.addPin(value);
            sub.addAction(begin);
            sub.addAction(end);
            begin.getOutPin().mutualAddLink(sub, end.getInPin());
            parent.addAction(invoke);
            invoke.setTask(sub);
            invoke.sync(parent, sub);
            input = invoke.getPinByUid(begin.getOutPin().getUid());
            result = invoke.getPinByUid(value.getUid());
        }

        int call(int n) {
            TaskRunnable run = Bench.context(parent);
            for (int i = 0; i < n; i++) {
                invoke.execute(run, input);
                assertEquals(17, result.getValue(PinInteger.class).intValue());
                assertSame(parent, run.getTask());
            }
            return run.getProgress() / 2;
        }
    }

    // 不写系统无障碍设置。仅替代分支提交入口，保留真实 ParallelExecuteAction 与 TaskRunnable。
    static final class BranchService extends MainAccessibilityService {
        final ExecutorService pool = Executors.newFixedThreadPool(8);
        final List<TaskRunnable> pending = new ArrayList<>();

        @Override public TaskRunnable runTask(Task task, StartAction start, ITaskListener listener, TaskRunnable parent) {
            TaskRunnable branch = new TaskRunnable(task, start);
            branch.setRoot(parent);
            branch.addListener(listener);
            pending.add(branch);
            branch.setFuture(pool.submit(branch));
            return branch;
        }
    }

    private void parallel() throws Exception {
        MainApplication app = MainApplication.getInstance();
        assertNull(app.getService());
        BranchService[] holder = new BranchService[1];
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .runOnMainSync(() -> holder[0] = new BranchService());
        BranchService service = holder[0];
        app.setService(service);
        try {
            for (int n : new int[]{2, 4, 8}) {
                for (boolean timeout : new boolean[]{false, true}) {
                    Task task = new Task();
                    ParallelExecuteAction parallel = new ParallelExecuteAction();
                    task.addAction(parallel);
                    parallel.getPins().get(2).setValue(new PinInteger(n));
                    parallel.getPins().get(3).setValue(new PinInteger(timeout ? 10 : 5000));
                    for (int j = 2; j < n; j++)
                        parallel.addPin(4, new Pin(new PinExecute(), 0, true, true));
                    for (Pin branch : parallel.getDynamicPins()) {
                        DelayAction delay = delay(timeout ? 500 : 1);
                        task.addAction(delay);
                        branch.mutualAddLink(task, delay.getInPin());
                    }
                    measure(timeout ? "T08-timeout" : "T08", n, n, rounds, row -> {
                        service.pending.clear();
                        parallel.execute(Bench.context(task), parallel.getInPin());
                        int stopped = 0;
                        for (TaskRunnable branch : service.pending) {
                            branch.getDone().get(5, TimeUnit.SECONDS);
                            if (branch.isStopped()) stopped++;
                            else assertEquals(1, branch.getProgress());
                        }
                        boolean success = parallel.getPins().get(parallel.getPins().size()-2)
                                .getValue(PinBoolean.class).getValue();
                        row.put("stopped", stopped).put("success", success).put("completed", service.pending.size())
                                .put("running", BranchMonitor.getRunning(parallel.getId()));
                        assertEquals(timeout ? n : 0, stopped);
                        assertEquals(0, BranchMonitor.getRunning(parallel.getId()));
                        assertEquals("并行完成标志", !timeout, success);
                        return service.pending.size();
                    });
                }
            }
        } finally {
            app.setService(null);
            service.pool.shutdownNow();
            assertTrue(service.pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    // 在固定像素上走真实识图，变量记录命中次数。系统动作替身只收集请求，不点击设备。
    private void mixed() throws Exception {
        Child child = new Child();
        Variable count = new Variable(new PinInteger());
        child.parent.addVariable(count);
        int[] colors = new int[96 * 64];
        Random random = new Random(20261216);
        for (int i = 0; i < colors.length; i++) colors[i] = random.nextInt() | 0xff000000;
        Bitmap frame = Bitmap.createBitmap(colors, 96, 64, Bitmap.Config.ARGB_8888);
        Rect expected = new Rect(22, 18, 38, 34);
        Bitmap template = Bitmap.createBitmap(frame, 22, 18, 16, 16);
        try {
            measure("T15", 10, 10, rounds, row -> {
                List<String> requests = new ArrayList<>();
                count.setSaveValue(new PinInteger(0));
                long vision = 0;
                for (int i = 0; i < 10; i++) {
                    long t = System.nanoTime();
                    Rect hit = DisplayUtil.matchTemplate(frame, template, null, 90);
                    vision += System.nanoTime() - t;
                    assertEquals(expected, hit);
                    assertEquals(1, child.call(1));
                    PinInteger hits = (PinInteger) child.parent.upFindVariable(count.getId()).getSaveValue();
                    hits.setValue(hits.intValue() + 1);
                    requests.add((1700000000000L + i) + ":tap:" + hit.centerX() + "," + hit.centerY());
                }
                for (int i = 0; i < 10; i++) assertEquals((1700000000000L + i) + ":tap:30,26", requests.get(i));
                row.put("visionNs", vision).put("requests", requests.size()).put("requestHash", requests.hashCode())
                        .put("events", new org.json.JSONArray(requests));
                assertEquals(10, ((PinInteger) count.getSaveValue()).intValue());
                return requests.size();
            });
        } finally {
            frame.recycle();
            template.recycle();
        }
        // 单列显式整图区域与不可变输入的所有权探针，避免将原图释放误报为第二次识图未命中。
        measure("T15-clip", 2, 2, rounds, row -> {
            Bitmap source = Bitmap.createBitmap(colors, 96, 64, Bitmap.Config.ARGB_8888);
            Bitmap piece = Bitmap.createBitmap(source, 22, 18, 16, 16);
            try {
                for (int i = 0; i < 2; i++) {
                    Rect hit = DisplayUtil.matchTemplate(source, piece, new Rect(0, 0, 96, 64), 90);
                    assertEquals(expected, hit);
                    row.put("hits", i + 1).put("recycled", source.isRecycled());
                    assertFalse("全图裁剪释放了调用方原图", source.isRecycled());
                }
                return 2;
            } finally {
                if (!source.isRecycled()) source.recycle();
                piece.recycle();
            }
        });
    }
}
