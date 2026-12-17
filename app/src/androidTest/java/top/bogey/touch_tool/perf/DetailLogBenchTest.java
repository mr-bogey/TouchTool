package top.bogey.touch_tool.perf;

import static org.junit.Assert.*;

import android.app.Activity;
import android.graphics.Bitmap;
import android.view.ViewGroup;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.Test;

import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.other.log.DateTimeLog;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.save.log.DetailTrace;
import top.bogey.touch_tool.bean.save.log.LogSave;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.ui.tool.log.LogFloatView;

/** T11 单独进程。固定夹具交错比较开关，计时结束后逐条读回验证。 */
public final class DetailLogBenchTest {
    private final LogSaver logs = LogSaver.getInstance();

    @Test public void detail() throws Exception {
        Bench.require("detail");
        Activity activity = Bench.foreground(true);
        Bench.environment();
        var worker = Executors.newSingleThreadExecutor(job -> new Thread(null, job, "T11", 16L * 1024 * 1024));
        try {
            worker.submit(() -> {
                int rounds = Integer.parseInt(Bench.args.getString("rounds", "30"));
                String mode = Bench.args.getString("only", "0");
                boolean rust = mode.startsWith("rust");
                if (rust || mode.startsWith("fast")) {
                    EngineOptions.configure(rust);
                    try {
                        compare(activity, rounds, Integer.parseInt(mode.substring(4)));
                    } finally {
                        EngineOptions.configure(false);
                    }
                    return null;
                }
                int order = Integer.parseInt(mode);
                for (int n : new int[]{50, 1000}) {
                    Task task = Bench.chain(n, false);
                    for (int i = -2; i < rounds; i++) {
                        boolean first = ((i + order) & 1) == 1;
                        chain(task, n, i, first, false, false);
                        chain(task, n, i, !first, false, false);
                    }
                    for (int i = 0; i < 3; i++) chain(task, n, i, true, true, false);
                    window(activity, task, n);
                }
                fixtures();
                return null;
            }).get();
        } finally {
            DetailTrace.active = null;
            logs.configureFastDetail(false, false);
            worker.shutdownNow();
            assertTrue(worker.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    // 轮换原关闭、原开启、优化开启、优化关闭，第二个进程采用反向顺序。
    private void compare(Activity activity, int rounds, int order) throws Exception {
        for (int n : new int[]{50, 1000}) {
            Task task = Bench.chain(n, false);
            for (int i = -2; i < rounds; i++) {
                for (int j = 0; j < 4; j++) {
                    int variant = Math.floorMod(i + (order == 0 ? j : 3 - j), 4);
                    boolean fast = variant >= 2;
                    logs.configureFastDetail(fast, fast);
                    chain(task, n, i, variant == 1 || variant == 2, false, false);
                }
            }
            logs.configureFastDetail(true, true);
            window(activity, task, n);
        }
        fixtures();
    }

    // 挂载真实日志视图，经过正常监听、定时刷新与 RecyclerView 布局，不开系统悬浮权限。
    private void window(Activity activity, Task task, int n) throws Exception {
        var inst = InstrumentationRegistry.getInstrumentation();
        var ref = new AtomicReference<LogFloatView>();
        inst.runOnMainSync(() -> {
            var view = new LogFloatView(activity, task);
            activity.addContentView(view, new ViewGroup.LayoutParams(-1, -1));
            ref.set(view);
        });
        try {
            inst.waitForIdleSync();
            assertTrue(ref.get().isAttachedToWindow());
            for (int i = 0; i < 3; i++) {
                chain(task, n, i, true, true, true);
                Thread.sleep(150);
                inst.waitForIdleSync();
            }
        } finally {
            inst.runOnMainSync(() -> ((ViewGroup) ref.get().getParent()).removeView(ref.get()));
        }
    }

    // 原实现同步保存，执行返回时所有日志均可读。先停表及采样，再逐项校验。
    private void chain(Task task, int n, int i, boolean enabled, boolean probe, boolean live) throws Exception {
        var start = (ManualStartAction) task.getActions().get(0);
        var save = logs.getLogSave(task.getId());
        logs.clearLog(task.getId());
        DetailTrace trace = probe ? new DetailTrace() : null;
        DetailTrace.active = trace;
        long[] before = save.detailStats();
        long gc = Bench.art("gc-count");
        long bytes = Bench.art("bytes-allocated");
        long begin = System.nanoTime();
        TaskRunnable run = new TaskRunnable(task, start);
        run.setDebug(enabled);
        run.run();
        long elapsed = System.nanoTime() - begin;
        long allocated = Bench.art("bytes-allocated") - bytes;
        long collections = Bench.art("gc-count") - gc;
        DetailTrace.active = null;
        assertTrue(bytes >= 0 && gc >= 0 && allocated >= 0 && collections >= 0);
        assertEquals(Bench.args.getString("only", "").startsWith("rust") ? "RUST_VM" : "JAVA", run.getExecutionPath());
        assertTrue(run.isFinished());
        assertFalse(run.isStopped());
        assertEquals(n, run.getProgress());
        assertTrue(save.livePath().isEmpty());
        assertEquals(enabled ? n + 2 : 0, save.getLogCount());
        if (enabled) validate(task, save, n);
        JSONObject row = new JSONObject().put("kind", "detail").put("case", enabled ? "original" : "off")
                .put("n", n).put("round", i).put("live", live).put("probe", probe)
                .put("pid", android.os.Process.myPid()).put("logs", save.getLogCount())
                .put("returnNs", elapsed).put("readableNs", elapsed).put("committedNs", elapsed)
                .put("alloc", allocated).put("gc", collections);
        long[] stats = save.detailStats();
        assertEquals(0, stats[0]);
        assertEquals(0, stats[1]);
        assertEquals(0, stats[6]);
        assertEquals(0, stats[7]);
        boolean fast = LogSaver.FAST_DETAIL_LOG;
        if (fast && enabled) assertTrue(stats[8] - before[8] >= n);
        row.put("engine", run.getExecutionPath()).put("fast", fast).put("queuePeak", stats[2]).put("bytesPeak", stats[3])
                .put("drainNs", stats[5] - before[5]).put("writeErrors", stats[6]).put("lost", stats[7])
                .put("unchanged", stats[8] - before[8]);
        if (probe) metrics(row, trace);
        Bench.emit(row);
        logs.clearLog(task.getId());
    }

    // 核验完整根序列、定位字段、动作顺序、延迟针脚以及终止记录。
    private static void validate(Task task, LogSave save, int n) {
        for (int i = 0; i < n + 2; i++) {
            String key = Integer.toString(i + 1);
            LogInfo item = save.getLog(key);
            assertNotNull(key, item);
            assertEquals(key, item.getUid());
            assertFalse(save.isRunning(key));
            assertTrue(item.getChildrenFlags().isEmpty());
            assertNotNull(item.getLog());
            if (i == n + 1) {
                assertTrue(item.getLogObject() instanceof DateTimeLog);
                continue;
            }
            ActionLog action = (ActionLog) item.getLogObject();
            var card = task.getActions().get(i);
            assertEquals(task.getId(), action.getTopTaskId());
            assertEquals(task.getId(), action.getTaskId());
            assertEquals(card.getId(), action.getActionId());
            assertEquals(i + 1, action.getIndex());
            assertTrue(action.isExecute());
            if (card instanceof DelayAction delay) {
                var area = (PinValueArea) action.getValues().get(delay.getDelay().getId());
                assertEquals(0, area.getMin());
                assertEquals(0, area.getMax());
            }
        }
    }

    // 快照包含缩略图，锁计时只含 append 与 finish 获取监视器的等待。
    private static void metrics(JSONObject row, DetailTrace t) throws Exception {
        if (!LogSaver.FAST_DETAIL_LOG) assertTrue(t.records.get() > 0);
        row.put("snapshotNs", t.snapshot.get()).put("thumbNs", t.thumbnail.get())
                .put("serializeNs", t.serialize.get()).put("lockNs", t.lock.get())
                .put("writeNs", t.write.get()).put("notifyNs", t.notifyUi.get())
                .put("records", t.records.get());
    }

    // 以下诊断使用真实取值、写入和分支收尾路径，各夹具单独清理。
    private void fixtures() throws Exception {
        Task task = new Task();
        var run = Bench.context(task);
        run.setDebug(true);
        DetailTrace t = DetailTrace.active = new DetailTrace();
        var add = new NumberAddAction();
        task.addAction(add);
        assertEquals(100, Bench.sum(run, add, 100));
        LogSave save = logs.getLogSave(task.getId());
        assertEquals(100, save.getLogCount());
        for (int i = 1; i <= 100; i++) {
            var a = (ActionLog) save.getLog(String.valueOf(i)).getLogObject();
            assertFalse(a.isExecute());
            assertEquals(add.getId(), a.getActionId());
            var result = (top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble)
                    a.getValues().get(add.getPins().get(2).getId());
            assertEquals(i, result.doubleValue(), 0);
        }
        report("loop", save, t);
        t = DetailTrace.active = new DetailTrace();
        var delay = new DelayAction();
        var list = new PinList(new PinInteger());
        var number = new PinInteger(7);
        list.add(number);
        var values = new Pin(list, 0);
        Bitmap image = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888);
        try {
            image.eraseColor(0xff0055cc);
            var data = new PinImage();
            data.setImage(image);
            var photo = new Pin(data, 0);
            delay.addPins(values, photo);
            task.addAction(delay);
            run.addDebugLog(delay, 1);
            number.setValue(8);
            assertTrue(save.isRunning("1"));
            checkSnapshot(save, values, photo, 7);
            run.addDebugLog(delay, -1);
            number.setValue(9);
            image.eraseColor(0xffff0000);
            checkSnapshot(save, values, photo, 8);
            assertTrue(t.thumbnail.get() > 0);
            report("mutable-image", save, t);
        } finally {
            image.recycle();
        }

        var child = new RuntimeBenchTest.Child();
        TaskRunnable caller = Bench.context(child.parent);
        caller.setDebug(true);
        t = DetailTrace.active = new DetailTrace();
        caller.addDebugLog(child.invoke, 1);
        child.invoke.execute(caller, child.input);
        caller.addDebugLog(child.invoke, -1);
        assertSame(child.parent, caller.getTask());
        assertEquals(17, child.result.getValue(PinInteger.class).intValue());
        var sub = logs.getLogSave(child.parent.getId());
        assertTrue(sub.getLogCount() > 0);
        report("child", sub, t);
        parallel();
    }

    // 修改原集合和原位图后，历史值必须保持在动作入栈和完成时的状态。
    private static void checkSnapshot(LogSave save, Pin values, Pin photo, int expected) {
        var log = (ActionLog) save.getLog("1").getLogObject();
        var frozen = (PinList) log.getValues().get(values.getId());
        assertEquals(expected, ((PinInteger) frozen.get(0)).intValue());
        var thumb = ((PinImage) log.getValues().get(photo.getId())).getImage();
        assertNotNull(thumb);
        assertTrue(thumb.getWidth() <= 100 && thumb.getHeight() <= 100);
        assertTrue(android.graphics.Color.blue(thumb.getPixel(0, 0)) > 150);
    }

    // 每个分支分别挂在并行卡片下，完成后不遗留运行标记。
    private void parallel() throws Exception {
        var app = MainApplication.getInstance();
        assertNull(app.getService());
        var ref = new AtomicReference<top.bogey.touch_tool.service.DetailBranchService>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                ref.set(new top.bogey.touch_tool.service.DetailBranchService()));
        Task task = new Task();
        var action = new ParallelExecuteAction();
        action.getPins().get(2).setValue(new PinInteger(2));
        task.addAction(action);
        for (Pin branch : action.getDynamicPins()) {
            var delay = new DelayAction();
            delay.getDelay().setValue(new PinValueArea(1, 1));
            task.addAction(delay);
            branch.mutualAddLink(task, delay.getInPin());
        }
        var run = Bench.context(task);
        run.setDebug(true);
        DetailTrace t = DetailTrace.active = new DetailTrace();
        try (var service = ref.get()) {
            app.setService(service);
            run.addDebugLog(action, 1);
            action.execute(run, action.getInPin());
        } finally {
            app.setService(null);
        }
        var save = logs.getLogSave(task.getId());
        assertEquals(1, save.getLogCount());
        var children = save.getLog("1").childrenFrom(0);
        assertEquals(2, children.size());
        for (String child : children) assertEquals(1, save.getLog(child).childrenFrom(0).size());
        report("parallel", save, t);
    }

    // 递归验证每个子节点可读，记录诊断次数。
    private static int count(LogSave save, String key) {
        var log = save.getLog(key);
        assertNotNull(key, log);
        assertEquals(key, log.getUid());
        assertFalse(save.isRunning(key));
        int n = 1;
        for (String id : log.childrenFrom(0)) n += count(save, id);
        return n;
    }

    private void report(String name, LogSave save, DetailTrace trace) throws Exception {
        DetailTrace.active = null;
        assertTrue(save.livePath().isEmpty());
        int total = 0;
        for (int i = 1; i <= save.getLogCount(); i++) total += count(save, String.valueOf(i));
        JSONObject row = new JSONObject().put("kind", "fixture").put("case", name)
                .put("logs", save.getLogCount()).put("total", total);
        metrics(row, trace);
        Bench.emit(row);
        logs.clearLog(save.getKey());
    }
}
