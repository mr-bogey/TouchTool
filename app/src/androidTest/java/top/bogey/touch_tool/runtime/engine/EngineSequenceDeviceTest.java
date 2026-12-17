package top.bogey.touch_tool.runtime.engine;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.task.CustomEndAction;
import top.bogey.touch_tool.bean.action.task.CustomStartAction;
import top.bogey.touch_tool.bean.action.task.ExecuteTaskAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCapabilities;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.blueprint.code.TaskCode;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.ui.blueprint.undo.BlueprintUndoManager;
import top.bogey.touch_tool.ui.blueprint.undo.LinkCommand;
import top.bogey.touch_tool.ui.blueprint.undo.PinLinkSnapshot;
import top.bogey.touch_tool.ui.blueprint.undo.PinValueCommand;
import top.bogey.touch_tool.ui.blueprint.undo.TaskCodeApplyCommand;

import static org.junit.Assert.*;

public class EngineSequenceDeviceTest {
    private long handles;
    private boolean enabled;

    @Before public void enable() {
        Bench.require("engine");
        assertTrue(RustCore.capabilities().supports(RustCapabilities.COMPILER | RustCapabilities.VM));
        handles = RustCore.activeHandles();
        EngineOptions.configure(true);
        enabled = true;
    }

    @After public void release() {
        if (!enabled) return;
        EngineOptions.configure(false);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(handles, RustCore.activeHandles());
    }

    private static class Observed extends TaskRunnable {
        int calls, last, logs;
        int limitEvents;
        Observed(Task task) { super(task, (ManualStartAction) task.getActions().get(0)); }
        @Override public void sleep(long ms) {
            calls++;
            last = (int) ms;
            if (calls >= 199999) {
                assertEquals(calls, getProgress());
                assertEquals(calls == 200001, isStopped());
                assertEquals(2 * calls + 1, logs);
                limitEvents++;
            }
        }
        @Override public void addDebugLog(Action action, int option) { logs++; }
    }

    private Observed execute(Task task, int expected) {
        var before = EngineDiagnostics.snapshot();
        Observed run = new Observed(task);
        task.execute(run, run.getStartAction(), success -> assertTrue(success));
        assertEquals(EngineDiagnostics.lastFallback(), before.nativeRuns() + 1, EngineDiagnostics.snapshot().nativeRuns());
        assertEquals(expected, run.calls);
        assertEquals(expected, run.getProgress());
        assertEquals(2 * (expected + 1), run.logs);
        return run;
    }

    // 新版本不可覆盖活动版本。解绑、更新参数、清表和关闭复用都要触发重编。
    @Test public void versionsAndLeases() throws Exception {
        Task task = Bench.chain(3, false);
        DelayAction last = (DelayAction) task.getActions().get(3);
        var before = EngineDiagnostics.snapshot();
        Observed old = new Observed(task);
        try (EngineSession session = EngineSession.open(task, old, old.getStartAction())) {
            last.setPos(10, 20);
            execute(task, 3);
            assertEquals(before.planHits() + 1, EngineDiagnostics.snapshot().planHits());
            last.getDelay().setValue(new PinValueArea(7, 7));
            assertEquals(7, execute(task, 3).last);
            last.getInPin().clearLinks(task);
            execute(task, 2);
            EngineOptions.trim();
            assertEquals(0, EngineDiagnostics.snapshot().cachedBytes());
            assertTrue(session.execute(success -> assertTrue(success)));
            assertEquals(3, old.calls);
            assertEquals(0, old.last);
            execute(task, 2);
        }
        assertEquals(before.compiles() + 4, EngineDiagnostics.snapshot().compiles());
        EngineOptions.configure(true, false, false);
        execute(task, 2);
        assertEquals(0, EngineDiagnostics.snapshot().cachedBytes());
    }

    // 同一存档经历代码应用、修改、恢复后必须分别取得对应版本，不能串用旧常量。
    @Test public void taskCodeRestoresConstants() throws Exception {
        Task task = Bench.chain(2, false);
        String text = TaskCode.dump(task);
        execute(task, 2);
        DelayAction last = (DelayAction) task.getActions().get(2);
        last.getDelay().setValue(new PinValueArea(9, 9));
        TaskCode.apply(task, TaskCode.dump(task));
        assertEquals(9, execute(task, 2).last);
        TaskCode.apply(task, text);
        assertEquals(0, execute(task, 2).last);
        EngineOptions.invalidate(task.getId());
        assertEquals(0, EngineDiagnostics.snapshot().cachedBytes());
        assertEquals(0, execute(task, 2).last);
    }

    @Test public void neverReplayAfterSideEffects() throws Exception {
        Task task = Bench.chain(3, false);
        AtomicInteger starts = new AtomicInteger();
        Observed run = new Observed(task) {
            @Override public void sleep(long ms) {
                super.sleep(ms);
                throw new IllegalStateException("测试异常");
            }
        };
        var error = assertThrows(IllegalStateException.class, () ->
                task.execute(run, run.getStartAction(), success -> starts.incrementAndGet()));
        assertTrue(error.getMessage().contains(task.getActions().get(1).getId()));
        assertEquals(1, starts.get());
        assertEquals(1, run.calls);
    }

