package top.bogey.touch_tool.utils.gamepad;

import android.content.Context;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.start.GamepadStartAction;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.utils.AppLog;

/**
 * 手柄输入的统一入口：
 * 1) 后台由无障碍服务 onKeyEvent 投递数字键，命中手柄来源后归一化并分发任务；
 * 2) 前台由持有焦点的窗口（弹窗 Window.Callback / Activity dispatch）投递按键与轴事件，
 *    录入与测试期间接管会话，不触发任务，避免同一次按压被服务与窗口各处理一次。
 * 长按计时统一挂在主线程 Handler，按映射器给出的下一个截止时间驱动。
 */
public final class GamepadInputManager {
    private static final String TAG = "手柄";
    private static final long CAPTURE_TIMEOUT_MS = 12_000L;

    public interface CaptureListener {
        void onCaptureEvent(GamepadEvent event);

        void onCaptureAnalog(GamepadDevice device, GamepadButton button, float value);

        void onCaptureTimeout();

        void onDevicesChanged(List<GamepadDevice> devices);
    }

    private static volatile GamepadInputManager instance;

    private final GamepadMapper mapper = new GamepadMapper();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tickRunnable = this::onTick;
    private final Runnable timeoutRunnable = this::onCaptureTimeout;
    // 弹窗等前台观察者：不依赖录入会话也能收到设备插拔刷新
    private final Set<Runnable> deviceObservers = new HashSet<>();

    private CaptureListener captureListener;
    private boolean captureActive;

    public static GamepadInputManager getInstance() {
        if (instance == null) {
            synchronized (GamepadInputManager.class) {
                if (instance == null) instance = new GamepadInputManager();
            }
        }
        return instance;
    }

    private GamepadInputManager() {
        mapper.setListener(new GamepadMapper.Listener() {
            @Override
            public void onEvent(GamepadEvent event) {
                handleMappedEvent(event);
            }

            @Override
            public void onAnalog(GamepadDevice device, GamepadButton button, float value) {
                handleMappedAnalog(device, button, value);
            }
        });
        registerDeviceListener();
    }

    // ===== 录入 / 测试会话 =====

    public void beginCapture(CaptureListener listener) {
        endCapture();
        captureListener = listener;
        captureActive = true;
        mapper.reset();
        mapper.setLongPressThresholds(List.of(GamepadMapper.DEFAULT_LONG_PRESS_MS));
        armCaptureTimeout();
        notifyDevicesChanged();
    }

    public void endCapture() {
        captureActive = false;
        captureListener = null;
        handler.removeCallbacks(timeoutRunnable);
        handler.removeCallbacks(tickRunnable);
        mapper.reset();
        mapper.setLongPressThresholds(null);
    }

    public boolean isCapturing() {
        return captureActive;
    }

    public void addDeviceObserver(Runnable observer) {
        if (observer != null) deviceObservers.add(observer);
    }

    public void removeDeviceObserver(Runnable observer) {
        if (observer != null) deviceObservers.remove(observer);
    }

    // ===== 后台（无障碍服务）=====

