package top.bogey.touch_tool.bean.task;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import top.bogey.touch_tool.bean.action.Action;

public class ActionManager implements IActionManager {
    private final List<Action> actions = new ArrayList<>();
    // id→Action 索引，getAction/removeAction 由线性扫描降为 O(1)；派生缓存不参与序列化
    private final transient Map<String, Action> actionMap = new HashMap<>();

    public void filterNullAction() {
        boolean removed = actions.removeIf(Objects::isNull);
        actionMap.clear();
        actions.forEach(a -> actionMap.put(a.getId(), a));
        // 旧任务跳过无法加载的动作时，清除指向缺失动作的连线，保留其余执行顺序。
        if (removed) {
            for (Action action : actions) {
                for (var pin : action.getPins()) {
                    pin.getLinks().values().removeIf(id -> !actionMap.containsKey(id));
                }
            }
        }
    }

    public void newCopy() {
        List<Action> list = new ArrayList<>(actions);
        actions.clear();
        actionMap.clear();
        for (Action action : list) {
            Action copy = action.copy();
            actions.add(copy);
            actionMap.put(copy.getId(), copy);
        }
    }

    @Override
    public void addAction(Action action) {
        actions.add(action);
        actionMap.put(action.getId(), action);
    }

    @Override
    public void removeAction(String id) {
        Action action = actionMap.remove(id);
        if (action != null) actions.remove(action);
    }

    @Override
    public Action getAction(String id) {
        return actionMap.get(id);
    }

    @Override
    public List<Action> getActions() {
        return actions;
    }

    @Override
    public List<Action> getActions(String uid) {
        return actions.stream().filter(action -> action.getUid().equals(uid)).collect(Collectors.toList());
    }

    @Override
    public List<Action> getActions(Class<? extends Action> actionClass) {
        return actions.stream().filter(actionClass::isInstance).collect(Collectors.toList());
    }
}
