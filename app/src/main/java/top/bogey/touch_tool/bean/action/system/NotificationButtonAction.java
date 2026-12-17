package top.bogey.touch_tool.bean.action.system;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.notification.NotificationService;

/**
 * 通知按钮动作：点击指定应用当前第一条通知上的第 N 个按钮（0 起）。
 */
public class NotificationButtonAction extends ExecuteAction {
    private final transient Pin packagePin = new Pin(new PinString(), R.string.notification_action_package);
    private final transient Pin indexPin = new Pin(new PinInteger(), R.string.notification_action_index);

    public NotificationButtonAction() {
        super(ActionType.NOTIFICATION_BUTTON);
        addPins(packagePin, indexPin);
    }

    public NotificationButtonAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(packagePin, indexPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        if (!NotificationService.isEnabled()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.notification_action_no_listener));
            executeNext(runnable, outPin);
            return;
        }

        PinString packageValue = getPinValue(runnable, packagePin);
        PinInteger indexValue = getPinValue(runnable, indexPin);
        String packageName = packageValue.getValue();
        int index = indexValue.intValue();
        if (NotificationService.clickButton(packageName, index)) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.notification_action_done));
        } else {
            runnable.addLog(MainApplication.getInstance().getString(R.string.notification_action_fail, "没有匹配的通知按钮"));
        }
        executeNext(runnable, outPin);
    }
}
