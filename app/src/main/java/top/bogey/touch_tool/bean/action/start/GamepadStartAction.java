package top.bogey.touch_tool.bean.action.start;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotShowPin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.gamepad.GamepadButton;
import top.bogey.touch_tool.utils.gamepad.GamepadDevice;
import top.bogey.touch_tool.utils.gamepad.GamepadEvent;
import top.bogey.touch_tool.utils.gamepad.GamepadInputManager;

/**
 * 手柄输入开始动作：逻辑键、触发方式与设备范围写入配置针脚（不显示，由「配置手柄」弹窗编辑）；
 * 执行时把触发那一刻的快照写进输出针脚，避免主线程判定与线程池执行之间被后续事件覆盖。
 */
public class GamepadStartAction extends StartAction {
    public static final int TRIGGER_PRESS = 0;
    public static final int TRIGGER_RELEASE = 1;
    public static final int TRIGGER_LONG_PRESS = 2;

    private final transient Pin buttonPin = new NotShowPin(new PinString(), R.string.gamepad_start_action_button);
    private final transient Pin triggerPin = new NotShowPin(new PinSingleSelect(R.array.gamepad_trigger_type, TRIGGER_PRESS), R.string.gamepad_start_action_trigger);
    private final transient Pin thresholdPin = new NotShowPin(new PinInteger((int) GamepadStartActionDefaults.LONG_PRESS_MS), R.string.gamepad_start_action_threshold);
    private final transient Pin deviceModePin = new NotShowPin(new PinSingleSelect(R.array.gamepad_device_mode, 0), R.string.gamepad_start_action_device_mode);
    private final transient Pin deviceDescriptorPin = new NotShowPin(new PinString(), R.string.gamepad_start_action_device);
    private final transient Pin deviceNamePin = new NotShowPin(new PinString(), R.string.gamepad_start_action_device_name);

    // 输出针脚默认半展开隐藏，完全展开或已连线时显示
    private final transient Pin buttonOutPin = new Pin(new PinString(), R.string.gamepad_start_action_button_out, true, false, true);
    private final transient Pin triggerOutPin = new Pin(new PinSingleSelect(R.array.gamepad_trigger_type, TRIGGER_PRESS), R.string.gamepad_start_action_trigger_out, true, false, true);
    private final transient Pin deviceOutPin = new Pin(new PinString(), R.string.gamepad_start_action_device_out, true, false, true);
    private final transient Pin codeOutPin = new Pin(new PinString(), R.string.gamepad_start_action_code_out, true, false, true);

    public GamepadStartAction() {
        super(ActionType.GAMEPAD_START);
        addPins(buttonPin, triggerPin, thresholdPin, deviceModePin, deviceDescriptorPin, deviceNamePin,
                buttonOutPin, triggerOutPin, deviceOutPin, codeOutPin);
    }

    public GamepadStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(buttonPin, triggerPin, thresholdPin, deviceModePin, deviceDescriptorPin, deviceNamePin,
                buttonOutPin, triggerOutPin, deviceOutPin, codeOutPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        GamepadEvent event = runnable.getGamepadInfo();
        if (event != null && event.button() != null) {
            buttonOutPin.getValue(PinString.class).setValue(event.button().getLabel(MainApplication.getInstance()));
            triggerOutPin.getValue(PinSingleSelect.class).setIndex(event.triggerType());
            GamepadDevice device = event.device();
            deviceOutPin.getValue(PinString.class).setValue(device == null ? "" : device.displayName());
            codeOutPin.getValue(PinString.class).setValue(event.button().getCode());
        }
        executeNext(runnable, executePin);
    }

    @Override
    public boolean ready() {
        return ready(TaskInfoSummary.getInstance().getGamepadInfo());
    }

