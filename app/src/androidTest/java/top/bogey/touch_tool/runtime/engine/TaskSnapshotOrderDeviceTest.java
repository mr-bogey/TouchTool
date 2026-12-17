package top.bogey.touch_tool.runtime.engine;

import static org.junit.Assert.*;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;

import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;

public class TaskSnapshotOrderDeviceTest {
    // 模拟动态针脚添加、排序、撤销。不能按能重复的 UID 去重。
    @Test public void dynamicPinOrder() {
        Task task = new Task();
        NumberAddAction action = new NumberAddAction();
        task.addAction(action);
        Pin a = new Pin(new PinDouble(1), 0, false, true);
        Pin b = new Pin(new PinDouble(2), 0, false, true);
        b.setUid(a.getUid());
        int index = action.getPins().size() - 1;
        action.addPin(index, a);
        action.addPin(index + 1, b);
        var before = new ArrayList<>(action.getPins());
        TaskSnapshot first = TaskSnapshot.capture(task);
        assertEquals(a.getId(), first.pinId(index));
        var swapped = new ArrayList<>(before);
        Collections.swap(swapped, index, index + 1);
        action.reorderPins(swapped);
        var changed = TaskSnapshot.capture(task);
        assertFalse(first.sameStructure(changed));
        assertEquals(b.getId(), changed.pinId(index));
        assertEquals(a.getId(), changed.pinId(index + 1));
        action.reorderPins(before);
        assertTrue(first.sameProgram(TaskSnapshot.capture(task)));
        action.removePin(b);
        assertFalse(first.sameProgram(TaskSnapshot.capture(task)));
    }

    // 首个输出有两个有效目标和一个无效目标，按 UTF-16 码元排序而非 UTF-8 字节序。
    @Test public void validMinimumTarget() throws Exception {
        Task task = Bench.chain(3, false);
        DelayAction source = (DelayAction) task.getActions().get(1);
        DelayAction a = (DelayAction) task.getActions().get(2);
        DelayAction b = (DelayAction) task.getActions().get(3);
        Pin out = source.getOutPin();
        out.clearLinks(task);
        // 模板中的 a→b 也使用 b 的原针脚 ID，改名之前先解除该边。
        a.getOutPin().clearLinks(task);
        a.getInPin().setId("\ue000");
        b.getInPin().setId("🙂");
        out.getLinks().put(a.getInPin().getId(), a.getId());
        out.getLinks().put(b.getInPin().getId(), b.getId());
        out.getLinks().put("!", b.getId());
        TaskSnapshot snapshot = TaskSnapshot.capture(task);
        assertEquals(1, snapshot.missingLinks());
        ByteBuffer data = ByteBuffer.wrap(snapshot.payload()).order(ByteOrder.LITTLE_ENDIAN);
        int names = data.getInt(4), tasks = data.getInt(8), actions = data.getInt(12);
        int pins = data.getInt(16), variables = data.getInt(20);
        data.position(32);
        for (int i = 0; i < names; i++) {
            int length = data.getInt();
            data.position(data.position() + length);
        }
        int table = data.position() + 16 * tasks + 24 * actions;
        int head = table + pins * 20 + variables * 20;
        int target = task.getActions().get(0).getPins().size() + 1;
        for (int i = 0; i < target; i++) head += data.getInt(table + i * 20 + 12) * 4;
        assertEquals(2, data.getInt(table + target * 20 + 12));
        assertEquals(b.getInPin().getId(), snapshot.pinId(data.getInt(head)));
        assertEquals(a.getInPin().getId(), snapshot.pinId(data.getInt(head + 4)));
    }
}
