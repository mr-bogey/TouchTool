package top.bogey.touch_tool.ui.blueprint.undo;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import top.bogey.touch_tool.bean.task.Task;

// 连线/断线/挪线：先清空涉及针脚，再按目标快照 mutualAddLink 重建
public class LinkCommand implements UndoCommand {
    private final Task task;
    private final Map<String, Map<String, String>> before;
    private final Map<String, Map<String, String>> after;
    private final String label;

    public LinkCommand(Task task, Map<String, Map<String, String>> before,
                       Map<String, Map<String, String>> after, String label) {
        this.task = task;
        this.before = PinLinkSnapshot.copy(before);
        this.after = PinLinkSnapshot.copy(after);
        PinLinkSnapshot.normalize(this.before, this.after);
        this.label = label;
    }

    @Override
    public void undo() {
        apply(before);
    }

    @Override
    public void redo() {
        apply(after);
    }

    private void apply(Map<String, Map<String, String>> links) {
        Set<String> keys = new HashSet<>(before.keySet());
        keys.addAll(after.keySet());
        PinLinkSnapshot.clear(task, keys);
        PinLinkSnapshot.restore(task, links);
    }

    @Override
    public String getLabel() {
        return label;
    }
}