    /**
     * 观察手柄数字键并原样放行：返回 true 只表示「这是手柄事件」，
     * 调用方仍应把系统事件交给默认分发，前台游戏才能继续收到按键。
     * 录入/测试会话激活时返回 false，避免同一次按压被服务与窗口各处理一次。
     */
    public boolean handleBackgroundKeyEvent(KeyEvent event) {
        if (event == null || captureActive) return false;
        GamepadDevice device = resolveDevice(event.getDevice(), event.getDeviceId(), event.getSource());
        if (device == null) return false;
        int action = event.getAction();
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) return false;
        boolean down = action == KeyEvent.ACTION_DOWN;
        if (down && event.getRepeatCount() == 0) refreshLongPressThresholds();
        boolean handled = mapper.onKey(device, event.getKeyCode(), down, event.getRepeatCount(), SystemClock.uptimeMillis());
        if (handled) rescheduleTick();
        return handled;
    }

    public void resetBackgroundState() {
        if (captureActive) return;
        handler.removeCallbacks(tickRunnable);
        mapper.reset();
    }

    // ===== 前台（Activity / 弹窗）=====

    public boolean handleForegroundKeyEvent(KeyEvent event) {
        if (event == null || !captureActive) return false;
        GamepadDevice device = resolveDevice(event.getDevice(), event.getDeviceId(), event.getSource());
        if (device == null) return false;
        int action = event.getAction();
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) return false;
        boolean down = action == KeyEvent.ACTION_DOWN;
        boolean handled = mapper.onKey(device, event.getKeyCode(), down, event.getRepeatCount(), SystemClock.uptimeMillis());
        if (handled) {
            armCaptureTimeout();
            rescheduleTick();
        }
        return handled;
    }

    public boolean handleForegroundMotionEvent(MotionEvent event) {
        if (event == null || !captureActive) return false;
        if (!isGamepadSources(event.getSource())) return false;
        if (event.getAction() != MotionEvent.ACTION_MOVE) return false;
        InputDevice input = event.getDevice();
        if (input == null) input = InputDevice.getDevice(event.getDeviceId());
        GamepadDevice device = resolveDevice(input, event.getDeviceId(), event.getSource());
        if (device == null) return false;
        boolean handled = feedAxes(device, input, event);
        if (handled) {
            armCaptureTimeout();
            rescheduleTick();
        }
        return handled;
    }

    // ===== 设备查询 =====

    public List<GamepadDevice> queryDevices() {
        List<GamepadDevice> devices = new ArrayList<>();
        InputManager manager = inputManager();
        if (manager == null) return devices;
        for (int id : manager.getInputDeviceIds()) {
            InputDevice device = manager.getInputDevice(id);
            GamepadDevice gamepad = resolveDevice(device, id, 0);
            if (gamepad != null) devices.add(gamepad);
        }
        devices.sort((left, right) -> left.displayName().compareToIgnoreCase(right.displayName()));
        return devices;
    }

    // 指定手柄是否在线：先比 descriptor，缺失时退回名称
    public GamepadDevice findConnected(String descriptor, String name) {
        for (GamepadDevice device : queryDevices()) {
            if (descriptor != null && !descriptor.isEmpty()) {
                if (descriptor.equals(device.descriptor())) return device;
            } else if (name != null && !name.isEmpty() && name.equals(device.name())) {
                return device;
            }
        }
        return null;
    }

    // ===== 内部 =====

    private void handleMappedEvent(GamepadEvent event) {
        if (captureActive) {
            CaptureListener listener = captureListener;
            if (listener != null) listener.onCaptureEvent(event);
            return;
        }
        TaskInfoSummary.getInstance().setGamepadInfo(event);
    }

    private void handleMappedAnalog(GamepadDevice device, GamepadButton button, float value) {
        if (!captureActive) return;
        CaptureListener listener = captureListener;
        if (listener != null) listener.onCaptureAnalog(device, button, value);
    }

    private void onTick() {
        mapper.tick(SystemClock.uptimeMillis());
        rescheduleTick();
    }

    private void rescheduleTick() {
        handler.removeCallbacks(tickRunnable);
        long now = SystemClock.uptimeMillis();
        long deadline = mapper.nextDeadline(now);
        if (deadline == Long.MAX_VALUE) return;
        handler.postDelayed(tickRunnable, Math.max(1, deadline - now));
    }

    private void armCaptureTimeout() {
        handler.removeCallbacks(timeoutRunnable);
        handler.postDelayed(timeoutRunnable, CAPTURE_TIMEOUT_MS);
    }

    private void onCaptureTimeout() {
        if (!captureActive) return;
        CaptureListener listener = captureListener;
        if (listener != null) listener.onCaptureTimeout();
    }

    private void notifyDevicesChanged() {
        for (Runnable observer : new ArrayList<>(deviceObservers)) {
            if (observer != null) observer.run();
        }
        if (!captureActive) return;
        CaptureListener listener = captureListener;
        if (listener != null) listener.onDevicesChanged(queryDevices());
    }

    // 常按阈值取启用中的长按卡：各卡到点各收到一次 LONG_PRESS，按自己的阈值精确匹配
    private void refreshLongPressThresholds() {
        TreeSet<Long> thresholds = new TreeSet<>();
        thresholds.add(GamepadMapper.DEFAULT_LONG_PRESS_MS);
        try {
            for (Task task : TaskSaver.getInstance().getTasks(GamepadStartAction.class)) {
                for (Action action : task.getActions(GamepadStartAction.class)) {
                    if (action instanceof GamepadStartAction start
                            && start.isEnable() && start.isLongPressTrigger()) {
                        thresholds.add((long) start.getThresholdMs());
                    }
                }
            }
        } catch (Throwable e) {
            AppLog.e(TAG, "刷新长按阈值失败", e);
        }
        mapper.setLongPressThresholds(thresholds);
    }

    private boolean feedAxes(GamepadDevice gamepad, InputDevice device, MotionEvent event) {
        if (device == null) return false;
        boolean handled = false;
        long now = SystemClock.uptimeMillis();

        boolean hasHat = device.getMotionRange(MotionEvent.AXIS_HAT_X) != null
                || device.getMotionRange(MotionEvent.AXIS_HAT_Y) != null;
        if (hasHat) {
            float hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X);
            float hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y);
            mapper.onHat(gamepad, hatX, hatY, now);
            handled = true;
        }

        // 左右扳机各只取一根轴：设备可能同时声明 LTRIGGER 与 BRAKE，两根都喂会让状态来回抖动
        int leftAxis = device.getMotionRange(MotionEvent.AXIS_LTRIGGER) != null ? MotionEvent.AXIS_LTRIGGER
                : device.getMotionRange(MotionEvent.AXIS_BRAKE) != null ? MotionEvent.AXIS_BRAKE : -1;
        int rightAxis = device.getMotionRange(MotionEvent.AXIS_RTRIGGER) != null ? MotionEvent.AXIS_RTRIGGER
                : device.getMotionRange(MotionEvent.AXIS_GAS) != null ? MotionEvent.AXIS_GAS : -1;
        handled |= feedTrigger(gamepad, device, event, leftAxis, now);
        handled |= feedTrigger(gamepad, device, event, rightAxis, now);

        handled |= feedStick(gamepad, device, event, true, MotionEvent.AXIS_X, MotionEvent.AXIS_Y, now);
        handled |= feedStick(gamepad, device, event, false, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ, now);
        return handled;
    }

    private boolean feedTrigger(GamepadDevice gamepad, InputDevice device, MotionEvent event, int axis, long now) {
        if (axis < 0 || device == null || device.getMotionRange(axis) == null) return false;
        mapper.onTriggerAxis(gamepad, axis, normalizeTrigger(device, axis, event.getAxisValue(axis)), now);
        return true;
    }

    private boolean feedStick(GamepadDevice gamepad, InputDevice device, MotionEvent event,
                              boolean left, int xAxis, int yAxis, long now) {
        if (device == null) return false;
        boolean hasX = device.getMotionRange(xAxis) != null;
        boolean hasY = device.getMotionRange(yAxis) != null;
        if (!hasX && !hasY) return false;
        float x = hasX ? normalizeStick(device, xAxis, event.getAxisValue(xAxis)) : 0f;
        float y = hasY ? normalizeStick(device, yAxis, event.getAxisValue(yAxis)) : 0f;
        mapper.onStick(gamepad, left, x, y, now);
        return true;
    }

    // 摇杆：按 MotionRange 归一化并应用设备死区，死区内一律视为回中
    private float normalizeStick(InputDevice device, int axis, float raw) {
        InputDevice.MotionRange range = device.getMotionRange(axis);
        if (range == null) return clamp(raw);
        float center = (range.getMax() + range.getMin()) / 2f;
        float half = Math.max(Math.abs(range.getMax() - center), Math.abs(range.getMin() - center));
        if (half <= 0) return 0f;
        float value = clamp((raw - center) / half);
        float deadzone = Math.max(0f, Math.min(0.4f, range.getFlat() / half));
        return Math.abs(value) <= deadzone ? 0f : value;
    }

    // 扳机：单极轴按 min..max 映射到 0..1
    private float normalizeTrigger(InputDevice device, int axis, float raw) {
        InputDevice.MotionRange range = device.getMotionRange(axis);
        if (range == null) return Math.max(0f, Math.min(1f, raw));
        float span = range.getMax() - range.getMin();
        if (span <= 0) return 0f;
        return Math.max(0f, Math.min(1f, (raw - range.getMin()) / span));
    }

    private static float clamp(float value) {
        if (Float.isNaN(value)) return 0f;
        return Math.max(-1f, Math.min(1f, value));
    }

    // 只认声明了手柄/摇杆来源的设备，普通键盘的方向键不会被当成 D-pad。
    // 系统偶尔不给 InputDevice 引用时，退回事件自带来源判断，至少保证任意手柄卡可用。
    private GamepadDevice resolveDevice(InputDevice device, int deviceId, int fallbackSource) {
        InputDevice target = device;
        if (target == null && deviceId >= 0) {
            try {
                target = InputDevice.getDevice(deviceId);
            } catch (Throwable ignored) {
            }
        }
        if (target == null) {
            if (isGamepadSources(fallbackSource)) {
                return new GamepadDevice(deviceId, null, null);
            }
            return null;
        }
        // TouchTool 自己注册的虚拟手柄不再参与触发，避免「发送手柄输入」输出回流成「手柄输入」
        if (target.getName() != null && target.getName().startsWith(UhidGamepadProtocol.NAME_PREFIX)) return null;
        if (!isGamepadSources(target.getSources())) return null;
        return new GamepadDevice(target.getId(), target.getDescriptor(), target.getName());
    }

    // 必须按「完整来源位」判断：GAMEPAD 常量含 SOURCE_CLASS_BUTTON 位，直接与 SOURCE_GAMEPAD 做与运算
    // 会把所有键盘/DPAD 遥控器都算成手柄
    static boolean isGamepadSources(int sources) {
        return (sources & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (sources & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }

    private InputManager inputManager() {
        MainApplication application = MainApplication.getInstance();
        if (application == null) return null;
        return (InputManager) application.getSystemService(Context.INPUT_SERVICE);
    }

    // 设备插拔即时反映到映射状态：断连直接清掉按住状态与长按计时，不补发松开
    private void registerDeviceListener() {
        InputManager manager = inputManager();
        if (manager == null) return;
        manager.registerInputDeviceListener(new InputManager.InputDeviceListener() {
            @Override
            public void onInputDeviceAdded(int deviceId) {
                notifyDevicesChanged();
            }

            @Override
            public void onInputDeviceRemoved(int deviceId) {
                mapper.onDeviceRemoved(deviceId);
                rescheduleTick();
                notifyDevicesChanged();
            }

            @Override
            public void onInputDeviceChanged(int deviceId) {
                notifyDevicesChanged();
            }
        }, handler);
    }
}
