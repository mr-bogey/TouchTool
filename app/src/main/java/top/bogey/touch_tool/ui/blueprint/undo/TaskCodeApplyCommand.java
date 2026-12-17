package top.bogey.touch_tool.ui.blueprint.undo;

import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.code.TaskCode;
import top.bogey.touch_tool.utils.AppLog;

// 任务代码应用：只存应用前文本，撤销时再从当前树截取应用后文本（整树替换，不能持有旧对象）
public class TaskCodeApplyCommand implements UndoCommand {
    private final Task task;
    private final String before;
    private final Runnable reload;
    private String after;

    public TaskCodeApplyCommand(Task task, String before, Runnable reload) {
        this.task = task;
        this.before = before;
        this.reload = reload;
    }

    @Override
    public void undo() {
        if (before == null) return;
        // 撤销前先截取当前（应用后）文本，供重做回放
        if (after == null) {
            try {
                after = TaskCode.dump(task);
            } catch (Exception e) {
                AppLog.e(e);
            }
        }
        apply(before);
    }

    @Override
    public void redo() {
        apply(after);
    }

    private void apply(String text) {
        if (text == null) return;
        try {
            TaskCode.apply(task, text);
            if (reload != null) reload.run();
        } catch (TaskCode.TaskCodeException e) {
            AppLog.e(e);
        }
    }

    @Override
    public String getLabel() {
        return "任务代码";
    }
}