    @Test public void wholeTaskFallback() throws Exception {
        Task task = Bench.chain(3, false);
        DelayAction last = (DelayAction) task.getActions().get(3);
        last.getDelay().setValue(new PinValueArea(1, 4));
        var before = EngineDiagnostics.snapshot();
        Observed run = new Observed(task);
        task.execute(run, run.getStartAction(), success -> assertTrue(success));
        assertEquals(before.fallbacks() + 1, EngineDiagnostics.snapshot().fallbacks());
        assertEquals(before.javaRuns() + 1, EngineDiagnostics.snapshot().javaRuns());
        assertEquals(3, run.calls);
        assertTrue(EngineDiagnostics.lastFallback().contains(last.getDelay().getId()));
    }

    // 复用编辑器实际命令，在运行期间改值、断线及整树替换并逐次核对下次执行。
    @Test public void undoRedoChangesVersion() throws Exception {
        Task task = Bench.chain(2, false);
        DelayAction last = (DelayAction) task.getActions().get(2);
        BlueprintUndoManager history = new BlueprintUndoManager();
        Observed old = new Observed(task);
        long before = EngineDiagnostics.snapshot().compiles();
        try (EngineSession session = EngineSession.open(task, old, old.getStartAction())) {
            last.getDelay().setValue(new PinValueArea(7, 7));
            history.record(new PinValueCommand(task, last.getDelay(), new PinValueArea(0, 0), new PinValueArea(7, 7)));
            assertEquals(7, execute(task, 2).last);
            assertTrue(history.undo());
            assertEquals(0, execute(task, 2).last);
            assertTrue(history.redo());
            assertEquals(7, execute(task, 2).last);
            assertEquals(before + 4, EngineDiagnostics.snapshot().compiles());
            var pins = java.util.Collections.singletonList(last.getInPin());
            var links = PinLinkSnapshot.capture(task, pins);
            last.getInPin().clearLinks(task);
            history.record(new LinkCommand(task, links, PinLinkSnapshot.capture(task, pins), "断开"));
            execute(task, 1);
            assertTrue(history.undo());
            assertEquals(7, execute(task, 2).last);
            assertTrue(history.redo());
            execute(task, 1);
            assertTrue(history.undo());
            history.clear();
            String previous = TaskCode.dump(task);
            last.getDelay().setValue(new PinValueArea(9, 9));
            TaskCode.apply(task, TaskCode.dump(task));
            AtomicInteger reloads = new AtomicInteger();
            history.record(new TaskCodeApplyCommand(task, previous, reloads::incrementAndGet));
            assertNotSame(last, task.getActions().get(2));
            assertEquals(9, execute(task, 2).last);
            assertTrue(history.undo());
            assertEquals(7, execute(task, 2).last);
            assertTrue(history.redo());
            assertEquals(9, execute(task, 2).last);
            assertEquals(2, reloads.get());
            assertTrue(session.execute(ok -> assertTrue(ok)));
            assertEquals(2, old.calls);
            assertEquals(0, old.last);
        }
    }

    // 在旧根实例预检完成后修改子任务结构。新旧两个根实例分别按各自的子图执行。
    @Test public void childStructurePerInstance() {
        Task root = new Task(), child = new Task();
        root.addTask(child);
        ManualStartAction start = new ManualStartAction();
        root.addAction(start);
        CustomStartAction first = new CustomStartAction();
        CustomEndAction end = new CustomEndAction();
        child.addAction(first);
        child.addAction(end);
        first.getOutPin().mutualAddLink(child, end.getInPin());
        ExecuteTaskAction call = new ExecuteTaskAction();
        root.addAction(call);
        call.setTask(child);
        call.sync(root, child);
        start.getExecutePin().mutualAddLink(root, call.getPinByUid(first.getOutPin().getUid()));
        Observed old = new Observed(root);
        try (EngineSession session = EngineSession.open(root, old, start)) {
            assertEquals("RUST_FRAMES", old.getExecutionPath());
            DelayAction inserted = new DelayAction();
            inserted.getDelay().setValue(new PinValueArea(11, 11));
            child.addAction(inserted);
            first.getOutPin().clearLinks(child);
            first.getOutPin().mutualAddLink(child, inserted.getInPin());
            inserted.getOutPin().mutualAddLink(child, end.getInPin());
            Observed next = new Observed(root);
            root.execute(next, start, ok -> assertTrue(ok));
            assertEquals("RUST_FRAMES", next.getExecutionPath());
            assertEquals(4, next.getProgress());
            assertEquals(11, next.last);
            assertTrue(session.execute(ok -> assertTrue(ok)));
            assertEquals(3, old.getProgress());
            assertEquals(0, old.calls);
        }
    }

