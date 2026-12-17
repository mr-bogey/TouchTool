package top.bogey.touch_tool.runtime.engine;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.bool.BooleanAndAction;
import top.bogey.touch_tool.bean.action.bool.BooleanNotAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.number.NumberGreaterAction;
import top.bogey.touch_tool.bean.action.number.NumberToIntegerAction;
import top.bogey.touch_tool.bean.action.number.NumberRandomAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.system.GetTimeAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinLong;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 在正式运行器中对照 Rust 帧和 Java 动作。未迁移的集合按整任务回退验证。 */
public class EngineLeavesDeviceTest {
    private long handles;
    private boolean enabled;

    @Before public void setup() {
        Bench.require("engine");
        handles = RustCore.activeHandles();
        enabled = true;
    }

    @After public void teardown() {
        if (!enabled) return;
        EngineOptions.configure(false);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(handles, RustCore.activeHandles());
    }

    // 条件两侧各挂一个独立尾动作，按原 ID 对照实际执行出口、调用次数和操作数顺序。
    private static final class Branch {
        final Task task = new Task();
        final ManualStartAction start = new ManualStartAction();
        final IfConditionAction branch = new IfConditionAction();
        final DelayAction yes = new DelayAction(), no = new DelayAction();
        final NumberGreaterAction compare = new NumberGreaterAction();

        Branch() {
            yes.getDelay().setValue(new PinValueArea(0, 0));
            no.getDelay().setValue(new PinValueArea(0, 0));
            for (Action action : List.of(start, branch, yes, no, compare)) task.addAction(action);
            start.getExecutePin().mutualAddLink(task, branch.getInPin());
            branch.getOutPin().mutualAddLink(task, yes.getInPin());
            branch.getPins().get(3).mutualAddLink(task, no.getInPin());
        }

        void verify(boolean expected, List<String> reads) {
            for (boolean nativePath : new boolean[]{false, true}) {
                EngineOptions.configure(nativePath);
                List<String> commands = new ArrayList<>(), values = new ArrayList<>();
                TaskRunnable run = new TaskRunnable(task, start);
                run.setDebug(false);
                run.addListener(new ITaskListener() {
                    @Override public void onExecute(TaskRunnable r, Action action, int progress) {
                        commands.add(action.getId());
                    }

                    @Override public void onCalculate(TaskRunnable r, Action action) {
                        values.add(action.getId());
                        if (action instanceof NumberAddAction plus) {
                            List<Pin> original = ((NumberAddAction) task.getAction(plus.getId())).getDynamicPins();
                            List<Pin> actual = r.inputPins(plus);
                            assertEquals(original.size(), actual.size());
                            for (int i = 0; i < original.size(); i++)
                                assertEquals(original.get(i).getId(), actual.get(i).getId());
                        } else if (action instanceof NumberRandomAction) {
                            double value = action.getPins().get(2).getValue(PinDouble.class).doubleValue();
                            assertTrue(value >= 0.0 && value <= 1.0);
                        } else if (action instanceof GetTimeAction) {
                            assertTrue(action.getPins().get(4).getValue(PinLong.class).longValue() > 1);
                        }
                    }
                });
                task.execute(run, start, ok -> assertTrue(ok));
                assertEquals(EngineDiagnostics.lastFallback(), nativePath ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
                assertEquals(2, run.getProgress());
                assertEquals(List.of(branch.getId(), (expected ? yes : no).getId()), commands);
                assertEquals(reads, values);
            }
        }
    }

    // NUMBER_GREATER 包含六种比较模式。三类相对值以及双精度带符号零分别与 Java 比较。
    @Test public void comparisonModes() {
        Branch b = new Branch();
        var pins = b.compare.getPins();
        pins.get(3).mutualAddLink(b.task, b.branch.getPins().get(2));
        for (double[] pair : new double[][]{{-5.5, 2}, {2, -5.5}, {2, 2}, {-0.0, 0.0}}) {
            pins.get(0).setValue(new PinDouble(pair[0]));
            pins.get(1).setValue(new PinDouble(pair[1]));
            int c = Double.compare(pair[0], pair[1]);
            boolean[] expected = {c > 0, c < 0, c == 0, c >= 0, c <= 0, c != 0};
            for (int i = 0; i < expected.length; i++) {
                pins.get(2).getValue(PinSingleSelect.class).setIndex(i);
                assertEquals(i, pins.get(2).getValue(PinSingleSelect.class).getIndex());
                b.verify(expected[i], List.of(b.compare.getId()));
            }
        }
    }

    // 三种取整模式对照 Java 的 long 窄化及浮点饱和边界，数值相等才进入真分支。
    @Test public void roundingAndNarrowing() {
        Branch b = new Branch();
        NumberToIntegerAction convert = new NumberToIntegerAction();
        b.task.addAction(convert);
        convert.getPins().get(2).mutualAddLink(b.task, b.compare.getPins().get(0));
        b.compare.getPins().get(2).getValue(PinSingleSelect.class).setIndex(2);
        b.compare.getPins().get(3).mutualAddLink(b.task, b.branch.getPins().get(2));
        for (double v : new double[]{-2.5, 2.5, -2.25, 2147483648.25, -2147483650.5}) {
            convert.getPins().get(0).setValue(new PinDouble(v));
            int[] expected = {(int) Math.round(v), (int) Math.ceil(v), (int) Math.floor(v)};
            for (int i = 0; i < expected.length; i++) {
                convert.getPins().get(1).getValue(PinSingleSelect.class).setIndex(i);
                b.compare.getPins().get(1).setValue(new PinDouble(expected[i]));
                b.verify(true, List.of(convert.getId(), b.compare.getId()));
            }
        }
    }

