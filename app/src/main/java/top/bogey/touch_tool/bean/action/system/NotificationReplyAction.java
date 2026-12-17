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
 * 通知回复动作：对指定应用当前第一条可回复通知发送回复文本（通知使用权已开启时）。
 */
public class NotificationReplyAction extends ExecuteAction {
    private final transient Pin packagePin = new Pin(new PinString(), R.string.notification_action_package);
    private final transient Pin contentPin = new Pin(new PinString(), R.string.notification_action_content);

    public NotificationReplyAction() {
        super(ActionType.NOTIFICATION_REPLY);
        addPins(packagePin, contentPin);
    }

    public NotificationReplyAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(packagePin, contentPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        if (!NotificationService.isEnabled()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.notification_action_no_listener));
            executeNext(runnable, outPin);
            return;
        }

        PinString packageValue = getPinValue(runnable, packagePin);
        PinString contentValue = getPinValue(runnable, contentPin);
        String packageName = packageValue.getValue();
        String content = contentValue.getValue();
        if (NotificationService.reply(packageName, content)) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.notification_action_done));
        } else {
            runnable.addLog(MainApplication.getInstance().getString(R.string.notification_action_fail, "没有可回复的通知"));
        }
        executeNext(runnable, outPin);
    }
}
