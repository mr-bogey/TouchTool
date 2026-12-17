package top.bogey.touch_tool.bean.action.start;

import android.content.Intent;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;

/**
 * 应用安装/卸载开始动作：广播转发到事件中心，输出被安装/卸载的应用包名。
 */
public class ApplicationInstalledStartAction extends StartAction {
    private final transient Pin typePin = new NotLinkAblePin(new PinSingleSelect(R.array.app_install_type), R.string.application_installed_start_action_type);
    private final transient Pin packagePin = new Pin(new PinString(), R.string.application_installed_start_action_package, true);

    public ApplicationInstalledStartAction() {
        super(ActionType.APPLICATION_INSTALLED_START);
        addPins(typePin, packagePin);
    }

    public ApplicationInstalledStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(typePin, packagePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        TaskInfoSummary.AppInstallInfo info = TaskInfoSummary.getInstance().getAppInstallInfo();
        if (info == null) return;

        packagePin.getValue(PinString.class).setValue(info.packageName());
        executeNext(runnable, executePin);
    }

    @Override
    public boolean ready() {
        TaskInfoSummary.AppInstallInfo info = TaskInfoSummary.getInstance().getAppInstallInfo();
        if (info == null) return false;

        int type = typePin.getValue(PinSingleSelect.class).getIndex();
        // 0=安装 1=卸载
        if (type == 0) return Intent.ACTION_PACKAGE_ADDED.equals(info.action());
        return Intent.ACTION_PACKAGE_REMOVED.equals(info.action());
    }
}
