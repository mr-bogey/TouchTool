package top.bogey.touch_tool.perf;

import static org.junit.Assert.*;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.bool.BooleanAndAction;
import top.bogey.touch_tool.bean.action.list.ListAppendAction;
import top.bogey.touch_tool.bean.action.logic.ChoiceExecuteAction;
import top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction;
import top.bogey.touch_tool.bean.action.logic.RandomExecuteAction;
import top.bogey.touch_tool.bean.action.logic.SequenceExecuteAction;
import top.bogey.touch_tool.bean.action.logic.SwitchAction;
import top.bogey.touch_tool.bean.action.map.MapAppendAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.number.NumberMulAction;
import top.bogey.touch_tool.bean.action.parent.DynamicPinsAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.string.StringAppendAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinAdd;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.save.variable.VariableSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.RuntimeBindings;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;
import top.bogey.touch_tool.ui.blueprint.code.TaskCode;
import top.bogey.touch_tool.ui.blueprint.undo.BlueprintUndoManager;
import top.bogey.touch_tool.ui.blueprint.undo.PinReorderCommand;

/** 运行帧与可编辑模型之间的缓存边界。 */
public class RuntimeBindingsDeviceTest {
    private final boolean cache = RuntimeBindings.DYNAMIC_INPUT_CACHE;
    private final boolean index = RuntimeBindings.JAVA_RUNTIME_INDEX;

    @Before public void enable() {
        RuntimeBindings.DYNAMIC_INPUT_CACHE = RuntimeBindings.JAVA_RUNTIME_INDEX = true;
    }

    @After public void restore() {
        RuntimeBindings.DYNAMIC_INPUT_CACHE = cache;
        RuntimeBindings.JAVA_RUNTIME_INDEX = index;
    }

