package top.bogey.touch_tool.runtime.engine;

import android.os.Handler;
import android.os.Looper;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.save.variable.VariableSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

public class EngineScopeDeviceTest {
    @Before public void enable() {
        Bench.require("engine");
        EngineOptions.configure(true);
    }

    @After public void release() { EngineOptions.configure(false); }

    // 在隔离包中只触碰测试临时创建的全局变量，覆盖内存写回和独立读档。
    @Test public void globalWriteAndShadowing() throws Exception {
        Variable global = new Variable(new PinInteger(10));
        String id = global.getId();
        VariableSaver saver = VariableSaver.getInstance();
        assertNull(saver.getVar(id));
        try {
            saver.saveVar(global);
            Task task = Bench.chain(0, false);
            ManualStartAction entry = (ManualStartAction) task.getActions().get(0);
            SetVariableAction write = new SetVariableAction(global);
            task.addAction(write);
            entry.getExecutePin().mutualAddLink(task, write.getInPin());
            write.getPinByUid(id).setValue(new PinInteger(17));
            write.getPins().get(3).setValue(new PinBoolean(true));
            var before = EngineDiagnostics.snapshot();
            task.execute(new TaskRunnable(task, entry), entry, success -> assertTrue(success));
            assertEquals(before.javaRuns() + 1, EngineDiagnostics.snapshot().javaRuns());
            assertEquals(17, ((PinInteger) saver.getVar(id).getSaveValue()).intValue());
            assertEquals(17, ((PinInteger) saver.getOriginVar(id).getSaveValue()).intValue());
            Variable parent = new Variable(new PinInteger(23));
            parent.setId(id);
            task.addVariable(parent);
            Task child = new Task();
            task.addTask(child);
            assertSame(parent, child.upFindVariable(id));
            Variable local = new Variable(new PinInteger(42));
            local.setId(id);
            child.addVariable(local);
            assertSame(local, child.upFindVariable(id));
            assertSame(parent, task.upFindVariable(id));
            assertNotNull(TaskSnapshot.capture(task));
            write.getPins().get(3).setValue(new PinBoolean(false));
            write.getPinByUid(id).setValue(new PinInteger(51));
            TaskRunnable run = new TaskRunnable(task, entry);
            task.execute(run, entry, success -> assertTrue(success));
            assertEquals(51, ((PinInteger) run.getTask().getVariable(id).getSaveValue()).intValue());
            assertEquals(23, ((PinInteger) parent.getSaveValue()).intValue());
            assertEquals(17, ((PinInteger) saver.getVar(id).getSaveValue()).intValue());
        } finally {
            saver.removeVar(id);
        }
        assertNull(saver.getVar(id));
    }

    // 一万轮真实 SET、GET 和镜像写入。全局路径必须在首次动作前回退，内存值不会隐式持久化。
    @Test public void repeatedLocalAndGlobalReads() throws Exception {
        VariableSaver saver = VariableSaver.getInstance();
        Variable global = new Variable(new PinInteger(-1));
        String id = global.getId();
        assertNull(saver.getVar(id));
        int n = 10000;
        try {
            saver.saveVar(global);
            for (boolean external : new boolean[]{false, true}) {
                Task task = EngineComputePerfDeviceTest.readWrites(n, external ? global : null);
                ManualStartAction entry = (ManualStartAction) task.getActions().get(0);
                for (boolean rust : new boolean[]{false, true}) {
                    EngineOptions.configure(rust);
                    global.setSaveValue(new PinInteger(-1));
                    int[] reads = {0};
                    TaskRunnable run = new TaskRunnable(task, entry) {
                        @Override public void addCalculateProgress(Action action) {
                            if (action instanceof GetVariableAction)
                                assertEquals(++reads[0], action.getPins().get(0).getValue(PinInteger.class).intValue());
                            super.addCalculateProgress(action);
                        }
                    };
                    run.setDebug(false);
                    task.execute(run, entry, ok -> assertTrue(ok));
                    String expected = rust ? (external ? "JAVA_FALLBACK" : "RUST_COMPUTE") : "JAVA";
                    assertEquals(run.getExecutionFallback(), expected, run.getExecutionPath());
                    assertEquals(n * 2 + 1, run.getProgress());
                    assertEquals(n, reads[0]);
                    CountDownLatch drained = new CountDownLatch(1);
                    assertTrue(new Handler(Looper.getMainLooper()).post(drained::countDown));
                    assertTrue(drained.await(10, TimeUnit.SECONDS));
                    for (Variable variable : run.getTask().getVariables())
                        assertEquals(n, ((PinInteger) variable.getSaveValue()).intValue());
                    assertEquals(external ? n : -1, ((PinInteger) saver.getVar(id).getSaveValue()).intValue());
                    assertEquals(-1, ((PinInteger) saver.getOriginVar(id).getSaveValue()).intValue());
                    assertEquals(-2, ((PinInteger) task.getVariables().get(external ? 0 : 1).getSaveValue()).intValue());
                }
            }
        } finally {
            saver.removeVar(id);
        }
        assertNull(saver.getVar(id));
    }

    // Java 集合引用在单次调用中共享，跨运行按 Task.copy 的现行语义隔离。
    @Test public void collectionAliases() throws Exception {
        Task task = Bench.chain(1, false);
        ManualStartAction entry = (ManualStartAction) task.getActions().get(0);
        Variable list = new Variable(new PinList(new PinInteger()));
        Variable map = new Variable(new PinMap(new PinString(), new PinInteger()));
        task.addVariable(list);
        task.addVariable(map);
        GetVariableAction readList = new GetVariableAction(list);
        GetVariableAction readMap = new GetVariableAction(map);
        task.addAction(readList);
        task.addAction(readMap);
        for (int round = 0; round < 2; round++) {
            TaskRunnable run = new TaskRunnable(task, entry);
            task.execute(run, entry, success -> assertTrue(success));
            Task copy = run.getTask();
            var a = copy.getAction(readList.getId());
            var b = copy.getAction(readMap.getId());
            PinList values = a.getPinValue(run, a.getPins().get(0));
            PinMap entries = b.getPinValue(run, b.getPins().get(0));
            assertSame(copy.getVariable(list.getId()).getSaveValue(), values);
            assertSame(copy.getVariable(map.getId()).getSaveValue(), entries);
            assertEquals(0, values.size());
            assertEquals(0, entries.size());
            values.add(new PinInteger(1));
            entries.put(new PinString("k"), new PinInteger(2));
            assertEquals(1, values.size());
            assertEquals(1, entries.size());
        }
        assertEquals(0, ((PinList) list.getSaveValue()).size());
        assertEquals(0, ((PinMap) map.getSaveValue()).size());
    }
}
