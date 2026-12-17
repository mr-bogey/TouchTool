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
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.SuperUser;

// 连接蓝牙设备：仅发起一次连接，等待超时后走成功/失败分支；音频设备走 A2DP/HFP
public class ConnectBluetoothAction extends ExecuteAction {
    private final transient Pin targetPin = new Pin(new PinString(), R.string.connect_bluetooth_action_target);
    private final transient Pin timeoutPin = new Pin(new PinInteger(15), R.string.connect_bluetooth_action_timeout, false, false, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public ConnectBluetoothAction() {
        super(ActionType.CONNECT_BLUETOOTH);
        addPins(targetPin, timeoutPin, elsePin);
    }

    public ConnectBluetoothAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(targetPin, timeoutPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinString target = getPinValue(runnable, targetPin);
        PinInteger timeout = getPinValue(runnable, timeoutPin);
        String value = target == null ? "" : target.getValue();
        if (value == null || value.trim().isEmpty()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.connect_bluetooth_action_fail,
                    MainApplication.getInstance().getString(R.string.connect_bluetooth_action_empty)));
            executeNext(runnable, elsePin);
            return;
        }

        ISuperUser superUser = SuperUser.getInstance();
        if (superUser == null || !superUser.isValid()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.connect_bluetooth_action_fail,
                    MainApplication.getInstance().getString(R.string.check_need_super_user_error)));
            executeNext(runnable, elsePin);
            return;
        }

        CmdResult result = superUser.connectBluetooth(value.trim(), Math.max(timeout.intValue(), 1));
        if (result != null && result.getResult()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.connect_bluetooth_action_success, value.trim()));
            executeNext(runnable, outPin);
        } else {
            String error = result == null ? "超级用户通道无响应" : result.getOutput();
            runnable.addLog(MainApplication.getInstance().getString(R.string.connect_bluetooth_action_fail, error));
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
