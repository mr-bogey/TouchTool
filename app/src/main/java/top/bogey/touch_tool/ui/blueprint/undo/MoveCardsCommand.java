package top.bogey.touch_tool.ui.blueprint.undo;

import android.graphics.Point;

import java.util.LinkedHashMap;
import java.util.Map;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;

// 移动卡片：一个拖动手势一条命令，只存动作 id -> 网格坐标
public class MoveCardsCommand implements UndoCommand {
    private final CardLayoutView layout;
    private final Task task;
    private final Map<String, Point> before;
    private final Map<String, Point> after;

    public MoveCardsCommand(CardLayoutView layout, Task task, Map<String, Point> before, Map<String, Point> after) {
        this.layout = layout;
        this.task = task;
        this.before = copy(before);
        this.after = copy(after);
    }

    private static Map<String, Point> copy(Map<String, Point> source) {
        Map<String, Point> result = new LinkedHashMap<>();
        source.forEach((id, point) -> result.put(id, new Point(point)));
        return result;
    }

    @Override
    public void undo() {
        apply(before);
    }

    @Override
    public void redo() {
        apply(after);
    }

    private void apply(Map<String, Point> positions) {
        if (layout.getTask() != task) return;
        for (Map.Entry<String, Point> entry : positions.entrySet()) {
            Action action = task.getAction(entry.getKey());
            if (action == null) continue;
            Point point = entry.getValue();
            action.setPos(point.x, point.y);
            ActionCard card = layout.getActionCard(action);
            if (card != null) layout.updateCardPos(card);
            else layout.updateSpatialBounds(action);
        }
        layout.invalidate();
    }

    @Override
    public String getLabel() {
        return "移动卡片";
    }
}
