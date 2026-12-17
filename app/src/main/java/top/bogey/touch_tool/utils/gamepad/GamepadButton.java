package top.bogey.touch_tool.utils.gamepad;

import android.content.Context;
import android.view.KeyEvent;

import androidx.annotation.StringRes;

import java.util.HashMap;
import java.util.Map;

import top.bogey.touch_tool.R;

/**
 * 手柄按键目录：持久化用逻辑值（枚举名），运行期再按设备能力映射到键码与轴。
 * 面键按物理位置命名：KEYCODE_BUTTON_A 恒为下方键，Switch 布局印着 B 的下方键同样是 BUTTON_SOUTH。
 */
public enum GamepadButton {
    BUTTON_SOUTH(Group.FACE, Kind.DIGITAL, new int[]{KeyEvent.KEYCODE_BUTTON_A}, null,
            R.string.gamepad_key_south_label, R.string.gamepad_key_south_hint),
    BUTTON_EAST(Group.FACE, Kind.DIGITAL, new int[]{KeyEvent.KEYCODE_BUTTON_B}, null,
            R.string.gamepad_key_east_label, R.string.gamepad_key_east_hint),
    BUTTON_WEST(Group.FACE, Kind.DIGITAL, new int[]{KeyEvent.KEYCODE_BUTTON_X}, null,
            R.string.gamepad_key_west_label, R.string.gamepad_key_west_hint),
    BUTTON_NORTH(Group.FACE, Kind.DIGITAL, new int[]{KeyEvent.KEYCODE_BUTTON_Y}, null,
            R.string.gamepad_key_north_label, R.string.gamepad_key_north_hint),

    DPAD_UP(Group.DPAD, Kind.DPAD, new int[]{KeyEvent.KEYCODE_DPAD_UP}, null,
            R.string.gamepad_key_dpad_up_label, R.string.gamepad_key_dpad_up_hint),
    DPAD_DOWN(Group.DPAD, Kind.DPAD, new int[]{KeyEvent.KEYCODE_DPAD_DOWN}, null,
            R.string.gamepad_key_dpad_down_label, R.string.gamepad_key_dpad_down_hint),
    DPAD_LEFT(Group.DPAD, Kind.DPAD, new int[]{KeyEvent.KEYCODE_DPAD_LEFT}, null,
            R.string.gamepad_key_dpad_left_label, R.string.gamepad_key_dpad_left_hint),
    DPAD_RIGHT(Group.DPAD, Kind.DPAD, new int[]{KeyEvent.KEYCODE_DPAD_RIGHT}, null,
            R.string.gamepad_key_dpad_right_label, R.string.gamepad_key_dpad_right_hint),

    SHOULDER_LEFT(Group.SHOULDER, Kind.DIGITAL, new int[]{KeyEvent.KEYCODE_BUTTON_L1}, null,
            R.string.gamepad_key_shoulder_left_label, R.string.gamepad_key_shoulder_left_hint),
    SHOULDER_RIGHT(Group.SHOULDER, Kind.DIGITAL, new int[]{KeyEvent.KEYCODE_BUTTON_R1}, null,
            R.string.gamepad_key_shoulder_right_label, R.string.gamepad_key_shoulder_right_hint),
    TRIGGER_LEFT(Group.SHOULDER, Kind.TRIGGER, new int[]{KeyEvent.KEYCODE_BUTTON_L2},
            new int[]{android.view.MotionEvent.AXIS_LTRIGGER, android.view.MotionEvent.AXIS_BRAKE},
            R.string.gamepad_key_trigger_left_label, R.string.gamepad_key_trigger_left_hint),
    TRIGGER_RIGHT(Group.SHOULDER, Kind.TRIGGER, new int[]{KeyEvent.KEYCODE_BUTTON_R2},
            new int[]{android.view.MotionEvent.AXIS_RTRIGGER, android.view.MotionEvent.AXIS_GAS},
            R.string.gamepad_key_trigger_right_label, R.string.gamepad_key_trigger_right_hint),

    STICK_LEFT(Group.STICK, Kind.DIGITAL, new int[]{KeyEvent.KEYCODE_BUTTON_THUMBL}, null,
            R.string.gamepad_key_stick_left_label, R.string.gamepad_key_stick_left_hint),
    STICK_RIGHT(Group.STICK, Kind.DIGITAL, new int[]{KeyEvent.KEYCODE_BUTTON_THUMBR}, null,
            R.string.gamepad_key_stick_right_label, R.string.gamepad_key_stick_right_hint),
    STICK_LEFT_UP(Group.STICK, Kind.STICK_DIRECTION, null, null,
            R.string.gamepad_key_stick_left_up_label, R.string.gamepad_key_stick_left_up_hint),
    STICK_LEFT_DOWN(Group.STICK, Kind.STICK_DIRECTION, null, null,
            R.string.gamepad_key_stick_left_down_label, R.string.gamepad_key_stick_left_down_hint),
    STICK_LEFT_LEFT(Group.STICK, Kind.STICK_DIRECTION, null, null,
            R.string.gamepad_key_stick_left_left_label, R.string.gamepad_key_stick_left_left_hint),
    STICK_LEFT_RIGHT(Group.STICK, Kind.STICK_DIRECTION, null, null,
            R.string.gamepad_key_stick_left_right_label, R.string.gamepad_key_stick_left_right_hint),
    STICK_RIGHT_UP(Group.STICK, Kind.STICK_DIRECTION, null, null,
            R.string.gamepad_key_stick_right_up_label, R.string.gamepad_key_stick_right_up_hint),
    STICK_RIGHT_DOWN(Group.STICK, Kind.STICK_DIRECTION, null, null,
            R.string.gamepad_key_stick_right_down_label, R.string.gamepad_key_stick_right_down_hint),
    STICK_RIGHT_LEFT(Group.STICK, Kind.STICK_DIRECTION, null, null,
            R.string.gamepad_key_stick_right_left_label, R.string.gamepad_key_stick_right_left_hint),
    STICK_RIGHT_RIGHT(Group.STICK, Kind.STICK_DIRECTION, null, null,
            R.string.gamepad_key_stick_right_right_label, R.string.gamepad_key_stick_right_right_hint),

