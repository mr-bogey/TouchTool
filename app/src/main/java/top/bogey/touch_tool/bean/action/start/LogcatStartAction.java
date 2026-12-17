package top.bogey.touch_tool.bean.action.start;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.super_user.SuperUser;

/**
 * Logcat 开始动作：系统日志出现包含关键字的新行时触发，输出该行日志。
 */
public class LogcatStartAction extends StartAction {
    private final transient Pin keywordPin = new NotLinkAblePin(new PinString(), R.string.logcat_start_action_keyword);
    private final transient Pin linePin = new Pin(new PinString(), R.string.logcat_start_action_line, true);

    public LogcatStartAction() {
        super(ActionType.LOGCAT_START);
        addPins(keywordPin, linePin);
    }

    public LogcatStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(keywordPin, linePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        TaskInfoSummary.LogcatInfo info = TaskInfoSummary.getInstance().getLogcatInfo();
        if (info == null) return;

        linePin.getValue(PinString.class).setValue(info.line());
        executeNext(runnable, executePin);
    }

    @Override
    public boolean ready() {
        TaskInfoSummary.LogcatInfo info = TaskInfoSummary.getInstance().getLogcatInfo();
        if (info == null) return false;

        String keyword = keywordPin.getValue(PinString.class).getValue();
        if (keyword == null || keyword.isEmpty()) return false;
        return info.line().toLowerCase().contains(keyword.toLowerCase());
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        if (!SuperUser.getInstance().isValid()) {
            result.addResult(ActionCheckResult.ResultType.WARNING, R.string.logcat_start_action_check);
        }
    }
}
