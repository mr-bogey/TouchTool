package top.bogey.touch_tool.bean.action.system;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.SuperUser;

// 连接 WiFi：已保存的网络免密码；新网络需要密码与安全类型。仅发起一次连接
public class ConnectWifiAction extends ExecuteAction {
    // 与 R.array.connect_wifi_security 顺序一致：默认选中第 2 项（WPA2）
    public final static int SECURITY_WPA2 = 1;

    private final transient Pin ssidPin = new Pin(new PinString(), R.string.connect_wifi_action_ssid);
    private final transient Pin passwordPin = new Pin(new PinString(), R.string.connect_wifi_action_password, false, false, true);
    private final transient Pin securityPin = new Pin(new PinSingleSelect(R.array.connect_wifi_security, SECURITY_WPA2), R.string.connect_wifi_action_security, false, false, true);
    private final transient Pin timeoutPin = new Pin(new PinInteger(20), R.string.connect_wifi_action_timeout, false, false, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public ConnectWifiAction() {
        super(ActionType.CONNECT_WIFI);
        addPins(ssidPin, passwordPin, securityPin, timeoutPin, elsePin);
    }

    public ConnectWifiAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(ssidPin, passwordPin, securityPin, timeoutPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinString ssid = getPinValue(runnable, ssidPin);
        PinString password = getPinValue(runnable, passwordPin);
        PinSingleSelect security = getPinValue(runnable, securityPin);
        PinInteger timeout = getPinValue(runnable, timeoutPin);

        String target = ssid == null ? "" : ssid.getValue();
        if (target == null || target.trim().isEmpty()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.connect_wifi_action_fail,
                    MainApplication.getInstance().getString(R.string.connect_wifi_action_empty)));
            executeNext(runnable, elsePin);
            return;
        }

        ISuperUser superUser = SuperUser.getInstance();
        if (superUser == null || !superUser.isValid()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.connect_wifi_action_fail,
                    MainApplication.getInstance().getString(R.string.check_need_super_user_error)));
            executeNext(runnable, elsePin);
            return;
        }

        int securityIndex = security == null ? SECURITY_WPA2 : security.getIndex();
        String secret = password == null ? "" : password.getValue();
        CmdResult result = superUser.connectWifi(target.trim(), secret == null ? "" : secret,
                securityIndex, Math.max(timeout.intValue(), 1));
        if (result != null && result.getResult()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.connect_wifi_action_success, target.trim()));
            executeNext(runnable, outPin);
        } else {
            String error = result == null ? "超级用户通道无响应" : result.getOutput();
            runnable.addLog(MainApplication.getInstance().getString(R.string.connect_wifi_action_fail, error));
            executeNext(runnable, elsePin);
        }
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        // Root / Shizuku 都能提供系统连接所需的 shell 身份；只需启用任一超级用户通道
        if (SettingSaver.PERMISSION_SUPER_USER.get() == 0) {
            result.addResult(ActionCheckResult.ResultType.ERROR, R.string.check_need_super_user_error);
        }
    }
}
