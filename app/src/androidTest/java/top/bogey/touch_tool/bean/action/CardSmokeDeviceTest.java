package top.bogey.touch_tool.bean.action;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.bool.BooleanAndAction;
import top.bogey.touch_tool.bean.action.list.MakeListAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.logic.ScriptAction;
import top.bogey.touch_tool.bean.action.map.MakeMapAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.normal.LoggerAction;
import top.bogey.touch_tool.bean.action.number.MathExpressionAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.number.NumberDivAction;
import top.bogey.touch_tool.bean.action.number.NumberGreaterAction;
import top.bogey.touch_tool.bean.action.number.NumberModAction;
import top.bogey.touch_tool.bean.action.number.NumberMulAction;
import top.bogey.touch_tool.bean.action.parent.CalculateAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.string.ParseJsonAction;
import top.bogey.touch_tool.bean.action.string.StringAppendAction;
import top.bogey.touch_tool.bean.action.string.StringFromObjectAction;
import top.bogey.touch_tool.bean.action.string.StringReplaceAction;
import top.bogey.touch_tool.bean.action.string.StringSplitAction;
import top.bogey.touch_tool.bean.action.string.StringSubStringAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;

// 卡片冒烟：数值/文本/布尔/JSON/列表/字典/条件/延时/日志，验证纯逻辑卡的计算结果
@RunWith(AndroidJUnit4.class)
public class CardSmokeDeviceTest {
    private TaskRunnable newRunnable() {
        assertNotNull(ApplicationProvider.getApplicationContext());
        assertNotNull(MainApplication.getInstance());
        Task task = new Task();
        task.setTitle("card-smoke-device-test");
        ManualStartAction start = new ManualStartAction();
        task.addAction(start);
        return new TaskRunnable(task, start);
    }

    private static Pin input(Action action, Class<? extends PinBase> type, int index) {
        int found = 0;
        for (Pin pin : action.getPins()) {
            if (!pin.isOut() && type.isInstance(pin.getValue())) {
                if (found++ == index) return pin;
            }
        }
        throw new AssertionError("缺少输入针脚 " + type.getSimpleName() + "#" + index + " @ " + action.getType());
    }

    private static Pin output(Action action, Class<? extends PinBase> type, int index) {
        int found = 0;
        for (Pin pin : action.getPins()) {
            if (pin.isOut() && type.isInstance(pin.getValue())) {
                if (found++ == index) return pin;
            }
        }
        throw new AssertionError("缺少输出针脚 " + type.getSimpleName() + "#" + index + " @ " + action.getType());
    }

    private static void setNumber(Pin pin, double value) {
        Object raw = pin.getValue();
        if (raw instanceof PinDouble pinDouble) pinDouble.setValue(value);
        else if (raw instanceof PinInteger pinInteger) pinInteger.setValue((int) value);
        else throw new AssertionError("不是数值针脚：" + raw);
    }

    private static double number(Action action) {
        PinNumber<?> value = output(action, PinDouble.class, 0).getValue();
        return value.doubleValue();
    }

    private static void calculate(Action action, TaskRunnable runnable) {
        if (!(action instanceof CalculateAction)) throw new AssertionError("不是计算卡：" + action.getType());
        action.calculate(runnable, null);
    }

    private static void execute(Action action, TaskRunnable runnable) {
        if (!(action instanceof ExecuteAction executeAction)) throw new AssertionError("不是执行卡：" + action.getType());
        action.execute(runnable, executeAction.getInPin());
    }

