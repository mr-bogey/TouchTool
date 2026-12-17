package top.bogey.touch_tool.bean.action.start;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;

/**
 * 日出日落开始动作：按当前粗略位置计算下一次日出/日落时刻，到点执行并自动排下一轮（alarm 链）。
 */
public class SunriseSunsetStartAction extends StartAction {
    private final transient Pin typePin = new NotLinkAblePin(new PinSingleSelect(R.array.sunrise_sunset_type), R.string.sunrise_sunset_start_action_type);
    private final transient Pin offsetPin = new NotLinkAblePin(new PinInteger(), R.string.sunrise_sunset_start_action_offset, false, false, true);

    public SunriseSunsetStartAction() {
        super(ActionType.SUNRISE_SUNSET_START);
        addPins(typePin, offsetPin);
    }

    public SunriseSunsetStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(typePin, offsetPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        executeNext(runnable, executePin);
    }

    // 0=日出 1=日落
    public boolean isSunrise() {
        return typePin.getValue(PinSingleSelect.class).getIndex() == 0;
    }

    // 相对日出/日落时刻的偏移（分钟，正数延后负数提前）
    public int getOffsetMinute() {
        return offsetPin.getValue(PinInteger.class).intValue();
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        if (!SettingSaver.PERMISSION_EXACT_ALARM.get()) {
            result.addResult(ActionCheckResult.ResultType.ERROR, R.string.check_need_exact_alarm_permission_error);
        }
    }
}
