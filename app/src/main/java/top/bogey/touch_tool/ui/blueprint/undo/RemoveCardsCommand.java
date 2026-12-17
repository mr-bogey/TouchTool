package top.bogey.touch_tool.ui.blueprint.undo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;

// 删卡：记录原对象与每根针脚的双向连线；撤销时加回原对象再 mutualAddLink 恢复
public class RemoveCardsCommand implements UndoCommand {
    private final CardLayoutView layout;
    private final Task task;
    private final List<Action> actions;
    // actionId -> pinId -> links（只存被删动作自己针脚的 links，mutualAddLink 会补回对端）
    private final Map<String, Map<String, Map<String, String>>> links = new LinkedHashMap<>();

    public RemoveCardsCommand(CardLayoutView layout, Task task, List<Action> actions) {
        this.layout = layout;
        this.task = task;
        this.actions = new ArrayList<>(actions);
        for (Action action : actions) {
            Map<String, Map<String, String>> pinLinks = new LinkedHashMap<>();
            for (Pin pin : action.getPins()) {
                pinLinks.put(pin.getId(), new HashMap<>(pin.getLinks()));
            }
            links.put(action.getId(), pinLinks);
        }
    }

    @Override
    public void undo() {
        if (layout.getTask() != task) return;
        List<Action> restored = new ArrayList<>();
        for (Action action : actions) {
            if (layout.restoreAction(action)) restored.add(action);
        }
        // 先把所有卡片加回任务，再恢复连线，避免对端还没进任务时被 linkAble 跳过
        for (Action action : restored) {
            Map<String, Map<String, String>> pinLinks = links.get(action.getId());
            if (pinLinks == null) continue;
            for (Pin pin : action.getPins()) {
                Map<String, String> snapshot = pinLinks.get(pin.getId());
                if (snapshot == null || snapshot.isEmpty()) continue;
                pin.addLinks(task, snapshot);
            }
        }
        layout.checkCards();
        layout.invalidate();
    }

    @Override
    public void redo() {
        if (layout.getTask() != task) return;
        for (int i = actions.size() - 1; i >= 0; i--) {
            layout.removeActionForUndo(actions.get(i));
        }
    }

    @Override
    public String getLabel() {
        return "删除卡片";
    }
}
