package top.bogey.touch_tool.bean.action.system;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.notification.NotificationService;

/**
 * 清除通知动作：清除指定应用的通知，包名为空清除全部。
 */
public class NotificationClearAction extends ExecuteAction {
    private final transient Pin packagePin = new Pin(new PinString(), R.string.notification_action_package);

    public NotificationClearAction() {
        super(ActionType.NOTIFICATION_CLEAR);
        addPins(packagePin);
    }

    public NotificationClearAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(packagePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        if (!NotificationService.isEnabled()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.notification_action_no_listener));
            executeNext(runnable, outPin);
            return;
        }

        PinString packageValue = getPinValue(runnable, packagePin);
        String packageName = packageValue.getValue();
        if (NotificationService.clear(packageName)) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.notification_action_done));
        } else {
            runnable.addLog(MainApplication.getInstance().getString(R.string.notification_action_fail, "通知服务不可用"));
        }
        executeNext(runnable, outPin);
    }
}
