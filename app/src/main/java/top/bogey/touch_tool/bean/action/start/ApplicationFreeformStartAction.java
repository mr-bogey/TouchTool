package top.bogey.touch_tool.bean.action.start;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_application.PinApplication;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinApplications;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;

// 小窗触发（P1）：目标应用进入系统小窗（freeform）时执行一次，用于把主屏小窗收进虚拟屏。
// 只在「进入小窗」的边沿触发，停留期间不重复；离开小窗不触发。
public class ApplicationFreeformStartAction extends StartAction {
    private final transient Pin appsPin = new NotLinkAblePin(
            new PinApplications(PinSubType.MULTI_APP), R.string.pin_app);
    private final transient Pin appPin = new Pin(new PinApplication(),
            R.string.application_freeform_start_action_app, true);

    public ApplicationFreeformStartAction() {
        super(ActionType.APPLICATION_FREEFORM_START);
        addPins(appsPin, appPin);
    }

    public ApplicationFreeformStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(appsPin, appPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        String packageName = TaskInfoSummary.getInstance().getFreeformPackage();
        appPin.setValue(new PinApplication(packageName));
        executeNext(runnable, executePin);
    }

    @Override
    public boolean ready() {
        String packageName = TaskInfoSummary.getInstance().getFreeformPackage();
        if (packageName == null || packageName.isEmpty()) return false;
        return appsPin.getValue(PinApplications.class).contains(new PinApplication(packageName));
    }
}
