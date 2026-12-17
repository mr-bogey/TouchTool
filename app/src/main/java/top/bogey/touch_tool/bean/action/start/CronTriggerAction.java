package top.bogey.touch_tool.bean.action.start;

import com.google.gson.JsonObject;

import java.util.TimeZone;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.timing.CronExpression;
import top.bogey.touch_tool.utils.timing.TimedTask;

// cron 定时开始动作（C7 第二步）：五段式「分 时 日 月 周」，到点执行并自动重排下一次；
// 错过策略「补一次」在重新启用时把错过的触发点立即补执行一次
public class CronTriggerAction extends StartAction {
    private final transient Pin cronPin = new NotLinkAblePin(new PinString(), R.string.cron_trigger_action_cron);
    private final transient Pin zonePin = new NotLinkAblePin(new PinSingleSelect(R.array.cron_zone), R.string.cron_trigger_action_zone);
    private final transient Pin missPolicyPin = new NotLinkAblePin(new PinSingleSelect(R.array.cron_miss_policy), R.string.cron_trigger_action_miss_policy);
    private final transient Pin nextFirePin = new Pin(new PinString(), R.string.cron_trigger_action_next_fire, true);

    public CronTriggerAction() {
        super(ActionType.CRON_TRIGGER);
        addPins(cronPin, zonePin, missPolicyPin, nextFirePin);
    }

    public CronTriggerAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(cronPin, zonePin, missPolicyPin, nextFirePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        executeNext(runnable, executePin);
    }

    // cron 文本（五段式）
    public String getCronText() {
        return cronPin.getValue(PinString.class).getValue();
    }

    // 时区：0=系统时区、1=UTC
    public String getZoneId() {
        int index = zonePin.getValue(PinSingleSelect.class).getIndex();
        return index == 1 ? "UTC" : TimeZone.getDefault().getID();
    }

    // 错过策略：0=跳过、1=补一次
    public TimedTask.MissPolicy getMissPolicy() {
        return missPolicyPin.getValue(PinSingleSelect.class).getIndex() == 1
                ? TimedTask.MissPolicy.CATCH_UP : TimedTask.MissPolicy.SKIP;
    }

    // 下次触发时间（毫秒）：持久化在输出针脚里，重新启用时据此判断是否错过
    public long getNextFireAt() {
        try {
            return Long.parseLong(nextFirePin.getValue(PinString.class).getValue());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public void setNextFireAt(long nextFireAt) {
        nextFirePin.getValue(PinString.class).setValue(String.valueOf(nextFireAt));
    }

    // 构建解析后的定时任务（非法表达式返回 null 并带错误信息）
    public TimedTask buildTimedTask() {
        TimedTask timedTask = new TimedTask(getCronText(), getZoneId(), getMissPolicy());
        timedTask.parse();
        return timedTask;
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        String error = CronExpression.validate(getCronText());
        if (error != null) {
            result.addResult(ActionCheckResult.ResultType.ERROR, R.string.cron_trigger_action_invalid);
        }
        if (!SettingSaver.PERMISSION_EXACT_ALARM.get()) {
            result.addResult(ActionCheckResult.ResultType.ERROR, R.string.check_need_exact_alarm_permission_error);
        }
    }
}
