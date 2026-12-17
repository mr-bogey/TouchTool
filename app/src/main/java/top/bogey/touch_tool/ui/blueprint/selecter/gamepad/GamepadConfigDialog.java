package top.bogey.touch_tool.ui.blueprint.selecter.gamepad;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.hardware.input.InputManager;
import android.util.Size;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.start.GamepadStartAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.DialogGamepadConfigBinding;
import top.bogey.touch_tool.ui.blueprint.card.GamepadActionCard;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.gamepad.GamepadButton;
import top.bogey.touch_tool.utils.gamepad.GamepadDevice;
import top.bogey.touch_tool.utils.gamepad.GamepadEvent;
import top.bogey.touch_tool.utils.gamepad.GamepadInputManager;
import top.bogey.touch_tool.utils.gamepad.GamepadWindowCallback;

/**
 * 手柄配置弹窗：设备范围、按键列表（手动选 / 录入）、触发方式与长按阈值。
 * 弹窗内修改先存草稿，点保存才写回卡片针脚（走 PinValueCommand 撤销）；
 * 录入与测试共用 GamepadInputManager 会话，弹窗窗口的 Window.Callback 负责接管按键与轴事件。
 */
public class GamepadConfigDialog {
    // 当前打开的弹窗：Activity 自己处理旋转，需要主动通知重算窗口尺寸
    private static GamepadConfigDialog active;

    private final Context context;
    private final Task task;
    private final GamepadStartAction action;
    private final GamepadActionCard card;
    private final DialogGamepadConfigBinding binding;
    private final GamepadKeyAdapter adapter = new GamepadKeyAdapter(this::onKeySelected);

    private AlertDialog dialog;

    // 草稿状态：保存时才写回动作配置
    private String buttonCode;
    private int triggerIndex;
    private int thresholdMs;
    private boolean anyDevice;
    private String deviceDescriptor;
    private String deviceName;

    private List<GamepadDevice> devices = new ArrayList<>();
    private boolean recording;
    private boolean testing;
    private boolean syncingUi;
    private final Runnable deviceObserver = this::refreshDevices;

    public static void show(Context context, Task task, GamepadStartAction action, GamepadActionCard card) {
        if (context == null || task == null || action == null) return;
        new GamepadConfigDialog(context, task, action, card).show();
    }

    public static void notifyConfigurationChanged() {
        GamepadConfigDialog dialog = active;
        if (dialog == null || dialog.dialog == null || !dialog.dialog.isShowing()) return;
        // 弹窗窗口在旋转后不会自动按新方向重算宽高：带着草稿重建一个，避免窄高窗口把表单裁掉
        Draft draft = dialog.captureDraft();
        Context context = dialog.context;
        Task task = dialog.task;
        GamepadStartAction action = dialog.action;
        GamepadActionCard card = dialog.card;
        dialog.dialog.dismiss();
        GamepadConfigDialog next = new GamepadConfigDialog(context, task, action, card);
        next.applyDraft(draft);
        new Handler(Looper.getMainLooper()).postDelayed(next::show, 120);
    }

    private GamepadConfigDialog(Context context, Task task, GamepadStartAction action, GamepadActionCard card) {
        this.context = context;
        this.task = task;
        this.action = action;
        this.card = card;
        this.binding = DialogGamepadConfigBinding.inflate(LayoutInflater.from(context));

        String code = action.getButtonCode();
        buttonCode = code.isEmpty() ? null : code;
        triggerIndex = action.getTriggerType();
        thresholdMs = action.getThresholdMs();
        anyDevice = action.isAnyDevice();
        deviceDescriptor = action.getDeviceDescriptor();
        deviceName = action.getDeviceName();
    }