    @Test
    public void numberCards() {
        TaskRunnable runnable = newRunnable();

        NumberAddAction add = new NumberAddAction();
        setNumber(input(add, PinNumber.class, 0), 2);
        setNumber(input(add, PinNumber.class, 1), 3);
        calculate(add, runnable);
        assertEquals(5.0, number(add), 0.0001);

        NumberMulAction mul = new NumberMulAction();
        setNumber(input(mul, PinNumber.class, 0), 2);
        setNumber(input(mul, PinNumber.class, 1), 3);
        calculate(mul, runnable);
        assertEquals(6.0, number(mul), 0.0001);

        NumberDivAction div = new NumberDivAction();
        setNumber(input(div, PinNumber.class, 0), 6);
        setNumber(input(div, PinNumber.class, 1), 3);
        calculate(div, runnable);
        assertEquals(2.0, number(div), 0.0001);

        NumberModAction mod = new NumberModAction();
        setNumber(input(mod, PinNumber.class, 0), 7);
        setNumber(input(mod, PinNumber.class, 1), 4);
        calculate(mod, runnable);
        assertEquals(3.0, number(mod), 0.0001);

        NumberGreaterAction greater = new NumberGreaterAction();
        setNumber(input(greater, PinNumber.class, 0), 5);
        setNumber(input(greater, PinNumber.class, 1), 3);
        calculate(greater, runnable);
        assertTrue(output(greater, PinBoolean.class, 0).getValue(PinBoolean.class).getValue());

        MathExpressionAction math = new MathExpressionAction();
        input(math, PinString.class, 0).setValue(new PinString("2+3*4"));
        calculate(math, runnable);
        assertEquals(14.0, number(math), 0.0001);
    }

    @Test
    public void stringCards() {
        TaskRunnable runnable = newRunnable();

        StringAppendAction append = new StringAppendAction();
        input(append, PinString.class, 0).setValue(new PinString("A"));
        input(append, PinString.class, 1).setValue(new PinString("B"));
        calculate(append, runnable);
        assertEquals("AB", output(append, PinString.class, 0).getValue(PinString.class).getValue());

        StringReplaceAction replace = new StringReplaceAction();
        input(replace, PinString.class, 0).setValue(new PinString("abc"));
        input(replace, PinString.class, 1).setValue(new PinString("b"));
        input(replace, PinString.class, 2).setValue(new PinString("X"));
        calculate(replace, runnable);
        assertEquals("aXc", output(replace, PinString.class, 0).getValue(PinString.class).getValue());

        StringSubStringAction substring = new StringSubStringAction();
        input(substring, PinString.class, 0).setValue(new PinString("abcdef"));
        input(substring, PinInteger.class, 0).setValue(new PinInteger(1));
        input(substring, PinInteger.class, 1).setValue(new PinInteger(4));
        calculate(substring, runnable);
        // 卡片按 1 基、含首含尾取子串：1..4 取 "abcd"
        assertEquals("abcd", output(substring, PinString.class, 0).getValue(PinString.class).getValue());

        StringSplitAction split = new StringSplitAction();
        input(split, PinString.class, 0).setValue(new PinString("a,b,c"));
        input(split, PinString.class, 1).setValue(new PinString(","));
        input(split, PinBoolean.class, 0).setValue(new PinBoolean(false));
        input(split, PinBoolean.class, 1).setValue(new PinBoolean(false));
        calculate(split, runnable);
        assertEquals(3, output(split, PinList.class, 0).getValue(PinList.class).size());
    }

    @Test
    public void boolJsonListMapCards() {
        TaskRunnable runnable = newRunnable();

        BooleanAndAction and = new BooleanAndAction();
        input(and, PinBoolean.class, 0).setValue(new PinBoolean(true));
        input(and, PinBoolean.class, 1).setValue(new PinBoolean(true));
        calculate(and, runnable);
        assertTrue(output(and, PinBoolean.class, 0).getValue(PinBoolean.class).getValue());

        ParseJsonAction json = new ParseJsonAction();
        input(json, PinString.class, 0).setValue(new PinString("{\"a\":1}"));
        calculate(json, runnable);
        PinMap map = output(json, PinMap.class, 0).getValue(PinMap.class);
        assertTrue(map.containsKey(new PinString("a")));

        MakeListAction list = new MakeListAction();
        List<Pin> dynamic = list.getDynamicPins();
        assertEquals(1, dynamic.size());
        dynamic.get(0).setValue(new PinString("x"));
        calculate(list, runnable);
        assertEquals(1, list.getListPin().getValue(PinList.class).size());

        MakeMapAction mapAction = new MakeMapAction();
        List<Pin> keyValues = mapAction.getDynamicPins();
        assertEquals(2, keyValues.size());
        keyValues.get(0).setValue(new PinString("k"));
        keyValues.get(1).setValue(new PinString("v"));
        calculate(mapAction, runnable);
        PinMap built = output(mapAction, PinMap.class, 0).getValue(PinMap.class);
        assertEquals("v", ((PinString) built.get(new PinString("k"))).getValue());
    }