    // 千卡逐条按编号取回动作与延时值。关日志后同一条链仍有执行回调但不交付快照。
    @Test public void longLogAndDisabled() throws Exception {
        Task task = Bench.chain(1000, false);
        for (boolean debug : new boolean[]{false, true, false}) {
            LogSaver.getInstance().clearLog(task.getId());
            AtomicInteger delivered = new AtomicInteger(), callbacks = new AtomicInteger();
            TaskRunnable run = new TaskRunnable(task, (ManualStartAction) task.getActions().get(0)) {
                @Override public synchronized void addLog(LogInfo info, int option) {
                    if (info != null && info.getLogObject() instanceof ActionLog) delivered.incrementAndGet();
                    super.addLog(info, option);
                }
                @Override public void addDebugLog(Action action, int option) {
                    callbacks.incrementAndGet();
                    super.addDebugLog(action, option);
                }
            };
            run.setDebug(debug);
            try {
                run.run();
                assertEquals("RUST_VM", run.getExecutionPath());
                assertEquals(1000, run.getProgress());
                assertEquals(2002, callbacks.get());
                var store = LogSaver.getInstance().getLogSave(task.getId());
                assertTrue(store.livePath().isEmpty());
                assertEquals(debug ? 1002 : 0, store.getLogCount());
                if (!debug) {
                    assertEquals(0, delivered.get());
                    continue;
                }
                for (int i = 1; i <= 1001; i++) {
                    var item = store.getLog(String.valueOf(i));
                    assertEquals(String.valueOf(i), item.getUid());
                    ActionLog log = (ActionLog) item.getLogObject();
                    Action action = task.getActions().get(i - 1);
                    assertEquals(task.getId(), log.getTaskId());
                    assertEquals(action.getId(), log.getActionId());
                    if (action instanceof DelayAction delay) {
                        PinValueArea value = (PinValueArea) log.getValues().get(delay.getDelay().getId());
                        assertEquals(0L, value.packedEndpoints());
                    }
                }
            } finally {
                LogSaver.getInstance().clearLog(task.getId());
            }
        }
    }

    // 50 步固定延时，入口及每张动作均按原始 ID 落日志，最后一条为收尾消息。
    @Test public void detailedLog() throws Exception {
        Task task = Bench.chain(50, false);
        TaskRunnable run = new TaskRunnable(task, (ManualStartAction) task.getActions().get(0));
        run.setDebug(true);
        long before = EngineDiagnostics.snapshot().nativeRuns();
        try {
            run.run();
            assertEquals(before + 1, EngineDiagnostics.snapshot().nativeRuns());
            assertEquals(50, run.getProgress());
            var store = LogSaver.getInstance().getLogSave(task.getId());
            assertEquals(52, store.getLogCount());
            assertTrue(store.livePath().isEmpty());
            int index = 0;
            for (int i = 1; i <= 52; i++) {
                var item = store.getLog(String.valueOf(i));
                assertEquals(String.valueOf(i), item.getUid());
                if (item.getLogObject() instanceof ActionLog log)
                    assertEquals(task.getActions().get(index++).getId(), log.getActionId());
            }
            assertEquals(51, index);
        } finally {
            LogSaver.getInstance().clearLog(task.getId());
        }
    }

    @Test public void pauseResumeAndStop() throws Exception {
        Task task = Bench.chain(3, false);
        ((DelayAction) task.getActions().get(2)).getDelay().setValue(new PinValueArea(30000, 30000));
        CountDownLatch first = new CountDownLatch(1), waiting = new CountDownLatch(1);
        TaskRunnable run = new TaskRunnable(task, (ManualStartAction) task.getActions().get(0)) {
            @Override public void addExecuteProgress(Action action) {
                first.countDown();
                super.addExecuteProgress(action);
            }
            @Override public void sleep(long ms) {
                if (ms > 0) waiting.countDown();
                super.sleep(ms);
            }
        };
        long before = EngineDiagnostics.snapshot().nativeRuns();
        run.forcePause();
        Thread worker = new Thread(run);
        worker.start();
        try {
            assertTrue(first.await(5, TimeUnit.SECONDS));
            assertFalse(waiting.await(150, TimeUnit.MILLISECONDS));
            run.forceResume();
            assertTrue(waiting.await(5, TimeUnit.SECONDS));
            run.stop();
            worker.join(3000);
            assertFalse(worker.isAlive());
            assertTrue(run.isFinished());
            assertEquals(2, run.getProgress());
            assertEquals(before + 1, EngineDiagnostics.snapshot().nativeRuns());
        } finally {
            run.stop();
            worker.interrupt();
            worker.join(3000);
        }
    }

    @Test public void longChainAndLimit() throws Exception {
        for (int n : new int[]{1000, 3000, 10000}) {
            execute(Bench.chain(n, false), n);
            EngineOptions.trim();
        }
        Task loop = Bench.chain(1, false);
        DelayAction first = (DelayAction) loop.getActions().get(1);
        first.getOutPin().getLinks().put(first.getInPin().getId(), first.getId());
        Observed capped = execute(loop, 200001);
        assertTrue(capped.isStopped());
        assertEquals(3, capped.limitEvents);
    }
}
