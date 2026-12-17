package top.bogey.touch_tool.runtime.engine;

import org.junit.Test;

import static org.junit.Assert.*;

import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;

public class DelayGraphDeviceTest {
    private static final DelayDispatch.Host HOST = new DelayDispatch.Host() {
        @Override public boolean interrupted() { return false; }
        @Override public void execute(int action, int ms) { }
    };

    // 校验运行副本、存档修改、断连、悬空链接以及回到旧参数后的行为。
    @Test public void frozenProgram() throws Exception {
        Task task = Bench.chain(3, false);
        ManualStartAction entry = (ManualStartAction) task.getActions().get(0);
        String id = entry.getId();
        DelayGraph original = DelayGraph.inspect(task.copy(), id);
        DelayAction action = (DelayAction) task.getActions().get(1);
        action.getDelay().setValue(new PinValueArea(5, 5));
        action.getOutPin().clearLinks(task);
        action.getOutPin().getLinks().put("missing", "missing");
        DelayDispatch changed = DelayGraph.inspect(task, id).bind(HOST);
        changed.accept(DelayDispatch.Kind.WAIT, 1, 5, 1, 2, 8);
        assertEquals(-1, changed.next());
        changed.accept(DelayDispatch.Kind.END, -1, 0, 1, 3, 8);
        DelayDispatch active = original.bind(HOST);
        active.accept(DelayDispatch.Kind.END, -1, 0, 3, 5, 8);
        assertEquals(3, active.steps());
    }

    // 初始动作即使不会到达不支持的卡片，也必须整棵选择 Java。
    @Test public void fallbackBeforeExecution() throws Exception {
        Task task = Bench.chain(1, false);
        String entry = task.getActions().get(0).getId();
        DelayAction action = (DelayAction) task.getActions().get(1);
        action.getDelay().setValue(new PinValueArea(4, -3));
        var random = assertThrows(IllegalArgumentException.class, () -> DelayGraph.inspect(task, entry));
        assertTrue(random.getMessage().contains(action.getId()));
        assertTrue(random.getMessage().contains(action.getDelay().getId()));
        action.getDelay().setValue(new PinValueArea(-1, -1));
        DelayGraph.inspect(task, entry);
        action.getDelay().getLinks().put("missing", "missing");
        assertThrows(IllegalArgumentException.class, () -> DelayGraph.inspect(task, entry));
        action.getDelay().getLinks().clear();
        NumberAddAction unsupported = new NumberAddAction();
        task.addAction(unsupported);
        var unknown = assertThrows(IllegalArgumentException.class, () -> DelayGraph.inspect(task, entry));
        assertTrue(unknown.getMessage().contains(unsupported.getId()));
    }

    @Test public void validTargetAndCycle() throws Exception {
        Task task = Bench.chain(2, false);
        String entry = task.getActions().get(0).getId();
        DelayAction a = (DelayAction) task.getActions().get(1);
        DelayAction b = (DelayAction) task.getActions().get(2);
        assertTrue(a.getInPin().getId().compareTo(b.getInPin().getId()) < 0);
        a.getOutPin().getLinks().put("!", a.getId());
        a.getOutPin().getLinks().put(a.getInPin().getId(), a.getId());
        DelayDispatch cycle = DelayGraph.inspect(task, entry).bind(HOST);
        cycle.accept(DelayDispatch.Kind.YIELD, 1, 0, 10, 11, 10);
        assertEquals(1, cycle.next());
    }
}