    // 逐针比较对象身份，尤其是结果针脚两侧的固定输入和动态输入。
    private static <T extends Action & DynamicPinsAction> void verify(T card) {
        TaskRunnable run = Bench.context(new Task());
        List<Pin> expected = card.getDynamicPins(), actual = run.inputPins(card);
        assertSame(actual, run.inputPins(card));
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < actual.size(); i++) {
            assertSame(expected.get(i), actual.get(i));
            assertFalse(actual.get(i).getValue() instanceof PinAdd);
        }
        assertNotSame(actual, Bench.context(new Task()).inputPins(card));
        run.pushStack(new Task(), new ManualStartAction());
        assertNotSame(actual, run.inputPins(card));
        run.popStack();
        assertSame(actual, run.inputPins(card));
        RuntimeBindings.DYNAMIC_INPUT_CACHE = false;
        assertNotSame(actual, run.inputPins(card));
        RuntimeBindings.DYNAMIC_INPUT_CACHE = true;
    }

    @Test public void dynamicFamiliesUseTheirOwnBoundaries() {
        verify(RuntimeIndexBenchTest.addition());
        verify(new NumberMulAction());
        verify(new StringAppendAction());
        verify(new BooleanAndAction());
        verify(new SequenceExecuteAction());
        verify(new ParallelExecuteAction());
        verify(new ChoiceExecuteAction());
        verify(new RandomExecuteAction());
        verify(new SwitchAction());
        verify(new ListAppendAction());
        verify(new MapAppendAction());
    }

    private static String text(TaskRunnable run, StringAppendAction card) {
        return card.<PinString>getPinValue(run, card.getPins().get(2)).getValue();
    }

    @Test public void reorderAndUndoAcrossResult() throws Exception {
        Task task = new Task();
        StringAppendAction card = new StringAppendAction();
        task.addAction(card);
        TaskRunnable run = Bench.context(task);
        card.getPins().get(0).setValue(new PinString("甲"));
        card.getPins().get(1).setValue(new PinString("乙"));
        assertEquals("甲乙", text(run, card));
        Pin last = new Pin(new PinString("丁"), 0, false, true);
        card.addPin(3, new Pin(new PinString("丙"), 0, false, true));
        card.addPin(4, last);
        assertEquals("甲乙丙丁", text(run, card));
        var activity = Bench.foreground(false);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            CardLayoutView layout = new CardLayoutView(activity, null) {
                @Override public Task getTask() { return task; }
                @Override public void rebuildCardView(Action action) { }
            };
            BlueprintUndoManager history = new BlueprintUndoManager();
            List<Pin> before = new ArrayList<>(card.getPins()), after = new ArrayList<>(before);
            Collections.swap(after, 3, 4);
            card.reorderPins(after);
            history.record(new PinReorderCommand(layout, task, card, before, after));
            assertEquals("甲乙丁丙", text(run, card));
            assertTrue(history.undo());
            assertEquals("甲乙丙丁", text(run, card));
            assertTrue(history.redo());
            assertEquals("甲乙丁丙", text(run, card));
        });
        card.removePin(last);
        assertEquals("甲乙丙", text(run, card));
        TaskCode.apply(task, TaskCode.dump(task));
        StringAppendAction replaced = (StringAppendAction) task.getAction(card.getId());
        assertNotSame(card, replaced);
        assertNotSame(run.inputPins(card), run.inputPins(replaced));
        assertEquals("甲乙丙", text(run, replaced));
    }

    @Test public void indicesFollowChangesAndFirstDuplicateUid() {
        NumberAddAction card = RuntimeIndexBenchTest.addition();
        Pin a = card.getPins().get(3), b = card.getPins().get(4);
        String old = a.getId();
        assertSame(a, card.getPinById(old));
        a.setId("updated");
        assertNull(card.getPinById(old));
        assertSame(a, card.getPinById("updated"));
        a.setUid("same");
        b.setUid("same");
        assertSame(a, card.getPinByUid("same"));
        List<Pin> order = new ArrayList<>(card.getPins());
        Collections.swap(order, 3, 4);
        card.reorderPins(order);
        assertSame(b, card.getPinByUid("same"));
        card.removePin(b);
        for (boolean enabled : new boolean[]{false, true}) {
            RuntimeBindings.JAVA_RUNTIME_INDEX = enabled;
            assertSame(a, card.getPinByUid("same"));
            assertNull(card.getPinById(b.getId()));
            assertNull(card.getPinByUid("missing"));
        }
    }

    @Test public void linksAreResolvedAgainWithoutCachingValues() {
        Task task = new Task();
        NumberAddAction left = new NumberAddAction(), right = new NumberAddAction();
        task.addAction(left);
        task.addAction(right);
        Pin input = left.getPins().get(0), result = right.getPins().get(2);
        result.setId("b");
        Pin other = right.getPins().get(1);
        other.setId("a");
        TaskRunnable run = Bench.context(task);
        input.directAddLink(result);
        assertSame(result, run.resolveLink(input));
        for (int i = 1; i <= 3; i++) {
            right.getPins().get(0).setValue(new PinDouble(i));
            assertEquals(i, left.<PinDouble>getPinValue(run, input).intValue());
        }
        input.getLinks().put("0", "unknown");
        input.getLinks().put("1", right.getId());
        input.getLinks().put("a", right.getId());
        for (boolean enabled : new boolean[]{false, true}) {
            RuntimeBindings.JAVA_RUNTIME_INDEX = enabled;
            assertSame(other, run.resolveLink(input));
        }
        input.getLinks().clear();
        input.setValue(new PinInteger(9));
        assertNull(run.resolveLink(input));
        assertEquals(9, left.<PinDouble>getPinValue(run, left.getPins().get(2)).intValue());
        input.directAddLink(result);
        assertSame(result, run.resolveLink(input));
        right.removePin(result);
        assertNull(run.resolveLink(input));
        Pin replacement = new Pin(new PinDouble(4), true);
        replacement.setId("b");
        right.addPin(2, replacement);
        assertSame(replacement, run.resolveLink(input));
        task.removeAction(right.getId());
        assertNull(run.resolveLink(input));
    }

    // 只在基准包内临时创建一个全局变量，验证同 ID 的遮蔽与删除。
    @Test public void localParentAndGlobalLookup() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getPackageName().equals("top.bogey.touch_tool.r0"));
        VariableSaver store = VariableSaver.getInstance();
        Variable root = new Variable(new PinInteger(3));
        String id = root.getId();
        Task parent = new Task(), child = new Task();
        parent.addTask(child);
        for (int i = 0; i < 20; i++) {
            parent.addVariable(new Variable(new PinInteger(i)));
            child.addVariable(new Variable(new PinInteger(i)));
        }
        GetVariableAction get = new GetVariableAction(root);
        TaskRunnable run = Bench.context(child);
        try {
            store.saveVar(root);
            for (boolean enabled : new boolean[]{false, true}) {
                RuntimeBindings.JAVA_RUNTIME_INDEX = enabled;
                for (int expected : new int[]{3, 2, 1, 2, 3}) {
                    if (expected == 3) parent.removeVariable(id);
                    if (expected == 2) {
                        child.removeVariable(id);
                        Variable middle = new Variable(new PinInteger(2));
                        middle.setId(id);
                        parent.addVariable(middle);
                    }
                    if (expected == 1) {
                        Variable local = new Variable(new PinInteger(1));
                        local.setId(id);
                        child.addVariable(local);
                    }
                    assertEquals(expected, get.<PinInteger>getPinValue(run, get.getPins().get(0)).intValue());
                }
            }
        } finally {
            store.removeVar(id);
        }
    }

    @Test public void separateCopiesWithSameIdsRunConcurrently() throws Exception {
        Task task = new Task();
        NumberAddAction original = RuntimeIndexBenchTest.addition();
        task.addAction(original);
        var pool = Executors.newFixedThreadPool(8);
        List<Future<List<Pin>>> jobs = new ArrayList<>();
        try {
            for (int i = 0; i < 8; i++) {
                int extra = i;
                Task copy = task.copy();
                jobs.add(pool.submit(() -> {
                    TaskRunnable run = Bench.context(copy);
                    NumberAddAction card = (NumberAddAction) copy.getAction(original.getId());
                    run.inputPins(card).get(0).setValue(new PinDouble(extra + 1));
                    for (int j = 0; j < 1000; j++)
                        assertEquals(5050 + extra, card.<PinDouble>getPinValue(run, card.getPins().get(2)).intValue());
                    return run.inputPins(card);
                }));
            }
            List<Pin> previous = original.getDynamicPins();
            for (Future<List<Pin>> job : jobs) {
                List<Pin> pins = job.get(20, TimeUnit.SECONDS);
                assertNotSame(previous.get(0), pins.get(0));
                previous = pins;
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test public void pauseWithoutListenersStillBlocks() throws Exception {
        TaskRunnable run = Bench.context(new Task());
        NumberAddAction card = new NumberAddAction();
        var pool = Executors.newSingleThreadExecutor();
        CountDownLatch entered = new CountDownLatch(1);
        try {
            run.forcePause();
            Future<?> future = pool.submit(() -> {
                entered.countDown();
                run.addCalculateProgress(card);
            });
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            try {
                future.get(150, TimeUnit.MILLISECONDS);
                fail("无监听器时也应响应暂停");
            } catch (TimeoutException expected) {
                run.forceResume();
            }
            future.get(2, TimeUnit.SECONDS);
        } finally {
            run.forceResume();
            pool.shutdownNow();
        }
    }

    @Test public void nestedCalculationLogAndListenerStayInOrder() {
        for (boolean enabled : new boolean[]{false, true}) {
            RuntimeBindings.JAVA_RUNTIME_INDEX = RuntimeBindings.DYNAMIC_INPUT_CACHE = enabled;
            Task task = new Task();
            NumberAddAction outer = new NumberAddAction(), inner = new NumberAddAction();
            task.addAction(outer);
            task.addAction(inner);
            outer.getPins().get(0).mutualAddLink(task, inner.getPins().get(2));
            TaskRunnable run = Bench.context(task);
            run.setDebug(true);
            List<Action> events = new ArrayList<>();
            run.addListener(new ITaskListener() {
                @Override public void onCalculate(TaskRunnable r, Action action) { events.add(action); }
            });
            try {
                run.addDebugLog(outer, 1);
                outer.getPinValue(run, outer.getPins().get(2));
                run.addDebugLog(outer, -1);
                assertEquals(List.of(inner, outer), events);
                var logs = LogSaver.getInstance().getLogSave(task.getId());
                assertTrue(logs.livePath().isEmpty());
                assertEquals(1, logs.getLogCount());
                var children = logs.getLog("1").childrenFrom(0);
                assertEquals(2, children.size());
                assertNotEquals(children.get(0), children.get(1));
                for (String child : children) assertNotNull(logs.getLog(child));
            } finally {
                LogSaver.getInstance().clearLog(task.getId());
            }
        }
    }

    @Test public void listenerOrderCountsAndStopLimit() throws Exception {
        for (boolean enabled : new boolean[]{false, true}) {
            RuntimeBindings.JAVA_RUNTIME_INDEX = RuntimeBindings.DYNAMIC_INPUT_CACHE = enabled;
            Task task = Bench.chain(50, false);
            TaskRunnable run = new TaskRunnable(task, (ManualStartAction) task.getActions().get(0));
            run.setDebug(false);
            List<Integer> events = new ArrayList<>();
            run.addListener(new ITaskListener() {
                @Override public void onStart(TaskRunnable r) { events.add(0); }
                @Override public void onExecute(TaskRunnable r, Action a, int progress) { events.add(progress); }
                @Override public void onFinish(TaskRunnable r) { events.add(51); }
            });
            run.run();
            assertEquals(52, events.size());
            for (int i = 0; i <= 51; i++) assertEquals(i, (int) events.get(i));
            assertFalse(run.isStopped());
            TaskRunnable loop = Bench.context(new Task());
            Action action = new NumberAddAction();
            for (int step = 0; step < 200000; step++) loop.addExecuteProgress(action);
            assertFalse(loop.isStopped());
            loop.addExecuteProgress(action);
            assertTrue(loop.isStopped());
            assertEquals(200001, loop.getProgress());
        }
    }
}