    // 触发判定用事件快照：按键、触发方式、长按阈值与指定手柄逐项比对
    public boolean ready(GamepadEvent event) {
        if (event == null) return false;
        GamepadButton button = getButton();
        if (button == null || button != event.button()) return false;
        if (event.triggerType() != getTriggerType()) return false;
        if (getTriggerType() == TRIGGER_LONG_PRESS && event.holdMs() != getThresholdMs()) return false;
        if (isAnyDevice()) return true;

        GamepadDevice device = event.device();
        if (device == null) return false;
        String descriptor = getDeviceDescriptor();
        if (descriptor != null && !descriptor.isEmpty()) return descriptor.equals(device.descriptor());
        String name = getDeviceName();
        return name != null && !name.isEmpty() && name.equals(device.name());
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        // 未配置按键不算错误：卡片摘要已用提示色标出「请选择按键」，配好前只是不参与触发
        if (getButton() == null) return;
        if (isAnyDevice()) return;
        if (GamepadInputManager.getInstance().findConnected(getDeviceDescriptor(), getDeviceName()) == null) {
            result.addResult(ActionCheckResult.ResultType.WARNING, R.string.gamepad_start_action_check_disconnected);
        }
    }

    // 卡片摘要：按键 · 触发方式 · 设备
    public String getSummary() {
        MainApplication application = MainApplication.getInstance();
        GamepadButton button = getButton();
        if (button == null) return application.getString(R.string.gamepad_start_action_unset);
        String trigger;
        if (getTriggerType() == TRIGGER_LONG_PRESS) {
            trigger = application.getString(R.string.gamepad_start_action_long_press_format, getThresholdMs());
        } else {
            String[] triggers = application.getResources().getStringArray(R.array.gamepad_trigger_type);
            int index = Math.max(0, Math.min(triggers.length - 1, getTriggerType()));
            trigger = triggers[index];
        }
        String device;
        if (isAnyDevice()) {
            device = application.getString(R.string.gamepad_start_action_any_device);
        } else {
            String name = getDeviceName();
            device = name == null || name.isEmpty() ? application.getString(R.string.gamepad_start_action_device_unbound) : name;
        }
        return button.getLabel(application) + " · " + trigger + " · " + device;
    }

    public GamepadButton getButton() {
        return GamepadButton.fromCode(buttonPin.getValue(PinString.class).getValue());
    }

    public String getButtonCode() {
        String code = buttonPin.getValue(PinString.class).getValue();
        return code == null ? "" : code;
    }

    public int getTriggerType() {
        int index = triggerPin.getValue(PinSingleSelect.class).getIndex();
        return Math.max(TRIGGER_PRESS, Math.min(TRIGGER_LONG_PRESS, index));
    }

    public boolean isLongPressTrigger() {
        return getTriggerType() == TRIGGER_LONG_PRESS;
    }

    public int getThresholdMs() {
        Integer value = thresholdPin.getValue(PinInteger.class).getValue();
        if (value == null || value <= 0) return (int) GamepadStartActionDefaults.LONG_PRESS_MS;
        return value;
    }

    public boolean isAnyDevice() {
        return deviceModePin.getValue(PinSingleSelect.class).getIndex() == 0;
    }

    public String getDeviceDescriptor() {
        String descriptor = deviceDescriptorPin.getValue(PinString.class).getValue();
        return descriptor == null ? "" : descriptor;
    }

    public String getDeviceName() {
        String name = deviceNamePin.getValue(PinString.class).getValue();
        return name == null ? "" : name;
    }

    // 配置弹窗直接改这些针脚的值，保存/撤销仍走 PinValueCommand
    public Pin getButtonPin() {
        return buttonPin;
    }

    public Pin getTriggerPin() {
        return triggerPin;
    }

    public Pin getThresholdPin() {
        return thresholdPin;
    }

    public Pin getDeviceModePin() {
        return deviceModePin;
    }

    public Pin getDeviceDescriptorPin() {
        return deviceDescriptorPin;
    }

    public Pin getDeviceNamePin() {
        return deviceNamePin;
    }

    // 动作只依赖常量，不在构造期读 Android 资源，便于契约测试反射实例化
    private static final class GamepadStartActionDefaults {
        static final long LONG_PRESS_MS = 500L;
    }
}
