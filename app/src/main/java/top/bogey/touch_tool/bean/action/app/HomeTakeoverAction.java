package top.bogey.touch_tool.bean.action.app;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_application.PinApplication;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.pin.special_pin.ShowAblePin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.AppTakeoverController;

// 每次执行只处理一次移屏或召回，不注册后台应用名单。
public class HomeTakeoverAction extends ExecuteAction {
    private final transient Pin modePin = new NotLinkAblePin(
            new PinSingleSelect(R.array.home_takeover_mode), R.string.home_takeover_mode);
    private final transient Pin appPin = new Pin(new PinApplication(PinSubType.SINGLE_APP), R.string.pin_app);
    private final transient Pin delayPin = new DelayPin();
    private final transient Pin detailPin = new Pin(new PinString(), R.string.home_takeover_detail, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public HomeTakeoverAction() {
        super(ActionType.HOME_TAKEOVER);
        addPins(modePin, appPin, delayPin, detailPin, elsePin);
    }

    public HomeTakeoverAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(modePin, appPin, delayPin, detailPin, elsePin);
    }

    // 操作选项顺序与 home_takeover_mode 一致。
    private boolean recalling() {
        return modePin.getValue(PinSingleSelect.class).getIndex() == 1;
    }

    // 召回不等待桌面，隐藏且不求值等待针脚。
    private static final class DelayPin extends ShowAblePin {
        DelayPin() {
            super(new PinInteger(800), R.string.home_takeover_delay);
        }

        @Override
        public boolean showAble(Task context) {
            return !(context.getAction(getOwnerId()) instanceof HomeTakeoverAction action) || !action.recalling();
        }
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinApplication app = getPinValue(runnable, appPin);
        boolean recall = recalling();
        PinNumber<?> delay = recall ? null : getPinValue(runnable, delayPin);
        var result = AppTakeoverController.run(runnable, app == null ? null : app.getPackageName(),
                recall, delay == null ? 0 : delay.intValue());
        detailPin.getValue(PinString.class).setValue(result.detail());
        runnable.addLog(result.detail());
        if (!runnable.isCurrentInterrupt()) executeNext(runnable, result.success() ? outPin : elsePin);
    }
}
