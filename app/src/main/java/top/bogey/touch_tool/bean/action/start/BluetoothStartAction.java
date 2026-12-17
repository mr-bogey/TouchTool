package top.bogey.touch_tool.bean.action.start;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;

public class BluetoothStartAction extends StartAction {
    private final transient Pin devicePin = new Pin(new PinString(), R.string.bluetooth_start_action_device, true);
    private final transient Pin statePin = new Pin(new PinBoolean(), R.string.bluetooth_start_action_state, true);
    // 空表示不限制；可填设备名或 MAC 地址，用来实现「连接指定蓝牙设备后执行」
    private final transient Pin deviceFilterPin = new NotLinkAblePin(new PinString(), R.string.bluetooth_start_action_device_filter);
    // 打开后只在设备连接时触发，断开事件不执行
    private final transient Pin onlyConnectedPin = new NotLinkAblePin(new PinBoolean(false), R.string.bluetooth_start_action_only_connected);

    public BluetoothStartAction() {
        super(ActionType.BLUETOOTH_START);
        addPins(devicePin, statePin, deviceFilterPin, onlyConnectedPin);
    }

    public BluetoothStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(devicePin, statePin, deviceFilterPin, onlyConnectedPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        TaskInfoSummary.BluetoothInfo bluetoothInfo = TaskInfoSummary.getInstance().getBluetoothInfo();
        if (bluetoothInfo == null) return;
        devicePin.getValue(PinString.class).setValue(bluetoothInfo.bluetoothName());
        statePin.getValue(PinBoolean.class).setValue(bluetoothInfo.active());
        executeNext(runnable, executePin);
    }

    @Override
    public boolean ready() {
        TaskInfoSummary.BluetoothInfo info = TaskInfoSummary.getInstance().getBluetoothInfo();
        if (info == null) return false;
        if (onlyConnectedPin.getValue(PinBoolean.class).getValue() && !info.active()) return false;

        String filter = deviceFilterPin.getValue(PinString.class).getValue();
        if (filter == null || filter.trim().isEmpty()) return true;
        String target = filter.trim();
        String addressTarget = target.replace('-', ':');
        // 设备名为空时事件里只有地址，仍允许按地址过滤；名称本身可能带连字符，按原文比较
        return addressTarget.equalsIgnoreCase(info.bluetoothAddress())
                || (info.bluetoothName() != null && target.equalsIgnoreCase(info.bluetoothName().trim()));
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        if (!SettingSaver.PERMISSION_BLUETOOTH.get()) {
            result.addResult(ActionCheckResult.ResultType.ERROR, R.string.check_need_bluetooth_permission_error);
        }
    }
}
