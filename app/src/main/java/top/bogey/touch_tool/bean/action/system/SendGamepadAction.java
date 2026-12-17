package top.bogey.touch_tool.bean.action.system;

import android.content.pm.ApplicationInfo;
import android.view.Display;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotShowPin;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.DisplayCapability;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.service.display.WindowTaskInfo;
import top.bogey.touch_tool.utils.gamepad.GamepadButton;
import top.bogey.touch_tool.utils.gamepad.UhidGamepadProtocol;

/**
 * 把有界的按键/摇杆输入发送到任务所在的虚拟屏。
 * 优先使用可枚举的 UHID 虚拟手柄；只检查事件来源的应用可走 SOURCE_GAMEPAD 注入兼容通道。
 */
public class SendGamepadAction extends ExecuteAction {
    public static final int MODE_TAP = 0;
    public static final int MODE_STICK = 1;
    public static final int CHANNEL_AUTO = 0;
    public static final int CHANNEL_UHID = 1;
    public static final int CHANNEL_INJECT = 2;

    // 顺序必须与 R.array.gamepad_send_button 一致；用枚举做运行时映射，避免本地化值参与持久化
    private static final GamepadButton[] SEND_BUTTONS = {
            GamepadButton.BUTTON_SOUTH,
            GamepadButton.BUTTON_EAST,
            GamepadButton.BUTTON_WEST,
            GamepadButton.BUTTON_NORTH,
            GamepadButton.DPAD_UP,
            GamepadButton.DPAD_DOWN,
            GamepadButton.DPAD_LEFT,
            GamepadButton.DPAD_RIGHT,
            GamepadButton.SHOULDER_LEFT,
            GamepadButton.SHOULDER_RIGHT,
            GamepadButton.TRIGGER_LEFT,
            GamepadButton.TRIGGER_RIGHT,
            GamepadButton.STICK_LEFT,
            GamepadButton.STICK_RIGHT,
            GamepadButton.START,
            GamepadButton.SELECT
    };

    private final transient Pin modePin = new Pin(new PinSingleSelect(R.array.gamepad_send_mode, MODE_TAP),
            R.string.gamepad_send_action_mode);
    private final transient Pin buttonPin = new Pin(new PinSingleSelect(R.array.gamepad_send_button, 0),
            R.string.gamepad_send_action_button);
    private final transient Pin buttonCodePin = new NotShowPin(new PinString(),
            R.string.gamepad_send_action_button);
    private final transient Pin xPin = new Pin(new PinFloat(0f), R.string.gamepad_send_action_x, false, false, true);
    private final transient Pin yPin = new Pin(new PinFloat(0f), R.string.gamepad_send_action_y, false, false, true);
    private final transient Pin durationPin = new Pin(new PinInteger(80), R.string.gamepad_send_action_duration);
    private final transient Pin channelPin = new Pin(new PinSingleSelect(R.array.gamepad_send_channel, CHANNEL_AUTO),
            R.string.gamepad_send_action_channel, false, false, true);
    private final transient Pin failOutPin = new Pin(new top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute(),
            R.string.gamepad_send_action_fail_out, true);
    private final transient Pin successPin = new Pin(new PinBoolean(), R.string.gamepad_send_action_success, true);
    private final transient Pin failPin = new Pin(new PinBoolean(), R.string.gamepad_send_action_fail, true);
    private final transient Pin reasonPin = new Pin(new PinString(), R.string.gamepad_send_action_reason, true);

    private transient boolean syncingCode;

    public SendGamepadAction() {
        super(ActionType.SEND_GAMEPAD_INPUT);
        addPins(modePin, buttonPin, buttonCodePin, xPin, yPin, durationPin, channelPin,
                failOutPin, successPin, failPin, reasonPin);
    }

