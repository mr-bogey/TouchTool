package top.bogey.touch_tool.service.display;

import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import java.lang.reflect.Method;

// 只在建屏服务进程访问系统服务，应用进程读取该屏的结果。
public final class DisplaySystemPolicy {
    private static final String TAG = "虚拟屏";
    private static final int DISPLAY_IME_POLICY_LOCAL = 0;

    private DisplaySystemPolicy() {}

    // 独立服务进程没有应用共享内存，通过 Binder 获取系统服务。
    private static Object systemService(String name, Class<?> type) throws ReflectiveOperationException {
        Object binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, name);
        return Class.forName(type.getName() + "$Stub")
                .getMethod("asInterface", IBinder.class).invoke(null, binder);
    }

    // 仅给可信虚拟屏请求本屏输入法。系统值 0 对应应用协议的 1，写入后以回读为准。
    public static int applyImePolicy(int displayId, int flags) {
        if (displayId <= 0) return -1;
        try {
            Class<?> type = Class.forName("android.view.IWindowManager");
            Object window = systemService("window", type);
            Method get = type.getMethod("getDisplayImePolicy", int.class);
            int policy = (int) get.invoke(window, displayId);
            if (policy != DISPLAY_IME_POLICY_LOCAL && (flags & DisplayFlags.TRUSTED) != 0) {
                type.getMethod("setDisplayImePolicy", int.class, int.class)
                        .invoke(window, displayId, DISPLAY_IME_POLICY_LOCAL);
                policy = (int) get.invoke(window, displayId);
            }
            return policy == DISPLAY_IME_POLICY_LOCAL ? 1 : 0;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.w(TAG, "未能确认虚拟屏输入法策略", e);
            return -1;
        }
    }

    // 只向独立显示组报告用户活动，绝不退回主屏或全局唤醒。
    public static boolean userActivity(int displayId, int flags) {
        if (displayId <= 0 || (flags & DisplayFlags.OWN_DISPLAY_GROUP) == 0) return false;
        try {
            Class<?> type = Class.forName("android.os.IPowerManager");
            Object power = systemService("power", type);
            type.getMethod("userActivity", int.class, long.class, int.class, int.class)
                    .invoke(power, displayId, SystemClock.uptimeMillis(), 0, 0);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.w(TAG, "按屏保活请求失败", e);
            return false;
        }
    }
}
