package top.bogey.touch_tool.service.display;

import android.app.TaskStackListener;
import android.os.Handler;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.utils.AppLog;

/**
 * 特权进程里的任务栈监听（H1）。
 * TaskStackListener 是隐藏类，编译期用 libs/task-stack-stub.jar 的桩，运行时由系统提供；
 * 注册/注销都走反射，优先静态 ActivityTaskManager.registerTaskStackListener(TaskStackListener)，
 * 没有则退回 getService().registerTaskStackListener(ITaskStackListener)。
 */
public final class TaskStackWatcher extends TaskStackListener {
    private static final String TAG = "虚拟屏";

    public interface Listener {
        void onTaskStackChanged();
    }

    private final Listener listener;
    private final Handler handler;
    private final AtomicBoolean queued = new AtomicBoolean();

    private final java.util.function.Supplier<ITaskStackCallback> callback;

    public TaskStackWatcher(Handler handler, Listener listener,
                            java.util.function.Supplier<ITaskStackCallback> callback) {
        this.callback = callback;
        this.handler = handler;
        this.listener = listener;
    }

    @Override
    public void onTaskStackChanged() {
        // 任务栈事件可能成批到达，Binder 线程只投递一次后台栈快照。
        if (listener == null || handler == null || !queued.compareAndSet(false, true)) return;
        if (!handler.post(() -> {
            queued.set(false);
            try {
                listener.onTaskStackChanged();
            } catch (Throwable e) {
                AppLog.e(TAG, "任务栈回调处理失败", e);
            }
        })) queued.set(false);
    }

    // 编译桩只包含基础方法。系统有这些回调时按签名覆盖，避免主屏栈顶去重吞掉二次点击。
    @androidx.annotation.Keep
    public void onActivityRestartAttempt(android.app.ActivityManager.RunningTaskInfo task,
                                         boolean homeVisible, boolean cleared, boolean visible) {
        if (task != null) event(task.taskId, homeVisible);
    }

    @androidx.annotation.Keep
    public void onTaskDisplayChanged(int id, int displayId) {
        event(id, false);
    }

    @androidx.annotation.Keep
    public void onTaskRemoved(int id) {
        event(id, false);
    }

    @androidx.annotation.Keep
    public void onTaskMovedToFront(android.app.ActivityManager.RunningTaskInfo task) {
        if (task != null) event(task.taskId, false);
    }

    private void event(int id, boolean restart) {
        handler.post(() -> {
            ITaskStackCallback receiver = callback.get();
            if (receiver == null) return;
            try {
                receiver.onTaskEvent(id, restart);
            } catch (android.os.RemoteException e) {
                AppLog.e(TAG, "任务事件通道已断开", e);
            }
        });
    }

    public static boolean register(TaskStackWatcher watcher) {
        return invoke(watcher, "registerTaskStackListener");
    }

    public static void unregister(TaskStackWatcher watcher) {
        invoke(watcher, "unregisterTaskStackListener");
    }

    private static boolean invoke(TaskStackWatcher watcher, String name) {
        if (watcher == null) return false;
        try {
            HiddenApiBypass.addHiddenApiExemptions("L");
        } catch (Throwable ignored) {
        }
        try {
            Class<?> atmClass = Class.forName("android.app.ActivityTaskManager");
            // 1) 静态入口：ActivityTaskManager.registerTaskStackListener(TaskStackListener)
            for (Method method : atmClass.getDeclaredMethods()) {
                if (!name.equals(method.getName())) continue;
                if (!Modifier.isStatic(method.getModifiers())) continue;
                Class<?>[] types = method.getParameterTypes();
                if (types.length != 1) continue;
                Object arg = argument(watcher, types[0]);
                if (arg == null) continue;
                method.setAccessible(true);
                method.invoke(null, arg);
                AppLog.d(TAG, "任务栈监听已" + (name.startsWith("register") ? "注册" : "注销") + "（静态）");
                return true;
            }
            // 2) Binder 入口：ActivityTaskManager.getService().registerTaskStackListener(ITaskStackListener)
            Object service = atmClass.getMethod("getService").invoke(null);
            if (service == null) return false;
            for (Method method : service.getClass().getMethods()) {
                if (!name.equals(method.getName())) continue;
                Class<?>[] types = method.getParameterTypes();
                if (types.length != 1) continue;
                Object arg = argument(watcher, types[0]);
                if (arg == null) continue;
                method.setAccessible(true);
                method.invoke(service, arg);
                AppLog.d(TAG, "任务栈监听已" + (name.startsWith("register") ? "注册" : "注销") + "（Binder）");
                return true;
            }
            AppLog.e(TAG, "当前系统不支持 TaskStackListener." + name);
        } catch (Throwable e) {
            AppLog.e(TAG, "TaskStackListener." + name + " 失败", e);
        }
        return false;
    }

    // 入参既可能是 TaskStackListener，也可能是它内部的 ITaskStackListener；按实际类型取
    private static Object argument(TaskStackWatcher watcher, Class<?> type) {
        if (type.isInstance(watcher)) return watcher;
        try {
            Object listener = TaskStackListener.class.getMethod("getListener").invoke(watcher);
            if (type.isInstance(listener)) return listener;
        } catch (Throwable ignored) {
        }
        return null;
    }
}