    public SendGamepadAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(modePin, buttonPin, buttonCodePin, xPin, yPin, durationPin, channelPin,
                failOutPin, successPin, failPin, reasonPin);
        syncLabelFromCode();
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinSingleSelect mode = getPinValue(runnable, modePin);
        PinSingleSelect channel = getPinValue(runnable, channelPin);
        PinSingleSelect button = getPinValue(runnable, buttonPin);
        PinInteger duration = getPinValue(runnable, durationPin);
        PinFloat x = getPinValue(runnable, xPin);
        PinFloat y = getPinValue(runnable, yPin);
        int durationMs = Math.max(20, Math.min(2000, duration.getValue()));
        GamepadButton target = resolveButton(button.getIndex());

        int displayId;
        try {
            displayId = runnable.requireDisplay();
        } catch (Throwable e) {
            finish(runnable, false, MainApplication.getInstance().getString(R.string.gamepad_send_action_no_display));
            return;
        }
        if (displayId == Display.DEFAULT_DISPLAY) {
            finish(runnable, false, MainApplication.getInstance().getString(R.string.gamepad_send_action_no_display));
            return;
        }
        IDisplayService service = DisplayCapability.displayService();
        if (service == null) {
            finish(runnable, false, MainApplication.getInstance().getString(R.string.gamepad_send_action_no_channel));
            return;
        }
        String caps = service.gamepadCapabilities();
        boolean hasUhid = caps.contains("uhid=1");
        boolean hasAssoc = caps.contains("assoc=1");
        boolean hasInject = caps.contains("inject=1");
        boolean stick = mode.getIndex() == MODE_STICK;

        int chosen = channel.getIndex();
        if (chosen == CHANNEL_AUTO) {
            if (hasUhid && (stick || hasAssoc)) chosen = CHANNEL_UHID;
            else if (!stick && hasInject) chosen = CHANNEL_INJECT;
            else chosen = CHANNEL_UHID;
        }

        if (chosen == CHANNEL_INJECT) {
            if (stick) {
                finish(runnable, false, MainApplication.getInstance().getString(R.string.gamepad_send_action_inject_stick));
                return;
            }
            if (!hasInject) {
                finish(runnable, false, MainApplication.getInstance().getString(R.string.gamepad_send_action_no_channel));
                return;
            }
            int targetUid = targetUid(service, displayId);
            boolean ok = service.injectGamepadKey(displayId, target.getKeyCodes()[0], durationMs, targetUid);
            finish(runnable, ok, ok ? "" : MainApplication.getInstance().getString(R.string.gamepad_send_action_inject_failed));
            return;
        }

        // 虚拟手柄：打开失败时按通道能力回退到注入（仅按键）
        String error = service.openGamepad(displayId, UhidGamepadProtocol.NAME_PREFIX + " " + displayId);
        if (!error.isEmpty()) {
            if (!stick && hasInject) {
                int targetUid = targetUid(service, displayId);
                boolean ok = service.injectGamepadKey(displayId, target.getKeyCodes()[0], durationMs, targetUid);
                finish(runnable, ok, ok ? "" : MainApplication.getInstance().getString(R.string.gamepad_send_action_uhid_failed, error));
                return;
            }
            finish(runnable, false, MainApplication.getInstance().getString(R.string.gamepad_send_action_uhid_failed, error));
            return;
        }