    START(Group.SYSTEM, Kind.DIGITAL, new int[]{KeyEvent.KEYCODE_BUTTON_START}, null,
            R.string.gamepad_key_start_label, R.string.gamepad_key_start_hint),
    SELECT(Group.SYSTEM, Kind.DIGITAL, new int[]{KeyEvent.KEYCODE_BUTTON_SELECT}, null,
            R.string.gamepad_key_select_label, R.string.gamepad_key_select_hint);

    private static final Map<Integer, GamepadButton> KEYCODE_INDEX = new HashMap<>();
    private static final Map<Integer, GamepadButton> TRIGGER_AXIS_INDEX = new HashMap<>();

    static {
        for (GamepadButton button : values()) {
            for (int keyCode : button.keyCodes) KEYCODE_INDEX.put(keyCode, button);
            for (int axis : button.triggerAxes) TRIGGER_AXIS_INDEX.put(axis, button);
        }
    }

    private final Group group;
    private final Kind kind;
    private final int[] keyCodes;
    private final int[] triggerAxes;
    @StringRes
    private final int labelRes;
    @StringRes
    private final int hintRes;

    GamepadButton(Group group, Kind kind, int[] keyCodes, int[] triggerAxes, @StringRes int labelRes, @StringRes int hintRes) {
        this.group = group;
        this.kind = kind;
        this.keyCodes = keyCodes == null ? new int[0] : keyCodes;
        this.triggerAxes = triggerAxes == null ? new int[0] : triggerAxes;
        this.labelRes = labelRes;
        this.hintRes = hintRes;
    }

    public static GamepadButton fromKeyCode(int keyCode) {
        return KEYCODE_INDEX.get(keyCode);
    }

    public static GamepadButton fromTriggerAxis(int axis) {
        return TRIGGER_AXIS_INDEX.get(axis);
    }

    // 配置里存的是枚举名；读不到（旧任务/手改）返回 null，卡片按未配置处理
    public static GamepadButton fromCode(String code) {
        if (code == null || code.isEmpty()) return null;
        try {
            return valueOf(code);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static GamepadButton stickDirection(boolean left, float x, float y) {
        if (x == 0 && y == 0) return null;
        boolean horizontal = Math.abs(x) >= Math.abs(y);
        if (left) {
            if (horizontal) return x > 0 ? STICK_LEFT_RIGHT : STICK_LEFT_LEFT;
            return y > 0 ? STICK_LEFT_DOWN : STICK_LEFT_UP;
        }
        if (horizontal) return x > 0 ? STICK_RIGHT_RIGHT : STICK_RIGHT_LEFT;
        return y > 0 ? STICK_RIGHT_DOWN : STICK_RIGHT_UP;
    }

    public Group getGroup() {
        return group;
    }

    public Kind getKind() {
        return kind;
    }

    public int[] getKeyCodes() {
        return keyCodes;
    }

    public int[] getTriggerAxes() {
        return triggerAxes;
    }

    public String getCode() {
        return name();
    }

    // 左/右摇杆方向键的归属：能力过滤按对应两根轴是否存在判断
    public boolean isLeftStickKey() {
        return this == STICK_LEFT || this == STICK_LEFT_UP || this == STICK_LEFT_DOWN
                || this == STICK_LEFT_LEFT || this == STICK_LEFT_RIGHT;
    }

    public String getLabel(Context context) {
        return context.getString(labelRes);
    }

    public String getHint(Context context) {
        return context.getString(hintRes);
    }

    @StringRes
    public int getGroupLabelRes() {
        return switch (group) {
            case FACE -> R.string.gamepad_dialog_key_group_face;
            case DPAD -> R.string.gamepad_dialog_key_group_dpad;
            case SHOULDER -> R.string.gamepad_dialog_key_group_shoulder;
            case STICK -> R.string.gamepad_dialog_key_group_stick;
            case SYSTEM -> R.string.gamepad_dialog_key_group_system;
        };
    }

    public enum Group {
        FACE, DPAD, SHOULDER, STICK, SYSTEM
    }

    public enum Kind {
        DIGITAL, DPAD, TRIGGER, STICK_DIRECTION
    }
}
