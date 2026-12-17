package top.bogey.touch_tool.ui.blueprint.undo;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.bean.pin.Pin;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;

// 加卡：记录加入后的原对象；撤销按单入口移除，重做复用 addCard（含唯一卡/同步检查）
public class AddCardsCommand implements UndoCommand {
    private final CardLayoutView layout;
    private final Task task;
    private final List<Action> actions;
    private final Map<String, Map<String, String>> links;

    public AddCardsCommand(CardLayoutView layout, Task task, List<Action> actions) {
        this.layout = layout;
        this.task = task;
        this.actions = new ArrayList<>(actions);
        List<Pin> linked = new ArrayList<>();
        for (Action action : actions) {
            for (Pin pin : action.getPins()) if (pin.isLinked()) linked.add(pin);
        }
        links = PinLinkSnapshot.capture(task, linked);
    }

    @Override
    public void undo() {
        if (layout.getTask() != task) return;
        for (int i = actions.size() - 1; i >= 0; i--) {
            layout.removeActionForUndo(actions.get(i));
        }
    }

    @Override
    public void redo() {
        if (layout.getTask() != task) return;
        for (Action action : actions) {
            if (task.getAction(action.getId()) != null) continue;
            // 加回原对象而不是走 addCard 的同步副本替换，否则后续连线命令会引用不到
            layout.redoAddAction(action);
        }
        // 撤销时两端都会被断开。先将整组动作恢复到任务，再重建复制时保留的组内连线。
        PinLinkSnapshot.restore(task, links);
    }

    @Override
    public String getLabel() {
        return "添加卡片";
    }
}
