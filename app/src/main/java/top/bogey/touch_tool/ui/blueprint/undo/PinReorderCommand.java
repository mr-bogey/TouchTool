package top.bogey.touch_tool.ui.blueprint.undo;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;

// 动态针脚拖动排序：存排序前后的完整顺序，恢复时对象不变、只改列表顺序
public class PinReorderCommand implements UndoCommand {
    private final CardLayoutView layout;
    private final Task task;
    private final Action action;
    private final List<Pin> before;
    private final List<Pin> after;

    public PinReorderCommand(CardLayoutView layout, Task task, Action action, List<Pin> before, List<Pin> after) {
        this.layout = layout;
        this.task = task;
        this.action = action;
        this.before = new ArrayList<>(before);
        this.after = new ArrayList<>(after);
    }

    @Override
    public void undo() {
        apply(before);
    }

    @Override
    public void redo() {
        apply(after);
    }

    private void apply(List<Pin> order) {
        if (layout.getTask() != task || task.getAction(action.getId()) != action) return;
        action.reorderPins(new ArrayList<>(order));
        layout.rebuildCardView(action);
    }

    @Override
    public String getLabel() {
        return "调整针脚顺序";
    }
}