    // T05 的三档真实动态输入在末尾插入、反序后分别检查计算输入顺序及 1 至 n 的和。
    @Test public void dynamicInputs() {
        for (int n : new int[]{10, 50, 100}) {
            Branch b = new Branch();
            NumberAddAction plus = new NumberAddAction();
            b.task.addAction(plus);
            for (int i = 2; i < n; i++) plus.addPin(plus.getPins().size() - 1, new Pin(new PinDouble(), 0, false, true));
            List<Pin> inputs = plus.getDynamicPins();
            assertEquals(n, inputs.size());
            for (int i = 0; i < n; i++) inputs.get(i).setValue(new PinDouble(i + 1));
            plus.getPins().get(2).mutualAddLink(b.task, b.compare.getPins().get(0));
            b.compare.getPins().get(1).setValue(new PinDouble(n * (n + 1) / 2.0));
            b.compare.getPins().get(2).getValue(PinSingleSelect.class).setIndex(2);
            b.compare.getPins().get(3).mutualAddLink(b.task, b.branch.getPins().get(2));
            b.verify(true, List.of(plus.getId(), b.compare.getId()));
            var order = new ArrayList<>(plus.getPins());
            java.util.Collections.reverse(order.subList(3, order.size() - 1));
            plus.reorderPins(order);
            assertSame(inputs.get(inputs.size() - 1), plus.getDynamicPins().get(2));
            b.verify(true, List.of(plus.getId(), b.compare.getId()));
        }
    }

    // 随机值始终小于实时时间戳。第二个条件只有被需要时才读随机和时间，各一次。
    @Test public void dynamicClockAndRandom() {
        Branch b = new Branch();
        NumberRandomAction random = new NumberRandomAction();
        GetTimeAction time = new GetTimeAction();
        BooleanAndAction gate = new BooleanAndAction();
        BooleanNotAction negate = new BooleanNotAction();
        for (Action action : List.of(random, time, gate, negate)) b.task.addAction(action);
        random.getPins().get(2).mutualAddLink(b.task, b.compare.getPins().get(0));
        time.getPins().get(4).mutualAddLink(b.task, b.compare.getPins().get(1));
        b.compare.getPins().get(3).mutualAddLink(b.task, negate.getPins().get(0));
        negate.getPins().get(1).mutualAddLink(b.task, gate.getPins().get(1));
        gate.getPins().get(5).mutualAddLink(b.task, b.branch.getPins().get(2));
        for (boolean or : new boolean[]{false, true}) {
            gate.getPins().get(3).getValue(PinSingleSelect.class).setIndex(or ? 1 : 0);
            for (boolean first : new boolean[]{true, false}) {
                gate.getPins().get(0).setValue(new PinBoolean(first));
                for (boolean shortCircuit : new boolean[]{false, true}) {
                    gate.getPins().get(4).setValue(new PinBoolean(shortCircuit));
                    b.verify(or || first, shortCircuit && first == or ? List.of(gate.getId())
                            : List.of(random.getId(), time.getId(), b.compare.getId(), negate.getId(), gate.getId()));
                }
            }
        }
    }

    // T06 的集合由 Java 管理。两个变量的读取结果在同一实例中引用同一批成员，重启后恢复原始空集合。
    @Test public void aliasAndFallback() throws Exception {
        Task task = Bench.chain(1, false);
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        Variable list = new Variable(new PinList(new PinInteger()));
        Variable map = new Variable(new PinMap(new PinInteger(), new PinInteger()));
        task.addVariable(list);
        task.addVariable(map);
        GetVariableAction readList = new GetVariableAction(list), readMap = new GetVariableAction(map);
        task.addAction(readList);
        task.addAction(readMap);
        for (int n : new int[]{1000, 10000}) {
            for (boolean enabled : new boolean[]{false, true}) {
                EngineOptions.configure(enabled);
                var before = EngineDiagnostics.snapshot();
                TaskRunnable run = new TaskRunnable(task, start);
                run.setDebug(false);
                task.execute(run, start, ok -> assertTrue(ok));
                assertEquals(enabled ? "JAVA_FALLBACK" : "JAVA", run.getExecutionPath());
                assertEquals(1, run.getProgress());
                assertEquals(before.nativeRuns(), EngineDiagnostics.snapshot().nativeRuns());
                assertEquals(before.fallbacks() + (enabled ? 1 : 0), EngineDiagnostics.snapshot().fallbacks());
                Task copy = run.getTask();
                Action a = copy.getAction(readList.getId()), b = copy.getAction(readMap.getId());
                PinList values = a.getPinValue(run, a.getPins().get(0));
                PinMap entries = b.getPinValue(run, b.getPins().get(0));
                assertSame(copy.getVariable(list.getId()).getSaveValue(), values);
                assertSame(copy.getVariable(map.getId()).getSaveValue(), entries);
                assertEquals(0, values.size());
                assertEquals(0, entries.size());
                for (int i = 0; i < n; i++) {
                    PinInteger value = new PinInteger(i);
                    values.add(value);
                    entries.put(new PinInteger(i), value);
                }
                long sum = 0;
                for (int i = 0; i < n; i++) {
                    PinInteger v = (PinInteger) values.get(i);
                    v.setValue(i + 1);
                    PinInteger read = (PinInteger) entries.get(new PinInteger(i));
                    assertSame(v, read);
                    sum += read.intValue();
                }
                assertEquals((long) n * (n + 1) / 2, sum);
                assertEquals(0, ((PinList) list.getSaveValue()).size());
                assertEquals(0, ((PinMap) map.getSaveValue()).size());
            }
        }
    }
}