    @Test
    public void executeCardsRun() throws Exception {
        TaskRunnable runnable = newRunnable();

        DelayAction delay = new DelayAction();
        long start = System.currentTimeMillis();
        execute(delay, runnable);
        assertTrue(System.currentTimeMillis() - start >= 250);

        LoggerAction logger = new LoggerAction();
        input(logger, PinString.class, 0).setValue(new PinString("SMOKE"));
        execute(logger, runnable);
    }

    @Test
    public void linkedTaskComputesOnDemand() {
        TaskRunnable runnable = newRunnable();
        Task task = runnable.getTask();
        ManualStartAction start = (ManualStartAction) task.getActions(ManualStartAction.class).get(0);

        LoggerAction logger = new LoggerAction();
        task.addAction(logger);
        logger.getPins().forEach(pin -> {
            if (pin.getValue() instanceof PinBoolean) ((PinBoolean) pin.getValue()).setValue(false);
        });
        StringFromObjectAction from = new StringFromObjectAction();
        task.addAction(from);
        NumberAddAction add = new NumberAddAction();
        task.addAction(add);
        setNumber(input(add, PinNumber.class, 0), 2);
        setNumber(input(add, PinNumber.class, 1), 3);

        // 手动执行 → 输出日志；日志文本 ← 对象转文本 ← 数值相加，计算卡在取值时按需计算
        start.getExecutePin().mutualAddLink(task, logger.getInPin());
        output(from, PinString.class, 0).mutualAddLink(task, input(logger, PinString.class, 0));
        output(add, PinDouble.class, 0).mutualAddLink(task, input(from, PinObject.class, 0));

        start.executeNext(runnable, start.getExecutePin());
        assertEquals(5.0, number(add), 0.0001);
        assertEquals("5", output(from, PinString.class, 0).getValue(PinString.class).getValue());
    }

    @Test
    public void ifCardRoutesBranches() {
        for (boolean condition : new boolean[]{true, false}) {
            TaskRunnable runnable = newRunnable();
            Task task = runnable.getTask();
            IfConditionAction ifAction = new IfConditionAction();
            task.addAction(ifAction);
            input(ifAction, PinBoolean.class, 0).setValue(new PinBoolean(condition));

            ScriptAction ok = new ScriptAction();
            ok.getScriptPin().getValue(PinString.class).setValue("return 'OUT';");
            task.addAction(ok);
            ScriptAction bad = new ScriptAction();
            bad.getScriptPin().getValue(PinString.class).setValue("return 'ELSE';");
            task.addAction(bad);

            ifAction.getOutPin().mutualAddLink(task, ok.getInPin());
            Pin elsePin = null;
            for (Pin pin : ifAction.getPins()) {
                if (pin.isOut() && pin.getValue() instanceof top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute
                        && pin != ifAction.getOutPin()) elsePin = pin;
            }
            assertNotNull(elsePin);
            elsePin.mutualAddLink(task, bad.getInPin());

            execute(ifAction, runnable);
            if (condition) {
                assertEquals("OUT", ok.getResultPin().getValue(PinString.class).getValue());
                assertNull(bad.getResultPin().getValue(PinString.class).getValue());
            } else {
                assertEquals("ELSE", bad.getResultPin().getValue(PinString.class).getValue());
                assertNull(ok.getResultPin().getValue(PinString.class).getValue());
            }
        }
    }
}
