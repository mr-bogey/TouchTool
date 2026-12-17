package top.bogey.touch_tool.service.display;

import android.util.Log;
import android.view.Display;
import android.view.InputEvent;
import android.view.MotionEvent;

import java.lang.reflect.Method;

// 在 Root 和 Shizuku 助手中按屏提交触摸；设置屏号失败时立即退出。
public final class DisplayTouchInjector {
    private static final String TAG = "DisplayTouchInjector";
    private static final int WAIT_FOR_RESULT = 1;
    private static final Backend BACKEND = connect();

    private DisplayTouchInjector() {
    }

    private static Backend connect() {
        try {
            Class<?> type = inputManagerType();
            Method getInstance = type.getMethod("getInstance");
            getInstance.setAccessible(true);
            Object manager = getInstance.invoke(null);
            Method inject = type.getMethod("injectInputEvent", InputEvent.class, int.class);
            Method setDisplayId = InputEvent.class.getMethod("setDisplayId", int.class);
            return manager == null ? null : new Backend(manager, inject, setDisplayId);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.e(TAG, "无法连接定向触摸通道", e);
            return null;
        }
    }

    // 新版 Android 把进程级输入接口移到了 InputManagerGlobal。
    private static Class<?> inputManagerType() throws ClassNotFoundException {
        try {
            return Class.forName("android.hardware.input.InputManagerGlobal");
        } catch (ClassNotFoundException e) {
            return Class.forName("android.hardware.input.InputManager");
        }
    }

    public static boolean inject(int displayId, MotionEvent event) {
        if (displayId <= Display.DEFAULT_DISPLAY || BACKEND == null || event == null) return false;
        try {
            BACKEND.setDisplayId.invoke(event, displayId);
            return Boolean.TRUE.equals(BACKEND.inject.invoke(BACKEND.manager, event, WAIT_FOR_RESULT));
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.e(TAG, "定向触摸注入失败", e);
            return false;
        }
    }

    private record Backend(Object manager, Method inject, Method setDisplayId) {
    }
}
