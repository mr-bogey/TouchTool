package top.bogey.touch_tool.service.gamepad;

import android.os.Build;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.io.FileDescriptor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.gamepad.UhidGamepadProtocol;

/**
 * 特权进程里的虚拟手柄宿主：注册 UHID 手柄、按屏关联、发送报告，并提供 InputManager 事件注入。
 * 只允许特权服务（Shizuku UserService / Root 助手）调用；同一个进程内按 displayId 复用一台设备。
 */
public final class VirtualGamepadHost {
    private static final String TAG = "虚拟手柄";
    private static final int UHID_EVENT_SIZE = 4380;
    private static final long ENUMERATE_TIMEOUT_MS = 3000;

    private static final VirtualGamepadHost INSTANCE = new VirtualGamepadHost();

    public static VirtualGamepadHost getInstance() {
        return INSTANCE;
    }

    private final Map<Integer, Device> devices = new HashMap<>();
    private final Object lock = new Object();

    private VirtualGamepadHost() {
    }

    /**
     * 打开（或复用一个）按屏虚拟手柄；返回空串表示成功，否则是给用户看的失败原因。
     */
    public String open(int displayId, String requestedName) {
        synchronized (lock) {
            Device existing = devices.get(displayId);
            if (existing != null && existing.isAlive()) return "";
            if (existing != null) devices.remove(displayId);

            String name = requestedName == null || requestedName.isEmpty()
                    ? UhidGamepadProtocol.NAME_PREFIX + " " + displayId : requestedName;
            if (!name.startsWith(UhidGamepadProtocol.NAME_PREFIX)) {
                name = UhidGamepadProtocol.NAME_PREFIX + " " + name;
            }
            Device device = new Device(displayId, name);
            String error = device.open();
            if (error == null || error.isEmpty()) {
                devices.put(displayId, device);
                AppLog.d(TAG, "已注册虚拟手柄 display=" + displayId + " name=" + name);
                return "";
            }
            device.close();
            AppLog.e(TAG, "注册虚拟手柄失败 display=" + displayId + "：" + error);
            return error;
        }
    }

    public boolean send(int displayId, int canonicalMask, float lx, float ly,
                        float rx, float ry, float lt, float rt) {
        synchronized (lock) {
            Device device = devices.get(displayId);
            if (device == null || !device.isAlive()) return false;
            return device.send(canonicalMask, lx, ly, rx, ry, lt, rt);
        }
    }

    public void close(int displayId) {
        synchronized (lock) {
            Device device = devices.remove(displayId);
            if (device != null) device.close();
        }
    }

    public void closeAll() {
        synchronized (lock) {
            for (Device device : devices.values()) device.close();
            devices.clear();
        }
    }

    /**
     * 有界数字点按：KeyEvent 的 source 明确写成 SOURCE_GAMEPAD，13+ 带目标 UID 定向投递。
     */
    public boolean injectKey(int displayId, int keyCode, int durationMs, int targetUid) {
        if (keyCode <= 0) return false;
        int hold = Math.max(20, Math.min(5000, durationMs));
        long now = SystemClock.uptimeMillis();
        KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0);
        down.setSource(InputDevice.SOURCE_GAMEPAD);
        KeyEvent up = new KeyEvent(now, now + hold, KeyEvent.ACTION_UP, keyCode, 0);
        up.setSource(InputDevice.SOURCE_GAMEPAD);
        if (!setDisplayId(down, displayId) || !setDisplayId(up, displayId)) return false;
        boolean injected = injectEvent(down, targetUid);
        if (injected) {
            try {
                Thread.sleep(hold);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            injected = injectEvent(up, targetUid);
        }
        return injected;
    }

