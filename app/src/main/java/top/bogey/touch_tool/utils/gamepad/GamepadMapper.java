package top.bogey.touch_tool.utils.gamepad;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 手柄输入状态机（纯逻辑，不碰 Android 事件对象，便于单测）：
 * 按「设备 + 逻辑键」维护状态；同一次按压同时上报键值和轴值时只产生一次事件；
 * 扳机按 0.60 按下 / 0.40 松开迟滞阈值合并数字键与轴值；摇杆按方向阈值与回中阈值切换方向；
 * 长按只负责在阈值时刻产生一次 LONG_PRESS，计时由调用方按 {@link #nextDeadline(long)} 驱动 {@link #tick(long)}。
 */
public final class GamepadMapper {
    public static final long DEFAULT_LONG_PRESS_MS = 500L;
    public static final float TRIGGER_PRESS_THRESHOLD = 0.60f;
    public static final float TRIGGER_RELEASE_THRESHOLD = 0.40f;
    public static final float STICK_PRESS_THRESHOLD = 0.50f;
    public static final float STICK_RELEASE_THRESHOLD = 0.35f;

    private static final int SOURCE_KEY = 1;
    private static final int SOURCE_AXIS = 1 << 1;

    public interface Listener {
        void onEvent(GamepadEvent event);

        // 持续偏转/按压期间的测试反馈，不参与任务分发
        void onAnalog(GamepadDevice device, GamepadButton button, float value);
    }

    private final Map<Integer, DeviceState> devices = new HashMap<>();
    private final TreeSet<Long> longPressThresholds = new TreeSet<>();
    private Listener listener;

    public GamepadMapper() {
        longPressThresholds.add(DEFAULT_LONG_PRESS_MS);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    // 启用中的长按卡阈值集合：到点各产生一次 LONG_PRESS，卡片按自己的阈值精确匹配
    public synchronized void setLongPressThresholds(Collection<Long> thresholds) {
        longPressThresholds.clear();
        if (thresholds != null) {
            for (Long threshold : thresholds) {
                if (threshold != null && threshold > 0) longPressThresholds.add(threshold);
            }
        }
        if (longPressThresholds.isEmpty()) longPressThresholds.add(DEFAULT_LONG_PRESS_MS);
    }

    public synchronized TreeSet<Long> getLongPressThresholds() {
        return new TreeSet<>(longPressThresholds);
    }

    // 清空全部按住状态与计时：服务解绑、弹窗关闭、设备移除时调用，不补发 RELEASE
    public synchronized void reset() {
        devices.clear();
    }

    public synchronized void onDeviceRemoved(int deviceId) {
        devices.remove(deviceId);
    }

    public synchronized boolean isHeld(int deviceId, GamepadButton button) {
        DeviceState state = devices.get(deviceId);
        if (state == null) return false;
        KeyState keyState = state.keys.get(button);
        return keyState != null && keyState.pressed;
    }

    public boolean onKey(GamepadDevice device, int keyCode, boolean down, int repeatCount, long now) {
        GamepadButton button = GamepadButton.fromKeyCode(keyCode);
        if (device == null || button == null) return false;
        // 系统重复事件只维持状态，不产生新事件
        if (repeatCount > 0) return true;
        Pending pending = new Pending();
        synchronized (this) {
            DeviceState state = state(device);
            updateSource(state, button, SOURCE_KEY, down, pending, now);
        }
        deliver(pending);
        return true;
    }

    // D-pad 的轴式上报（AXIS_HAT_X/Y）：与键值共用「设备 + 逻辑键」状态，重复按压只算一次
    public void onHat(GamepadDevice device, float x, float y, long now) {
        if (device == null) return;
        Pending pending = new Pending();
        synchronized (this) {
            DeviceState state = state(device);
            updateSource(state, GamepadButton.DPAD_LEFT, SOURCE_AXIS, x <= -0.5f, pending, now);
            updateSource(state, GamepadButton.DPAD_RIGHT, SOURCE_AXIS, x >= 0.5f, pending, now);
            updateSource(state, GamepadButton.DPAD_UP, SOURCE_AXIS, y <= -0.5f, pending, now);
            updateSource(state, GamepadButton.DPAD_DOWN, SOURCE_AXIS, y >= 0.5f, pending, now);
        }
        deliver(pending);
    }

    // normalized 由调用方按 MotionRange 归一化到 0..1
    public void onTriggerAxis(GamepadDevice device, int axis, float normalized, long now) {
        GamepadButton button = GamepadButton.fromTriggerAxis(axis);
        if (device == null || button == null) return;
        float value = Math.max(0f, Math.min(1f, normalized));
        Pending pending = new Pending();
        synchronized (this) {
            DeviceState state = state(device);
            KeyState keyState = state.keys.computeIfAbsent(button, KeyState::new);
            keyState.value = value;
            keyState.source = GamepadEvent.Source.TRIGGER;
            if (!keyState.analogPressed && value >= TRIGGER_PRESS_THRESHOLD) {
                keyState.analogPressed = true;
            } else if (keyState.analogPressed && value <= TRIGGER_RELEASE_THRESHOLD) {
                keyState.analogPressed = false;
            }
            applyEffective(state, keyState, pending, now);
        }
        deliver(pending);
    }

    // x/y 由调用方按 MotionRange 归一化到 -1..1 并去掉死区
    public void onStick(GamepadDevice device, boolean left, float x, float y, long now) {
        if (device == null) return;
        Pending pending = new Pending();
        synchronized (this) {
            DeviceState state = state(device);
            StickState stick = left ? state.leftStick : state.rightStick;
            float magnitude = Math.max(Math.abs(x), Math.abs(y));
            GamepadButton direction = magnitude <= 0f ? null : GamepadButton.stickDirection(left, x, y);
            if (stick.pressed != null) {
                if (magnitude < STICK_RELEASE_THRESHOLD) {
                    setPressed(state, stick.pressed, false, magnitude, GamepadEvent.Source.STICK, pending, now);
                    stick.pressed = null;
                } else if (direction != stick.pressed) {
                    setPressed(state, stick.pressed, false, magnitude, GamepadEvent.Source.STICK, pending, now);
                    stick.pressed = null;
                    if (magnitude >= STICK_PRESS_THRESHOLD && direction != null) {
                        setPressed(state, direction, true, magnitude, GamepadEvent.Source.STICK, pending, now);
                        stick.pressed = direction;
                    }
                } else {
                    KeyState keyState = state.keys.get(direction);
                    if (keyState != null) keyState.value = magnitude;
                    pending.analogs.add(new Analog(state.device, direction, magnitude));
                }
            } else if (direction != null && magnitude >= STICK_PRESS_THRESHOLD) {
                setPressed(state, direction, true, magnitude, GamepadEvent.Source.STICK, pending, now);
                stick.pressed = direction;
            }
        }
        deliver(pending);
    }

    // 到点触发长按；返回下一次需要 tick 的绝对时间，Long.MAX_VALUE 表示没有计时
    public long nextDeadline(long now) {
        synchronized (this) {
            long best = Long.MAX_VALUE;
            for (DeviceState state : devices.values()) {
                for (KeyState keyState : state.keys.values()) {
                    if (!keyState.pressed) continue;
                    for (long threshold : longPressThresholds) {
                        if (keyState.fired.contains(threshold)) continue;
                        long deadline = keyState.downTime + threshold;
                        if (deadline > now && deadline < best) best = deadline;
                    }
                }
            }
            return best;
        }
    }

    public void tick(long now) {
        Pending pending = new Pending();
        synchronized (this) {
            for (DeviceState state : devices.values()) {
                for (KeyState keyState : state.keys.values()) {
                    if (!keyState.pressed) continue;
                    for (long threshold : longPressThresholds) {
                        if (now - keyState.downTime < threshold) continue;
                        if (!keyState.fired.add(threshold)) continue;
                        pending.events.add(new GamepadEvent(state.device, keyState.button,
                                GamepadEvent.Kind.LONG_PRESS, keyState.lastSource(), keyState.value,
                                threshold, now));
                    }
                }
            }
        }
        deliver(pending);
    }

    // ===== 内部状态 =====

    private DeviceState state(GamepadDevice device) {
        DeviceState state = devices.computeIfAbsent(device.id(), id -> new DeviceState(device));
        state.device = device;
        return state;
    }

    private void updateSource(DeviceState state, GamepadButton button, int source, boolean pressed,
                              Pending pending, long now) {
        KeyState keyState = state.keys.computeIfAbsent(button, KeyState::new);
        keyState.source = source == SOURCE_KEY
                ? (button.getGroup() == GamepadButton.Group.STICK ? GamepadEvent.Source.STICK : GamepadEvent.Source.KEY)
                : button.getGroup() == GamepadButton.Group.DPAD ? GamepadEvent.Source.HAT
                : GamepadEvent.Source.TRIGGER;
        if (pressed) keyState.sources |= source;
        else keyState.sources &= ~source;
        if (keyState.sources != 0) keyState.value = 1f;
        applyEffective(state, keyState, pending, now);
    }

    private void setPressed(DeviceState state, GamepadButton button, boolean pressed, float value,
                            GamepadEvent.Source source, Pending pending, long now) {
        KeyState keyState = state.keys.computeIfAbsent(button, KeyState::new);
        keyState.source = source;
        keyState.sources = pressed ? SOURCE_AXIS : 0;
        keyState.analogPressed = false;
        keyState.value = value;
        applyEffective(state, keyState, pending, now);
    }

    private void applyEffective(DeviceState state, KeyState keyState, Pending pending, long now) {
        boolean effective = keyState.sources != 0 || keyState.analogPressed;
        if (!keyState.pressed && effective) {
            keyState.pressed = true;
            keyState.downTime = now;
            keyState.fired.clear();
            pending.events.add(new GamepadEvent(state.device, keyState.button,
                    GamepadEvent.Kind.PRESS, keyState.lastSource(), keyState.value, 0, now));
        } else if (keyState.pressed && !effective) {
            keyState.pressed = false;
            long hold = Math.max(0, now - keyState.downTime);
            pending.events.add(new GamepadEvent(state.device, keyState.button,
                    GamepadEvent.Kind.RELEASE, keyState.lastSource(), 0, hold, now));
        } else if (effective) {
            pending.analogs.add(new Analog(state.device, keyState.button, keyState.value));
        }
    }

    private void deliver(Pending pending) {
        Listener target = listener;
        if (target == null) return;
        for (GamepadEvent event : pending.events) target.onEvent(event);
        for (Analog analog : pending.analogs) target.onAnalog(analog.device, analog.button, analog.value);
    }

    private static final class DeviceState {
        GamepadDevice device;
        final Map<GamepadButton, KeyState> keys = new HashMap<>();
        final StickState leftStick = new StickState();
        final StickState rightStick = new StickState();

        DeviceState(GamepadDevice device) {
            this.device = device;
        }
    }

    private static final class StickState {
        GamepadButton pressed;
    }

    private static final class KeyState {
        final GamepadButton button;
        int sources;
        boolean analogPressed;
        boolean pressed;
        float value = 1f;
        long downTime;
        GamepadEvent.Source source = GamepadEvent.Source.KEY;
        final Set<Long> fired = new HashSet<>();

        KeyState(GamepadButton button) {
            this.button = button;
        }

        GamepadEvent.Source lastSource() {
            return source;
        }
    }

    private record Analog(GamepadDevice device, GamepadButton button, float value) {
    }

    private static final class Pending {
        final List<GamepadEvent> events = new ArrayList<>();
        final List<Analog> analogs = new ArrayList<>();
    }
}
