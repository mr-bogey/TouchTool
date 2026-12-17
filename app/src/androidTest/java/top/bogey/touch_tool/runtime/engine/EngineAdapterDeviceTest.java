package top.bogey.touch_tool.runtime.engine;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import top.bogey.touch_tool.bean.action.app.MoveAppDisplayAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.adapter.ActionAdapters;
import top.bogey.touch_tool.runtime.nativecore.RustCompiler;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.runtime.nativecore.RustError;
import top.bogey.touch_tool.runtime.nativecore.RustVm;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

public class EngineAdapterDeviceTest {
    @Before public void enable() {
        Bench.require("engine");
        EngineOptions.configure(true);
    }

    @After public void release() { EngineOptions.configure(false); }

    // 所有业务卡均按真实模板编译并收到正确请求。测试不调用设备、文件、网络或通知服务。
    @Test public void registeredRequests() throws Exception {
        long handles = RustCore.activeHandles();
        for (ActionAdapters adapter : ActionAdapters.values()) {
            Task task = Bench.chain(0, false);
            ManualStartAction entry = (ManualStartAction) task.getActions().get(0);
            ExecuteAction action = (ExecuteAction) adapter.implementation.getConstructor().newInstance();
            task.addAction(action);
            entry.getExecutePin().mutualAddLink(task, action.getInPin());
            assertEquals(adapter.name(), adapter.pins, action.getPins().size());
            assertEquals(adapter, ActionAdapters.find(action));
            assertTrue(DelayGraph.inspect(task, entry.getId()).adapters());
            try (var plan = RustCompiler.compile(TaskSnapshot.capture(task).payload());
                 var run = RustVm.start(plan, 0)) {
                var event = RustVm.advance(run, 32);
                assertEquals(RustVm.REQUEST, event.status());
                assertEquals(1, event.action());
                assertEquals(1, event.steps());
                assertEquals(entry.getPins().size(), event.value());
                RustVm.resume(run, event.steps(), -1);
                assertEquals(RustVm.END, RustVm.advance(run, 32).status());
            }
        }
        assertEquals(handles, RustCore.activeHandles());
    }

    // 循环连续两次停在同个等待点。旧步号即使动作和下一出口相同，也不能恢复第二次等待。
    @Test public void staleWaitOnSameAction() throws Exception {
        Task task = Bench.chain(1, false);
        DelayAction delay = (DelayAction) task.getActions().get(1);
        delay.getDelay().setValue(new PinValueArea(5, 5));
        delay.getOutPin().getLinks().put(delay.getInPin().getId(), delay.getId());
        try (var plan = RustCompiler.compile(TaskSnapshot.capture(task).payload());
             var run = RustVm.start(plan, 0)) {
            var first = RustVm.advance(run, 8);
            assertEquals(RustVm.WAIT, first.status());
            RustVm.resume(run, first.steps(), 1);
            var second = RustVm.advance(run, 8);
            assertEquals(first.steps() + 1, second.steps());
            assertThrows(RustError.class, () -> RustVm.resume(run, first.steps(), 1));
            RustVm.resume(run, second.steps(), 1);
            assertEquals(second.steps() + 1, RustVm.advance(run, 8).steps());
        }
    }

    // 使用调用替身，验证主出口、失败出口和异常路径，禁止真的移动应用。
    @Test public void alternateAndNoReplay() throws Exception {
        Task task = Bench.chain(0, false);
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        MoveAppDisplayAction move = new MoveAppDisplayAction();
        task.addAction(move);
        start.getExecutePin().mutualAddLink(task, move.getInPin());
        for (int i = 0; i < 2; i++) {
            DelayAction delay = new DelayAction();
            delay.getDelay().setValue(new PinValueArea(i, i));
            task.addAction(delay);
            move.getPins().get(i == 0 ? 1 : 5).mutualAddLink(task, delay.getInPin());
        }
        for (int code = 0; code <= 2; code++) {
            Probe run = new Probe(task, start, code);
            long before = EngineDiagnostics.snapshot().nativeRuns();
            if (code == 2) {
                assertThrows(IllegalStateException.class, () -> task.execute(run, start, success -> {}));
                assertEquals(-1, run.wait);
            } else {
                task.execute(run, start, success -> assertTrue(success));
                assertEquals(code, run.wait);
                assertEquals(2, run.getProgress());
            }
            assertEquals(EngineDiagnostics.lastFallback(), before + 1, EngineDiagnostics.snapshot().nativeRuns());
            assertEquals(1, run.calls);
        }
    }

    private static class Probe extends TaskRunnable {
        private final int code;
        private int wait = -1;
        private int calls;

        Probe(Task task, ManualStartAction entry, int code) {
            super(task, entry);
            this.code = code;
        }
        @Override public boolean moveAppToMainDisplay(String name, boolean park) { return move(); }
        @Override public boolean moveAppToVirtualDisplay(String name) { return move(); }
        @Override public void addLog(String text) { }
        @Override public void sleep(long ms) { wait = (int) ms; }

        private boolean move() {
            calls++;
            if (code == 2) throw new IllegalStateException("模拟系统调用异常");
            return code == 0;
        }
    }
}
