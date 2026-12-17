package top.bogey.touch_tool.bean.action.start;

import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.runtime.adapter.TaskFrames;

public class InnerStartAction extends StartAction {
    private final transient Pin startPin;
    private final transient TaskFrames.Branch branch;
    // 并行分支名，用于日志前缀
    private final transient String branchTag;

    public InnerStartAction(Pin startPin) {
        this(startPin, null);
    }

    public InnerStartAction(Pin startPin, String branchName) {
        this(startPin, branchName, null);
    }

    public InnerStartAction(Pin startPin, String branchName, TaskFrames.Branch branch) {
        super(ActionType.INNER_START);
        this.branch = branch;
        this.startPin = startPin;
        this.branchTag = (branchName == null || branchName.isEmpty()) ? null : "[" + branchName + "]";
    }

    public TaskFrames.Branch getBranch() {
        return branch;
    }

    public String getBranchTag() {
        return branchTag;
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        executeNext(runnable, startPin);
    }

    @Override
    public RestartType getRestartType() {
        return RestartType.NEW;
    }
}