    /**
     * 兼容通道的摇杆一帧：SOURCE_JOYSTICK 的 MotionEvent，X/Y/Z/RZ 用归一化轴值。
     * 目标侧验收前不默认开放，仅作为能力探测后的可选通道。
     */
    public boolean injectMotion(int displayId, float lx, float ly, float rx, float ry,
                                float lt, float rt, int durationMs, int targetUid) {
        int hold = Math.max(20, Math.min(5000, durationMs));
        MotionEvent down = null;
        MotionEvent up = null;
        try {
            down = motionEvent(displayId, lx, ly, rx, ry, lt, rt);
            if (down == null || !injectEvent(down, targetUid)) return false;
            try {
                Thread.sleep(hold);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            up = motionEvent(displayId, 0, 0, 0, 0, 0, 0);
            return up != null && injectEvent(up, targetUid);
        } catch (Throwable e) {
            AppLog.e(TAG, "注入摇杆事件失败", e);
            return false;
        } finally {
            if (down != null) down.recycle();
            if (up != null) up.recycle();
        }
    }

    /**
     * 能力探测结果：uhid=1/0、assoc=1/0（API 35+ 按屏关联）、inject=1/0、vgamepad=1/0（API 37 隐藏接口）、sdk。
     */
    public String capabilities() {
        return "uhid=" + (canOpenUhid() ? 1 : 0)
                + ",assoc=" + (hasMethod(inputManagerGlobalClass(), "addUniqueIdAssociationByPort",
                String.class, String.class) ? 1 : 0)
                + ",inject=" + (hasMethod(inputManagerGlobalClass(), "injectInputEvent",
                android.view.InputEvent.class, int.class) ? 1 : 0)
                + ",vgamepad=" + (hasMethod(inputManagerGlobalClass(), "createVirtualGamepad",
                loadClass("android.hardware.input.VirtualGamepadConfig")) ? 1 : 0)
                + ",sdk=" + Build.VERSION.SDK_INT;
    }

    private boolean canOpenUhid() {
        try {
            FileDescriptor fd = Os.open("/dev/uhid", OsConstants.O_RDWR | OsConstants.O_CLOEXEC, 0);
            Os.close(fd);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private MotionEvent motionEvent(int displayId, float lx, float ly, float rx, float ry, float lt, float rt) {
        MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[1];
        properties[0] = new MotionEvent.PointerProperties();
        properties[0].id = 0;
        properties[0].toolType = MotionEvent.TOOL_TYPE_UNKNOWN;
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[1];
        MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
        c.x = 0;
        c.y = 0;
        c.setAxisValue(MotionEvent.AXIS_X, clamp(lx));
        c.setAxisValue(MotionEvent.AXIS_Y, clamp(ly));
        c.setAxisValue(MotionEvent.AXIS_Z, clamp(rx));
        c.setAxisValue(MotionEvent.AXIS_RZ, clamp(ry));
        c.setAxisValue(MotionEvent.AXIS_GAS, clamp01(rt));
        c.setAxisValue(MotionEvent.AXIS_BRAKE, clamp01(lt));
        c.setAxisValue(MotionEvent.AXIS_HAT_X, 0);
        c.setAxisValue(MotionEvent.AXIS_HAT_Y, 0);
        coords[0] = c;
        long now = SystemClock.uptimeMillis();
        return MotionEvent.obtain(now, now, MotionEvent.ACTION_MOVE, 1, properties, coords,
                0, 0, 1f, 1f, -1, 0, InputDevice.SOURCE_JOYSTICK, displayId);
    }

    private static float clamp(float value) {
        return Math.max(-1f, Math.min(1f, value));
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private boolean setDisplayId(android.view.InputEvent event, int displayId) {
        try {
            Method method = android.view.InputEvent.class.getMethod("setDisplayId", int.class);
            method.setAccessible(true);
            method.invoke(event, displayId);
            return true;
        } catch (Throwable e) {
            AppLog.e(TAG, "设置事件屏号失败", e);
            return false;
        }
    }

    private boolean injectEvent(android.view.InputEvent event, int targetUid) {
        Object manager = inputManagerGlobal();
        if (manager == null) return false;
        try {
            if (targetUid > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                try {
                    Method inject = manager.getClass().getMethod("injectInputEvent",
                            android.view.InputEvent.class, int.class, int.class);
                    inject.setAccessible(true);
                    return Boolean.TRUE.equals(inject.invoke(manager, event, 0, targetUid));
                } catch (NoSuchMethodException ignored) {
                    // 部分 ROM 没有 3 参重载，退回普通注入
                }
            }
            Method inject = manager.getClass().getMethod("injectInputEvent",
                    android.view.InputEvent.class, int.class);
            inject.setAccessible(true);
            return Boolean.TRUE.equals(inject.invoke(manager, event, 0));
        } catch (Throwable e) {
            AppLog.e(TAG, "注入手柄事件失败", e);
            return false;
        }
    }

    private static Object inputManagerGlobal() {
        try {
            Class<?> clazz = inputManagerGlobalClass();
            if (clazz == null) return null;
            Method getInstance = clazz.getDeclaredMethod("getInstance");
            getInstance.setAccessible(true);
            return getInstance.invoke(null);
        } catch (Throwable e) {
            return null;
        }
    }

    private static Class<?> inputManagerGlobalClass() {
        return loadClass("android.hardware.input.InputManagerGlobal");
    }

    private static Class<?> loadClass(String name) {
        try {
            return Class.forName(name);
        } catch (Throwable e) {
            return null;
        }
    }

    private static String displayUniqueId(int displayId) {
        try {
            Class<?> clazz = Class.forName("android.hardware.display.DisplayManagerGlobal");
            Method getInstance = clazz.getDeclaredMethod("getInstance");
            getInstance.setAccessible(true);
            Object manager = getInstance.invoke(null);
            Method getInfo = clazz.getDeclaredMethod("getDisplayInfo", int.class);
            getInfo.setAccessible(true);
            Object info = getInfo.invoke(manager, displayId);
            if (info == null) return null;
            Field uniqueId = info.getClass().getDeclaredField("uniqueId");
            uniqueId.setAccessible(true);
            Object value = uniqueId.get(info);
            return value instanceof String ? (String) value : null;
        } catch (Throwable e) {
            AppLog.e(TAG, "读取屏唯一标识失败 display=" + displayId, e);
            return null;
        }
    }

    private static boolean associate(String port, String uniqueId) {
        Object manager = inputManagerGlobal();
        if (manager == null || uniqueId == null || uniqueId.isEmpty()) return false;
        try {
            Method add = manager.getClass().getMethod("addUniqueIdAssociationByPort", String.class, String.class);
            add.setAccessible(true);
            add.invoke(manager, port, uniqueId);
            return true;
        } catch (Throwable e) {
            AppLog.e(TAG, "按屏关联失败 port=" + port + " uniqueId=" + uniqueId, e);
            return false;
        }
    }

    private static void removeAssociation(String port) {
        Object manager = inputManagerGlobal();
        if (manager == null) return;
        try {
            Method remove = manager.getClass().getMethod("removeUniqueIdAssociationByPort", String.class);
            remove.setAccessible(true);
            remove.invoke(manager, port);
        } catch (Throwable e) {
            AppLog.e(TAG, "移除按屏关联失败", e);
        }
    }

    private static boolean hasMethod(Class<?> clazz, String name, Class<?>... params) {
        if (clazz == null) return false;
        try {
            clazz.getMethod(name, params);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean waitForDevice(String name, long timeoutMs) {
        long deadline = SystemClock.uptimeMillis() + timeoutMs;
        while (SystemClock.uptimeMillis() < deadline) {
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice device = InputDevice.getDevice(id);
                if (device != null && device.getName() != null && device.getName().startsWith(name)) {
                    return true;
                }
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private final class Device {
        private final int displayId;
        private final String name;
        private final String port;
        private FileDescriptor fd;
        private volatile boolean alive;
        private final Object writeLock = new Object();

        Device(int displayId, String name) {
            this.displayId = displayId;
            this.name = name;
            this.port = UhidGamepadProtocol.PORT_PREFIX + displayId + ":" + android.os.Process.myPid()
                    + ":" + SystemClock.uptimeMillis();
        }

        String open() {
            try {
                fd = Os.open("/dev/uhid", OsConstants.O_RDWR | OsConstants.O_CLOEXEC, 0);
            } catch (Throwable e) {
                return "无法打开 /dev/uhid：" + e.getMessage();
            }
            try {
                write(UhidGamepadProtocol.create2(name, port));
            } catch (Throwable e) {
                return "创建 HID 手柄失败：" + e.getMessage();
            }

            String uniqueId = displayUniqueId(displayId);
            if (displayId == android.view.Display.DEFAULT_DISPLAY) {
                // 主屏不强制关联：多数系统默认就把游戏手柄投到主屏焦点窗口
                if (uniqueId != null) associate(port, uniqueId);
            } else if (uniqueId == null || !associate(port, uniqueId)) {
                return "系统不支持按屏关联（需要 Android 15+ 或厂商未开放）";
            }

            alive = true;
            Thread reader = new Thread(this::readLoop, "uhid-gamepad-" + displayId);
            reader.setDaemon(true);
            reader.start();

            if (!waitForDevice(name, ENUMERATE_TIMEOUT_MS)) {
                return "系统没有枚举出虚拟手柄";
            }
            return "";
        }

        boolean isAlive() {
            return alive;
        }

        boolean send(int canonicalMask, float lx, float ly, float rx, float ry, float lt, float rt) {
            if (!alive) return false;
            try {
                write(UhidGamepadProtocol.input2(
                        UhidGamepadProtocol.report(canonicalMask, lx, ly, rx, ry, lt, rt)));
                return true;
            } catch (Throwable e) {
                AppLog.e(TAG, "发送手柄报告失败", e);
                return false;
            }
        }

        private void write(byte[] data) throws Exception {
            synchronized (writeLock) {
                int offset = 0;
                while (offset < data.length) {
                    offset += Os.write(fd, data, offset, data.length - offset);
                }
            }
        }

        private void readLoop() {
            byte[] buffer = new byte[UHID_EVENT_SIZE];
            while (alive) {
                try {
                    int read = Os.read(fd, buffer, 0, buffer.length);
                    if (read <= 0) continue;
                    if (read >= 4) {
                        int type = (buffer[0] & 0xFF) | ((buffer[1] & 0xFF) << 8)
                                | ((buffer[2] & 0xFF) << 16) | ((buffer[3] & 0xFF) << 24);
                        if (type == UhidGamepadProtocol.UHID_GET_REPORT && read >= 6) {
                            // 报告号 0：返回当前中性输入报告，避免等待报告的宿主卡住
                            write(UhidGamepadProtocol.input2(
                                    UhidGamepadProtocol.report(0, 0, 0, 0, 0, 0, 0)));
                        }
                    }
                } catch (Throwable e) {
                    if (alive) AppLog.e(TAG, "读取 UHID 事件失败", e);
                    return;
                }
            }
        }

        void close() {
            alive = false;
            removeAssociation(port);
            if (fd != null) {
                try {
                    Os.close(fd);
                } catch (Throwable ignored) {
                }
                fd = null;
            }
        }
    }
}
