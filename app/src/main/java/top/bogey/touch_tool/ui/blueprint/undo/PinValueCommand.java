package top.bogey.touch_tool.ui.blueprint.undo;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.task.Task;

// 针脚值修改：存值拷贝，恢复用 Pin.setValue 换值、不换 Pin 对象（保留 Identity 与视图引用）
public class PinValueCommand implements UndoCommand {
    private final Task task;
    private final Pin pin;
    private PinBase before;
    private PinBase after;

    public PinValueCommand(Task task, Pin pin, PinBase before, PinBase after) {
        this.task = task;
        this.pin = pin;
        this.before = before == null ? null : before.copy();
        this.after = after == null ? null : after.copy();
    }

    // 同一针脚的连续值编辑合并：只更新最终值
    public boolean merge(PinValueCommand newer) {
        if (newer == null || newer.pin != pin) return false;
        after = newer.after;
        return true;
    }

    @Override
    public void undo() {
        apply(before);
    }

    @Override
    public void redo() {
        apply(after);
    }

    private void apply(PinBase value) {
        if (!alive()) return;
        pin.setValue(task, value == null ? null : value.copy());
    }

    private boolean alive() {
        Action action = task.getAction(pin.getOwnerId());
        return action != null && action.getPinById(pin.getId()) == pin;
    }

    @Override
    public String getLabel() {
        return "修改针脚值";
    }
}
