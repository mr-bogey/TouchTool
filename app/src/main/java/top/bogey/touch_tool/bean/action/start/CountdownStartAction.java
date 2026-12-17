package top.bogey.touch_tool.bean.action.start;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinPeriodic;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;

/**
 * 倒计时开始动作：启用后从当前时刻起计时，到点执行一次（一次性，不自动循环）。
 */
public class CountdownStartAction extends StartAction {
    private final transient Pin timePin = new NotLinkAblePin(new PinPeriodic(), R.string.countdown_start_action_time);

    public CountdownStartAction() {
        super(ActionType.COUNTDOWN_START);
        addPins(timePin);
    }

    public CountdownStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(timePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        executeNext(runnable, executePin);
    }

    // 倒计时时长（毫秒）
    public long getCountdownTime() {
        return timePin.getValue(PinPeriodic.class).getValue();
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        if (!SettingSaver.PERMISSION_EXACT_ALARM.get()) {
            result.addResult(ActionCheckResult.ResultType.ERROR, R.string.check_need_exact_alarm_permission_error);
        }
    }
}
