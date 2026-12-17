package top.bogey.touch_tool.ui.blueprint.undo;

import android.graphics.Point;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.ShowTextAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;

// 属性类命令：锁、展开状态、卡片备注、显示文字尺寸，统一字段名 + 新旧值
public class PropertyCommand implements UndoCommand {
    public enum Field {
        LOCKED, EXPAND_TYPE, DESCRIPTION, SHOW_TEXT_SIZE
    }

    private final CardLayoutView layout;
    private final Task task;
    private final Field field;
    private final List<Action> actions;
    private final List<Object> before;
    private final List<Object> after;

    public PropertyCommand(CardLayoutView layout, Task task, Field field,
                           List<Action> actions, List<Object> before, List<Object> after) {
        this.layout = layout;
        this.task = task;
        this.field = field;
        this.actions = new ArrayList<>(actions);
        this.before = new ArrayList<>(before);
        this.after = new ArrayList<>(after);
    }

    // 同一个动作的连续备注编辑合并成一条（显示文字卡片边输入边记录）
    public boolean merge(PropertyCommand newer) {
        if (newer == null || newer.field != field) return false;
        if (actions.size() != 1 || newer.actions.size() != 1) return false;
        if (actions.get(0) != newer.actions.get(0)) return false;
        after.clear();
        after.addAll(newer.after);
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

    private void apply(List<Object> values) {
        if (layout.getTask() != task) return;
        for (int i = 0; i < actions.size(); i++) {
            Action action = actions.get(i);
            if (task.getAction(action.getId()) != action) continue;
            Object value = values.get(i);
            switch (field) {
                case LOCKED -> action.setLocked(Boolean.TRUE.equals(value));
                case EXPAND_TYPE -> action.setExpandType((Action.ExpandType) value);
                case DESCRIPTION -> action.setDescription((String) value);
                case SHOW_TEXT_SIZE -> {
                    if (action instanceof ShowTextAction showTextAction && value instanceof Point point) {
                        showTextAction.setSize(new Point(point));
                    }
                }
            }

            ActionCard card = layout.getActionCard(action);
            if (card == null) continue;
            switch (field) {
                case LOCKED -> card.refreshCardLockState();
                case DESCRIPTION -> card.refreshCardInfo();
                case EXPAND_TYPE, SHOW_TEXT_SIZE -> layout.rebuildCardView(action);
            }
        }
        layout.invalidate();
    }

    @Override
    public String getLabel() {
        return switch (field) {
            case LOCKED -> "锁定卡片";
            case EXPAND_TYPE -> "切换展开状态";
            case DESCRIPTION -> "修改卡片备注";
            case SHOW_TEXT_SIZE -> "调整显示文字尺寸";
        };
    }
}