    private void show() {
        setupUi();

        dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.gamepad_dialog_title)
                .setView(binding.getRoot())
                .setPositiveButton(R.string.gamepad_dialog_save, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> save());
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> dialog.dismiss());
        });
        dialog.setOnDismissListener(d -> {
            stopCapture();
            GamepadInputManager.getInstance().removeDeviceObserver(deviceObserver);
            if (active == this) active = null;
        });
        dialog.show();
        active = this;
        // 弹窗是独立 Window：在这里接管匹配的手柄输入，Activity 层的分发不受影响
        GamepadWindowCallback.install(dialog.getWindow());
        GamepadInputManager.getInstance().addDeviceObserver(deviceObserver);
        resizeDialog();
    }

    private void resizeDialog() {
        Window window = dialog.getWindow();
        if (window == null) return;
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        // 用当前方向的 displayMetrics：getDefaultDisplay().getRealSize() 在这台机器上旋转后仍返回竖屏尺寸
        android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        Size screen = new Size(metrics.widthPixels, metrics.heightPixels);
        boolean landscape = context.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        int width = Math.min(screen.getWidth() - (int) DisplayUtil.dp2px(context, 32),
                (int) DisplayUtil.dp2px(context, landscape ? 720 : 420));
        window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        // 按键列表要能回收复用，给固定可视高度；整体内容仍可滚动
        int listHeight = (int) Math.min(DisplayUtil.dp2px(context, landscape ? 340 : 220),
                screen.getHeight() * (landscape ? 0.42f : 0.24f));
        DisplayUtil.setViewHeight(binding.keyList, listHeight);
    }

    private Draft captureDraft() {
        Draft draft = new Draft();
        draft.buttonCode = buttonCode;
        draft.triggerIndex = triggerIndex;
        draft.thresholdMs = thresholdMs;
        draft.anyDevice = anyDevice;
        draft.deviceDescriptor = deviceDescriptor;
        draft.deviceName = deviceName;
        return draft;
    }

    private void applyDraft(Draft draft) {
        if (draft == null) return;
        buttonCode = draft.buttonCode;
        triggerIndex = draft.triggerIndex;
        thresholdMs = draft.thresholdMs;
        anyDevice = draft.anyDevice;
        deviceDescriptor = draft.deviceDescriptor;
        deviceName = draft.deviceName;
    }

    private static final class Draft {
        String buttonCode;
        int triggerIndex;
        int thresholdMs;
        boolean anyDevice;
        String deviceDescriptor;
        String deviceName;
    }

    private void setupUi() {
        binding.keyList.setAdapter(adapter);

        syncingUi = true;
        binding.modeGroup.check(anyDevice ? R.id.modeAny : R.id.modeSpecific);
        binding.triggerGroup.check(switch (triggerIndex) {
            case GamepadStartAction.TRIGGER_RELEASE -> R.id.triggerRelease;
            case GamepadStartAction.TRIGGER_LONG_PRESS -> R.id.triggerLongPress;
            default -> R.id.triggerPress;
        });
        binding.thresholdEdit.setText(String.valueOf(thresholdMs));
        syncingUi = false;

        binding.modeGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (syncingUi || !isChecked) return;
            anyDevice = checkedId == R.id.modeAny;
            updateDeviceSection();
            refreshKeyRows();
            refreshSelectedKey();
        });

        binding.triggerGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (syncingUi || !isChecked) return;
            triggerIndex = checkedId == R.id.triggerRelease ? GamepadStartAction.TRIGGER_RELEASE
                    : checkedId == R.id.triggerLongPress ? GamepadStartAction.TRIGGER_LONG_PRESS
                    : GamepadStartAction.TRIGGER_PRESS;
            updateThresholdVisibility();
            refreshSelectedKey();
            if (triggerIndex == GamepadStartAction.TRIGGER_LONG_PRESS) {
                scrollToView(binding.thresholdBox);
            }
        });

        binding.pickDeviceButton.setOnClickListener(v -> showDevicePicker());
        binding.recordButton.setOnClickListener(v -> toggleRecording());
        binding.testButton.setOnClickListener(v -> toggleTesting());

        updateThresholdVisibility();
        refreshDevices();
        refreshSelectedKey();
        updateCaptureButtons();
    }

    // ===== 状态刷新 =====

    private void refreshDevices() {
        if (dialog != null && !dialog.isShowing()) return;
        devices = GamepadInputManager.getInstance().queryDevices();
        updateDeviceSection();
        refreshKeyRows();
        // 录入中途断连：结束会话并提示，避免一直等一个不会到来的按键
        if (recording) {
            boolean lost = anyDevice ? devices.isEmpty()
                    : !deviceDescriptor.isEmpty() && findConnectedDraft() == null;
            if (lost) {
                stopCapture();
                binding.captureStatus.setVisibility(View.VISIBLE);
                binding.captureStatus.setText(devices.isEmpty()
                        ? R.string.gamepad_dialog_device_none : R.string.gamepad_dialog_device_missing);
            }
        }
    }

    private void updateDeviceSection() {
        binding.deviceRow.setVisibility(anyDevice ? View.GONE : View.VISIBLE);
        binding.pickDeviceButton.setEnabled(!devices.isEmpty());
        binding.deviceText.setText(deviceName == null || deviceName.isEmpty()
                ? context.getString(R.string.gamepad_start_action_device_unbound) : deviceName);

        String hint = null;
        if (!anyDevice) {
            if (devices.isEmpty()) {
                hint = context.getString(R.string.gamepad_dialog_device_none);
            } else if (!deviceDescriptor.isEmpty() || !deviceName.isEmpty()) {
                if (findConnectedDraft() == null) hint = context.getString(R.string.gamepad_dialog_device_missing);
            }
        }
        binding.deviceHint.setText(hint);
        binding.deviceHint.setVisibility(hint == null ? View.GONE : View.VISIBLE);
    }

    private void refreshSelectedKey() {
        GamepadButton button = GamepadButton.fromCode(buttonCode);
        if (button == null) {
            binding.selectedKeyText.setText(R.string.gamepad_start_action_unset);
            return;
        }
        StringBuilder builder = new StringBuilder(button.getLabel(context));
        builder.append(' ').append(triggerLabel(triggerIndex));
        if (triggerIndex == GamepadStartAction.TRIGGER_LONG_PRESS) {
            builder.append(' ').append(thresholdMs).append("ms");
        }
        builder.append('\n').append(button.getHint(context));
        binding.selectedKeyText.setText(builder);
    }

    private void updateThresholdVisibility() {
        binding.thresholdBox.setVisibility(triggerIndex == GamepadStartAction.TRIGGER_LONG_PRESS ? View.VISIBLE : View.GONE);
    }

    private void refreshKeyRows() {
        List<GamepadKeyAdapter.Row> rows = new ArrayList<>();
        GamepadButton.Group currentGroup = null;
        android.view.InputDevice device = connectedInputDevice();
        for (GamepadButton button : GamepadButton.values()) {
            if (button.getGroup() != currentGroup) {
                currentGroup = button.getGroup();
                rows.add(GamepadKeyAdapter.Row.header(context.getString(button.getGroupLabelRes())));
            }
            boolean available = isAvailable(button, device);
            String hint = button.getHint(context);
            if (!available) hint = hint + " · " + context.getString(R.string.gamepad_dialog_key_unavailable);
            rows.add(GamepadKeyAdapter.Row.key(button.getCode(), button.getLabel(context), hint,
                    button.getCode().equals(buttonCode), available));
        }
        adapter.submitList(rows);
    }

    // ===== 录入 / 测试 =====

    private void toggleRecording() {
        if (recording) {
            stopCapture();
            return;
        }
        startCapture(true);
    }

    private void toggleTesting() {
        if (testing) {
            stopCapture();
            return;
        }
        startCapture(false);
    }

    private void startCapture(boolean record) {
        stopCapture();
        recording = record;
        testing = !record;
        binding.captureStatus.setVisibility(View.VISIBLE);
        binding.captureStatus.setText(record ? R.string.gamepad_dialog_recording : R.string.gamepad_dialog_test_hint);
        updateCaptureButtons();
        GamepadInputManager.getInstance().beginCapture(captureListener);
    }

    private void stopCapture() {
        if (!recording && !testing) return;
        recording = false;
        testing = false;
        GamepadInputManager.getInstance().endCapture();
        updateCaptureButtons();
    }

    private void updateCaptureButtons() {
        if (binding == null) return;
        binding.recordButton.setText(recording ? R.string.gamepad_dialog_record_cancel : R.string.gamepad_dialog_record);
        binding.testButton.setText(testing ? R.string.gamepad_dialog_test_stop : R.string.gamepad_dialog_test);
    }

    private final GamepadInputManager.CaptureListener captureListener = new GamepadInputManager.CaptureListener() {
        @Override
        public void onCaptureEvent(GamepadEvent event) {
            if (event == null || event.button() == null) return;
            if (recording) {
                if (event.kind() != GamepadEvent.Kind.PRESS) return;
                buttonCode = event.button().getCode();
                if (!anyDevice && deviceDescriptor.isEmpty() && event.device() != null) {
                    deviceDescriptor = event.device().descriptor() == null ? "" : event.device().descriptor();
                    deviceName = event.device().displayName();
                }
                stopCapture();
                refreshDevices();
                refreshSelectedKey();
                binding.captureStatus.setVisibility(View.VISIBLE);
                binding.captureStatus.setText(context.getString(R.string.gamepad_dialog_recorded,
                        event.button().getLabel(context), deviceText(event)));
            } else if (testing) {
                binding.captureStatus.setVisibility(View.VISIBLE);
                binding.captureStatus.setText(context.getString(R.string.gamepad_dialog_test_hit,
                        deviceText(event), event.button().getLabel(context), triggerLabel(event.kind().ordinal())));
            }
        }

        @Override
        public void onCaptureAnalog(GamepadDevice device, GamepadButton button, float value) {
            if (!testing || button == null) return;
            binding.captureStatus.setVisibility(View.VISIBLE);
            binding.captureStatus.setText(context.getString(R.string.gamepad_dialog_test_analog,
                    deviceText(device), button.getLabel(context), value));
        }

        @Override
        public void onCaptureTimeout() {
            if (!recording && !testing) return;
            binding.captureStatus.setVisibility(View.VISIBLE);
            binding.captureStatus.setText(R.string.gamepad_dialog_record_timeout);
            if (recording) stopCapture();
        }

        @Override
        public void onDevicesChanged(List<GamepadDevice> list) {
            if (dialog == null || !dialog.isShowing()) return;
            devices = list;
            updateDeviceSection();
            refreshKeyRows();
        }
    };

    private String deviceText(GamepadEvent event) {
        return event.device() == null ? context.getString(R.string.gamepad_device_unknown) : deviceText(event.device());
    }

    private String deviceText(GamepadDevice device) {
        if (device == null) return context.getString(R.string.gamepad_device_unknown);
        String name = device.displayName();
        return name.isEmpty() ? context.getString(R.string.gamepad_device_unknown) : name;
    }

    // ===== 设备选择 =====

    private void showDevicePicker() {
        if (devices.isEmpty()) {
            Toast.makeText(context, R.string.gamepad_dialog_device_none, Toast.LENGTH_SHORT).show();
            return;
        }
        String[] names = new String[devices.size()];
        int checked = -1;
        GamepadDevice draft = new GamepadDevice(-1, deviceDescriptor, deviceName);
        for (int i = 0; i < devices.size(); i++) {
            GamepadDevice device = devices.get(i);
            names[i] = deviceText(device);
            if (device.sameDevice(draft)) checked = i;
        }
        final int checkedIndex = checked;
        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.gamepad_dialog_device_pick)
                .setSingleChoiceItems(names, checkedIndex, (picker, which) -> {
                    GamepadDevice device = devices.get(which);
                    deviceDescriptor = device.descriptor() == null ? "" : device.descriptor();
                    deviceName = device.displayName();
                    anyDevice = false;
                    syncingUi = true;
                    binding.modeGroup.check(R.id.modeSpecific);
                    syncingUi = false;
                    updateDeviceSection();
                    refreshKeyRows();
                    refreshSelectedKey();
                    picker.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private GamepadDevice findConnectedDraft() {
        GamepadDevice draft = new GamepadDevice(-1, deviceDescriptor, deviceName);
        for (GamepadDevice device : devices) {
            if (device.sameDevice(draft)) return device;
        }
        return null;
    }

    private android.view.InputDevice connectedInputDevice() {
        if (anyDevice || (deviceDescriptor.isEmpty() && deviceName.isEmpty())) return null;
        InputManager manager = (InputManager) context.getSystemService(Context.INPUT_SERVICE);
        if (manager == null) return null;
        for (int id : manager.getInputDeviceIds()) {
            android.view.InputDevice device = manager.getInputDevice(id);
            if (device == null) continue;
            if (!deviceDescriptor.isEmpty() && deviceDescriptor.equals(device.getDescriptor())) return device;
            if (deviceDescriptor.isEmpty() && deviceName.equals(device.getName())) return device;
        }
        return null;
    }

    // 指定手柄在线时按能力标注按键；不在线或任意手柄时不做能力过滤
    private boolean isAvailable(GamepadButton button, android.view.InputDevice device) {
        if (device == null) return true;
        switch (button.getKind()) {
            case STICK_DIRECTION -> {
                if (button.isLeftStickKey()) {
                    return device.getMotionRange(MotionEvent.AXIS_X) != null
                            || device.getMotionRange(MotionEvent.AXIS_Y) != null;
                }
                return device.getMotionRange(MotionEvent.AXIS_Z) != null
                        || device.getMotionRange(MotionEvent.AXIS_RZ) != null;
            }
            case TRIGGER -> {
                if (button.getKeyCodes().length > 0 && device.hasKeys(button.getKeyCodes())[0]) return true;
                for (int axis : button.getTriggerAxes()) {
                    if (device.getMotionRange(axis) != null) return true;
                }
                return false;
            }
            case DPAD -> {
                if (button.getKeyCodes().length > 0 && device.hasKeys(button.getKeyCodes())[0]) return true;
                return device.getMotionRange(MotionEvent.AXIS_HAT_X) != null
                        || device.getMotionRange(MotionEvent.AXIS_HAT_Y) != null;
            }
            default -> {
                return button.getKeyCodes().length > 0 && device.hasKeys(button.getKeyCodes())[0];
            }
        }
    }

    // ===== 保存 =====

    private void save() {
        binding.validationText.setVisibility(View.GONE);
        binding.thresholdBox.setError(null);
        if (buttonCode == null) {
            showValidation(R.string.gamepad_dialog_button_required);
            return;
        }
        if (!anyDevice && deviceDescriptor.isEmpty() && deviceName.isEmpty()) {
            showValidation(R.string.gamepad_dialog_device_required);
            return;
        }
        if (triggerIndex == GamepadStartAction.TRIGGER_LONG_PRESS) {
            Integer parsed = parseThreshold();
            if (parsed == null) {
                binding.thresholdBox.setError(context.getString(R.string.gamepad_dialog_threshold_invalid));
                return;
            }
            thresholdMs = parsed;
        }

        stopCapture();

        applyString(action.getButtonPin(), buttonCode);
        applySelectIndex(action.getTriggerPin(), triggerIndex);
        applyInteger(action.getThresholdPin(), thresholdMs);
        applySelectIndex(action.getDeviceModePin(), anyDevice ? 0 : 1);
        applyString(action.getDeviceDescriptorPin(), anyDevice || deviceDescriptor == null ? "" : deviceDescriptor);
        applyString(action.getDeviceNamePin(), anyDevice || deviceName == null ? "" : deviceName);

        if (card != null) {
            card.refreshCardInfo();
            card.check();
        }
        task.save();
        dialog.dismiss();
    }

    private Integer parseThreshold() {
        TextInputEditText edit = binding.thresholdEdit;
        String text = edit.getText() == null ? "" : edit.getText().toString().trim();
        try {
            int value = Integer.parseInt(text);
            if (value < 100 || value > 5000) return null;
            return value;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void showValidation(int message) {
        binding.validationText.setText(message);
        binding.validationText.setVisibility(View.VISIBLE);
        scrollToView(binding.validationText);
    }

    // 滚到目标控件：横屏是双栏，getTop 只是列内坐标，需累加到 ScrollView 子布局的坐标系
    private void scrollToView(View target) {
        binding.scroll.post(() -> {
            int top = 0;
            View view = target;
            while (view != null && view != binding.scroll) {
                top += view.getTop();
                if (!(view.getParent() instanceof View parent)) break;
                view = parent;
            }
            binding.scroll.smoothScrollTo(0, Math.max(0, top - (int) DisplayUtil.dp2px(context, 16)));
        });
    }

    private void applyString(Pin pin, String value) {
        String safe = value == null ? "" : value;
        PinString current = pin.getValue(PinString.class);
        if (current != null && safe.equals(current.getValue())) return;
        applyPin(pin, new PinString(safe));
    }

    private void applySelectIndex(Pin pin, int index) {
        PinSingleSelect current = pin.getValue(PinSingleSelect.class);
        if (current == null || current.getIndex() == index) return;
        PinSingleSelect next = (PinSingleSelect) current.copy();
        next.setIndex(index);
        applyPin(pin, next);
    }

    private void applyInteger(Pin pin, int value) {
        PinInteger current = pin.getValue(PinInteger.class);
        if (current != null && Integer.valueOf(value).equals(current.getValue())) return;
        applyPin(pin, new PinInteger(value));
    }

    // 写回针脚并记录撤销：值变化才产生命令
    private void applyPin(Pin pin, PinBase next) {
        PinBase before = pin.getValue() == null ? null : pin.getValue().copy();
        pin.setValue(task, next.copy());
        PinBase after = pin.getValue() == null ? null : pin.getValue().copy();
        if (card != null) card.recordPinValue(pin, before, after);
    }

    // ===== 列表交互 =====

    private void onKeySelected(GamepadKeyAdapter.Row row) {
        if (row == null || row.code() == null) return;
        buttonCode = row.code();
        binding.captureStatus.setVisibility(View.GONE);
        refreshSelectedKey();
        refreshKeyRows();
    }

    private String triggerLabel(int index) {
        String[] triggers = context.getResources().getStringArray(R.array.gamepad_trigger_type);
        return triggers[Math.max(0, Math.min(triggers.length - 1, index))];
    }
}
