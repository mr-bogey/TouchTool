package top.bogey.touch_tool.ui.blueprint.undo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.task.Task;

// 动态针脚增删：始终加回原 Pin 对象与原来的下标，不走 reAddPins（tmpPins 会按类顺序错位）
public class PinAddRemoveCommand implements UndoCommand {
    public static class Entry {
        private final Action action;
        private final int index;
        private final Pin pin;
        private final boolean added;
        private final Map<String, String> links;

        private Entry(Action action, int index, Pin pin, boolean added, Map<String, String> links) {
            this.action = action;
            this.index = index;
            this.pin = pin;
            this.added = added;
            this.links = links == null ? new HashMap<>() : new HashMap<>(links);
        }
    }

    private final Task task;
    private final List<Entry> entries = new ArrayList<>();
    private final String label;

    private PinAddRemoveCommand(Task task, String label) {
        this.task = task;
        this.label = label;
    }

    public static PinAddRemoveCommand added(Task task, Action action, int index, Pin pin) {
        PinAddRemoveCommand command = new PinAddRemoveCommand(task, "添加针脚");
        command.entries.add(new Entry(action, index, pin, true, null));
        return command;
    }

    public static PinAddRemoveCommand addedBatch(Task task, Action action, int startIndex, List<Pin> pins) {
        PinAddRemoveCommand command = new PinAddRemoveCommand(task, "添加针脚");
        for (int i = 0; i < pins.size(); i++) {
            command.entries.add(new Entry(action, startIndex + i, pins.get(i), true, null));
        }
        return command;
    }

    // 一次删除可能连带移除成对/相邻针脚（如输入配置的输入+输出、列表的键值对），按删除前顺序一起记录
    public static PinAddRemoveCommand removed(Task task, Action action, List<RemovedPin> removed) {
        PinAddRemoveCommand command = new PinAddRemoveCommand(task, "删除针脚");
        for (RemovedPin pin : removed) {
            command.entries.add(new Entry(action, pin.index, pin.pin, false, pin.links));
        }
        return command;
    }

    public static class RemovedPin {
        private final int index;
        private final Pin pin;
        private final Map<String, String> links;

        public RemovedPin(int index, Pin pin, Map<String, String> links) {
            this.index = index;
            this.pin = pin;
            this.links = links == null ? new HashMap<>() : new HashMap<>(links);
        }
    }

    @Override
    public void undo() {
        if (entries.isEmpty()) return;
        if (entries.get(0).added) {
            // 撤销「添加」：倒序按对象移除，避免数组下标变化
            for (int i = entries.size() - 1; i >= 0; i--) {
                Entry entry = entries.get(i);
                if (!alive(entry.action)) continue;
                entry.action.removePin(task, entry.pin);
            }
        } else {
            // 撤销「删除」：按原下标升序加回，后面的针脚才会落在正确位置
            for (Entry entry : sorted(false)) {
                if (!alive(entry.action)) continue;
                addPin(entry.action, entry.index, entry.pin);
            }
        }
        // 加回删除的针脚后再恢复连线，避免对端在针脚不存在时被跳过
        for (Entry entry : entries) {
            if (entry.added || entry.links.isEmpty()) continue;
            Pin pin = entry.action.getPinById(entry.pin.getId());
            if (pin != null) pin.addLinks(task, entry.links);
        }
    }

    @Override
    public void redo() {
        if (entries.isEmpty()) return;
        if (entries.get(0).added) {
            for (Entry entry : entries) {
                if (!alive(entry.action)) continue;
                addPin(entry.action, entry.index, entry.pin);
            }
        } else {
            // 重做「删除」：倒序移除，先处理后面的针脚
            for (Entry entry : sorted(true)) {
                if (!alive(entry.action)) continue;
                entry.action.removePin(task, entry.pin);
            }
        }
    }

    // 按原下标排序；desc 为 true 时从大到小
    private List<Entry> sorted(boolean desc) {
        List<Entry> list = new ArrayList<>(entries);
        list.sort((left, right) -> desc ? Integer.compare(right.index, left.index) : Integer.compare(left.index, right.index));
        return list;
    }

    private boolean alive(Action action) {
        return action != null && task.getAction(action.getId()) == action;
    }

    private void addPin(Action action, int index, Pin pin) {
        int safeIndex = Math.max(0, Math.min(index, action.getPins().size()));
        action.addPin(safeIndex, pin);
    }

    @Override
    public String getLabel() {
        return label;
    }
}
