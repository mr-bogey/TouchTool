package top.bogey.touch_tool.ui.blueprint.undo;

import top.bogey.touch_tool.bean.task.Task;

// 转为自定义任务：子任务对象与父任务引用都保留，撤销只摘除子任务，重做再加回
public class ExchangeCommand implements UndoCommand {
    private final Task parent;
    private final Task child;
    private final Runnable undoUi;
    private final Runnable redoUi;

    public ExchangeCommand(Task parent, Task child, Runnable undoUi, Runnable redoUi) {
        this.parent = parent;
        this.child = child;
        this.undoUi = undoUi;
        this.redoUi = redoUi;
    }

    @Override
    public void undo() {
        parent.removeTask(child.getId());
        parent.save();
        if (undoUi != null) undoUi.run();
    }

    @Override
    public void redo() {
        if (parent.getTask(child.getId()) == null) parent.addTask(child);
        parent.save();
        if (redoUi != null) redoUi.run();
    }

    @Override
    public String getLabel() {
        return "转为自定义任务";
    }
}