        int mask = stick ? 0 : UhidGamepadProtocol.canonicalMask(target);
        float lx = stick ? clamp(x.getValue()) : 0f;
        float ly = stick ? clamp(y.getValue()) : 0f;
        boolean sent = service.sendGamepad(displayId, mask, lx, ly, 0f, 0f, 0f, 0f);
        if (!sent) {
            finish(runnable, false, MainApplication.getInstance().getString(R.string.gamepad_send_action_send_failed));
            return;
        }
        boolean interrupted = hold(runnable, durationMs);
        // 无论是否被停止，都必须释放按键/回中，避免目标游戏卡住输入
        boolean released = service.sendGamepad(displayId, 0, 0f, 0f, 0f, 0f, 0f, 0f);
        if (!released) {
            finish(runnable, false, MainApplication.getInstance().getString(R.string.gamepad_send_action_send_failed));
            return;
        }
        if (interrupted) {
            reasonPin.getValue(PinString.class).setValue(
                    MainApplication.getInstance().getString(R.string.gamepad_send_action_stopped));
            return;
        }
        finish(runnable, true, "");
    }

    private boolean hold(TaskRunnable runnable, int durationMs) {
        long deadline = System.currentTimeMillis() + durationMs;
        while (System.currentTimeMillis() < deadline) {
            if (runnable.isCurrentInterrupt()) return true;
            try {
                Thread.sleep(Math.min(30, Math.max(1, deadline - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return true;
            }
        }
        return runnable.isCurrentInterrupt();
    }

    private void finish(TaskRunnable runnable, boolean success, String reason) {
        successPin.getValue(PinBoolean.class).setValue(success);
        failPin.getValue(PinBoolean.class).setValue(!success);
        reasonPin.getValue(PinString.class).setValue(reason == null ? "" : reason);
        executeNext(runnable, success ? outPin : failOutPin);
    }

    private int targetUid(IDisplayService service, int displayId) {
        try {
            WindowTaskInfo info = service.topWindowTask(displayId);
            if (info == null || info.packageName == null) return -1;
            ApplicationInfo appInfo = MainApplication.getInstance().getPackageManager()
                    .getApplicationInfo(info.packageName, 0);
            return appInfo.uid;
        } catch (Throwable e) {
            return -1;
        }
    }

    private GamepadButton resolveButton(int index) {
        String code = buttonCodePin.getValue(PinString.class).getValue();
        GamepadButton fromCode = GamepadButton.fromCode(code);
        if (fromCode != null) return fromCode;
        return SEND_BUTTONS[Math.max(0, Math.min(SEND_BUTTONS.length - 1, index))];
    }

    // 旧存档只有下拉文字时，按当前文案反推代码；之后由代码为准，切换语言也不会丢按键
    private void syncLabelFromCode() {
        String code = buttonCodePin.getValue(PinString.class).getValue();
        int index = indexOf(code);
        if (index < 0) {
            index = buttonPin.getValue(PinSingleSelect.class).getIndex();
            code = SEND_BUTTONS[Math.max(0, Math.min(SEND_BUTTONS.length - 1, index))].getCode();
            buttonCodePin.getValue(PinString.class).setValue(code);
        }
        syncingCode = true;
        buttonPin.getValue(PinSingleSelect.class).setIndex(index);
        syncingCode = false;
    }

    @Override
    public void onValueUpdated(top.bogey.touch_tool.bean.task.Task task, Pin origin, PinBase value) {
        super.onValueUpdated(task, origin, value);
        if (syncingCode || origin != buttonPin) return;
        int index = buttonPin.getValue(PinSingleSelect.class).getIndex();
        GamepadButton button = SEND_BUTTONS[Math.max(0, Math.min(SEND_BUTTONS.length - 1, index))];
        buttonCodePin.getValue(PinString.class).setValue(button.getCode());
    }

    private static int indexOf(String code) {
        if (code == null || code.isEmpty()) return -1;
        for (int i = 0; i < SEND_BUTTONS.length; i++) {
            if (SEND_BUTTONS[i].getCode().equals(code)) return i;
        }
        return -1;
    }

    private static float clamp(float value) {
        return Math.max(-1f, Math.min(1f, value));
    }

    public Pin getModePin() {
        return modePin;
    }

    public Pin getButtonPin() {
        return buttonPin;
    }

    public Pin getButtonCodePin() {
        return buttonCodePin;
    }

    public Pin getXPin() {
        return xPin;
    }

    public Pin getYPin() {
        return yPin;
    }

    public Pin getDurationPin() {
        return durationPin;
    }

    public Pin getChannelPin() {
        return channelPin;
    }
}
