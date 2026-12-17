package top.bogey.touch_tool.service.display;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.Surface;

import androidx.annotation.Keep;

import top.bogey.touch_tool.service.gamepad.VirtualGamepadHost;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Root 助手的显示实现：运行在 su 拉起的 app_process 进程，拥有真实的建屏/注入权限。
// 线程模型（G3）：建屏/resize/释放走显示线程；dumpsys/am/input 等命令走独立命令线程，
// 避免几百毫秒的 dumpsys 把建屏与注入全部堵住；dumpsys 结果按 1 秒时间窗缓存。
@Keep
final class RootDisplayBinder extends IRootDisplayService.Stub {
    private static final String TAG = "RootDisplay";
    private static final String DISPLAY_NAME = "touch-tool-root";
    private static final Pattern TASK_ID = Pattern.compile("\\* Task\\{[^#]*#(\\d+)");

    // 不同操作分档超时：建屏最慢，注入要快
    private static final long TIMEOUT_CREATE_MS = 15_000;
    private static final long TIMEOUT_DISPLAY_MS = 5_000;
    private static final long TIMEOUT_INJECT_MS = 3_000;
    // dumpsys 结果缓存：主屏占用检查在同一秒内多次调用不必重复执行
    private static final long DUMPSYS_CACHE_MS = 1_000;

    private final Context context;
    private final int appUid;
    private final Map<Integer, VirtualDisplay> displays = new ConcurrentHashMap<>();
    // 各屏实际使用的 flags 与 IME 策略结果（A4/B2：回传给 App 的自检与日志）
    private final Map<Integer, Integer> displayFlags = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> imePolicies = new ConcurrentHashMap<>();

    private final HandlerThread displayThread;
    private final Handler displayHandler;
    // 命令型操作独立线程：dumpsys / am start / input 不占显示线程
    private final HandlerThread commandThread;
    private final Handler commandHandler;
    private DisplayManager displayManager;
    private final Map<Integer, Runnable> keepAwakeTasks = new ConcurrentHashMap<>();
    // dumpsys 缓存
    private final Object dumpLock = new Object();
    private String cachedActivityDump;
    private long cachedActivityDumpAt;

    // 任务栈事件（H1）：Root 助手里的 TaskStackListener，主屏栈顶变化时回调 App
    private final Object taskStackLock = new Object();
    private TaskStackWatcher taskStackWatcher;
    private volatile ITaskStackCallback taskStackCallback;
    private String lastTaskStackKey;

    RootDisplayBinder(Context context, int appUid) {
        this.context = context;
        this.appUid = appUid;
        this.displayThread = new HandlerThread("root-display");
        this.displayThread.start();
        this.displayHandler = new Handler(displayThread.getLooper());
        this.commandThread = new HandlerThread("root-command");
        this.commandThread.start();
        this.commandHandler = new Handler(commandThread.getLooper());
    }

    // 只接受目标 App 的 Binder 调用；广播公开，nonce 由 App 校验，Binder 侧再校验 uid
    private void checkCaller() {
        if (android.os.Binder.getCallingUid() != appUid) {
            throw new SecurityException("caller uid not allowed");
        }
    }

    @Override
    public int createDisplay(Surface surface, int width, int height, int densityDpi) {
        return createDisplayEx(surface, width, height, densityDpi, DisplayFlags.PRESET_DEFAULT, true);
    }

    @Override
    public int createDisplayEx(Surface surface, int width, int height, int densityDpi,
                               int flagsPreset, boolean destroyContent) {
        checkCaller();
        return onDisplayThread(() -> createDisplayInternal(surface, width, height, densityDpi,
                DisplayFlags.clampPreset(flagsPreset), destroyContent), -1, TIMEOUT_CREATE_MS);
    }

    private int createDisplayInternal(Surface surface, int width, int height, int densityDpi,
                                      int preset, boolean destroyContent) {
        int w = Math.max(width, 1);
        int h = Math.max(height, 1);
        int dpi = densityDpi <= 0 ? 320 : densityDpi;
        DisplayManager manager;
        try {
            manager = manager();
        } catch (Throwable e) {
            Log.e(TAG, "取 DisplayManager 失败", e);
            return -1;
        }
        VirtualDisplay display = null;
        int flags = DisplayFlags.of(Build.VERSION.SDK_INT, true, preset, destroyContent);
        if (preset != DisplayFlags.PRESET_COMPAT) {
            try {
                display = DisplaySurfaceFactory.create(manager, DISPLAY_NAME, w, h, dpi, surface, flags);
                if (display == null) {
                    flags = DisplayFlags.of(Build.VERSION.SDK_INT, false, preset, destroyContent);
                    display = DisplaySurfaceFactory.create(manager, DISPLAY_NAME, w, h, dpi, surface, flags);
                }
            } catch (Throwable e) {
                Log.w(TAG, "可信建屏失败，改用非可信标志", e);
                flags = DisplayFlags.of(Build.VERSION.SDK_INT, false, preset, destroyContent);
                display = DisplaySurfaceFactory.create(manager, DISPLAY_NAME, w, h, dpi, surface, flags);
            }
        } else {
            // 兼容预设：直接按非可信标志建屏，避免部分 ROM 在可信路径上抢焦点
            flags = DisplayFlags.of(Build.VERSION.SDK_INT, false, preset, destroyContent);
            try {
                display = DisplaySurfaceFactory.create(manager, DISPLAY_NAME, w, h, dpi, surface, flags);
            } catch (Throwable e) {
                Log.e(TAG, "兼容预设建屏失败", e);
                return -1;
            }
        }
        if (display == null) return -1;
        int displayId = display.getDisplay().getDisplayId();
        displays.put(displayId, display);
        displayFlags.put(displayId, flags);
        Log.i(TAG, "建屏成功 displayId=" + displayId + " preset=" + preset + " flags=" + flags);
        imePolicies.put(displayId, DisplaySystemPolicy.applyImePolicy(displayId, flags));
        if ((flags & DisplayFlags.OWN_DISPLAY_GROUP) != 0) startKeepAwake(displayId, flags);
        return displayId;
    }

    @Override
    public boolean resizeDisplay(int displayId, Surface surface, int width, int height, int densityDpi) {
        checkCaller();
        return onDisplayThread(() -> {
            VirtualDisplay display = displays.get(displayId);
            if (display == null || width <= 0 || height <= 0) return false;
            display.resize(width, height, densityDpi <= 0 ? 320 : densityDpi);
            if (surface != null) display.setSurface(surface);
            Log.i(TAG, "resize displayId=" + displayId + " " + width + "x" + height
                    + "@" + (densityDpi <= 0 ? 320 : densityDpi));
            return true;
        }, false, TIMEOUT_DISPLAY_MS);
    }

    @Override
    public void releaseDisplay(int displayId) {
        checkCaller();
        onDisplayThread(() -> {
            releaseDisplayInternal(displayId);
            return null;
        }, null, TIMEOUT_DISPLAY_MS);
    }

    @Override
    public int releaseAllDisplays() {
        checkCaller();
        return releaseAllInternal();
    }

    // 内部退出路径不能再走 Binder 调用方校验（调用方是 root 助手自己）
    private int releaseAllInternal() {
        Integer count = onDisplayThread(() -> {
            int total = displays.size();
            for (Integer displayId : new java.util.ArrayList<>(displays.keySet())) {
                releaseDisplayInternal(displayId);
            }
            return total;
        }, 0, TIMEOUT_DISPLAY_MS);
        return count == null ? 0 : count;
    }

    private void releaseDisplayInternal(int displayId) {
        VirtualGamepadHost.getInstance().close(displayId);
        stopKeepAwake(displayId);
        displayFlags.remove(displayId);
        imePolicies.remove(displayId);
        VirtualDisplay display = displays.remove(displayId);
        if (display == null) return;
        try {
            display.release();
            Log.i(TAG, "已释放虚拟屏 displayId=" + displayId);
        } catch (Throwable e) {
            Log.e(TAG, "释放虚拟屏失败", e);
        }
    }

    @Override
    public int startApp(int displayId, String packageName) {
        checkCaller();
        try {
            PackageManager packageManager = context.getPackageManager();
            Intent launchIntent = packageManager.getLaunchIntentForPackage(packageName);
            if (launchIntent == null || launchIntent.getComponent() == null)
                return IDisplayService.START_NO_LAUNCH_INTENT;
            ComponentName component = launchIntent.getComponent();
            Integer result = onCommandThread(() -> {
                String topPackage = TaskDumpParser.topVisiblePackage(activityDump(), 0);
                if (packageName.equals(topPackage)) {
                    Log.i(TAG, "目标应用正在主屏前台，跳过启动：" + packageName);
                    return IDisplayService.START_IN_USE_ON_MAIN;
                }
                int flags = launchIntent.getFlags() | Intent.FLAG_ACTIVITY_NEW_TASK;
                String command = "am start --display " + displayId + " -n "
                        + component.flattenToShortString() + " -f " + flags;
                String output = exec(command);
                boolean ok = output != null && !output.contains("Error:") && !output.contains("Exception:");
                Log.i(TAG, "启动到屏 " + packageName + " -> " + ok + " " + output);
                return ok ? IDisplayService.START_OK : IDisplayService.START_FAILED;
            }, IDisplayService.START_FAILED, TIMEOUT_DISPLAY_MS);
            return result == null ? IDisplayService.START_FAILED : result;
        } catch (Throwable e) {
            Log.e(TAG, "启动失败", e);
            return IDisplayService.START_FAILED;
        }
    }

    @Override
    public boolean moveTaskToDisplay(int taskId, int displayId) {
        checkCaller();
        // 运行中切屏（D2）：优先走官方 shell 命令；Android 17 上反射可能返回成功但实际不搬
        if (execOnCommandThread("cmd activity display move-stack " + taskId + " " + displayId)) {
            Log.i(TAG, "移动任务 " + taskId + " 到屏 " + displayId + "（shell）");
            return true;
        }
        // 反射 ActivityTaskManager.moveTaskToDisplay，方法名各版本不同
        try {
            Object service = activityTaskManager();
            if (service == null) return false;
            for (String name : new String[]{"moveTaskToDisplay", "moveRootTaskToDisplay"}) {
                try {
                    Method method = findMethod(service.getClass(), name, int.class, int.class);
                    if (method == null) continue;
                    method.setAccessible(true);
                    method.invoke(service, taskId, displayId);
                    Log.i(TAG, "移动任务 " + taskId + " 到屏 " + displayId);
                    return true;
                } catch (Throwable ignored) {
                }
            }
            Log.w(TAG, "moveTaskToDisplay 不可用（系统接口被裁剪）");
            return false;
        } catch (Throwable e) {
            Log.e(TAG, "移动任务失败", e);
            return false;
        }
    }

    @Override
    public int topTaskId(int displayId) {
        checkCaller();
        Integer taskId = onCommandThread(() -> {
            String dump = activityDump();
            if (dump == null) return -1;
            String header = "Display #" + displayId + " (activities from top to bottom):";
            boolean inDisplay = false;
            for (String line : dump.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.startsWith("Display #")) {
                    inDisplay = trimmed.equals(header);
                    continue;
                }
                if (!inDisplay || !trimmed.startsWith("* Task{")) continue;
                Matcher matcher = TASK_ID.matcher(trimmed);
                if (matcher.find()) return Integer.parseInt(matcher.group(1));
            }
            return -1;
        }, -1, TIMEOUT_DISPLAY_MS);
        return taskId == null ? -1 : taskId;
    }

    @Override
    public WindowTaskInfo topWindowTask(int displayId) {
        checkCaller();
        // 复用 1 秒缓存 dumpsys：小窗检测会按事件 + 轮询查询
        return onCommandThread(() -> {
            String dump = activityDump();
            return dump == null ? null : TaskDumpParser.topWindowTask(dump, displayId);
        }, null, TIMEOUT_DISPLAY_MS);
    }

    @Override
    public void registerTaskStackListener(ITaskStackCallback callback) {
        checkCaller();
        if (callback == null) {
            unregisterTaskStackListener(null);
            return;
        }
        synchronized (taskStackLock) {
            taskStackCallback = callback;
            if (taskStackWatcher == null) {
                TaskStackWatcher watcher = new TaskStackWatcher(commandHandler, this::onTaskStackChanged, () -> taskStackCallback);
                if (TaskStackWatcher.register(watcher)) {
                    taskStackWatcher = watcher;
                } else {
                    Log.w(TAG, "TaskStackListener 注册失败，继续用无障碍/轮询兜底");
                }
            }
        }
    }

    @Override
    public void unregisterTaskStackListener(ITaskStackCallback callback) {
        TaskStackWatcher watcher;
        synchronized (taskStackLock) {
            taskStackCallback = null;
            watcher = taskStackWatcher;
            taskStackWatcher = null;
            lastTaskStackKey = null;
        }
        if (watcher != null) TaskStackWatcher.unregister(watcher);
    }

    // 任务栈变化：查询主屏栈顶后去重回传，避免系统一次切换连发多次
    private void onTaskStackChanged() {
        ITaskStackCallback callback;
        synchronized (taskStackLock) {
            callback = taskStackCallback;
        }
        if (callback == null) return;
        onCommandThread(() -> {
            String dump = activityDump();
            WindowTaskInfo info = dump == null ? null : TaskDumpParser.topWindowTask(dump, android.view.Display.DEFAULT_DISPLAY);
            if (info == null || info.packageName == null || info.packageName.isEmpty()) return null;
            String key = info.taskId + "|" + info.packageName + "|" + info.activityName;
            synchronized (taskStackLock) {
                if (callback != taskStackCallback || key.equals(lastTaskStackKey)) return null;
                lastTaskStackKey = key;
            }
            try {
                callback.onTaskStackChanged(android.view.Display.DEFAULT_DISPLAY,
                        info.taskId, info.packageName, info.activityName);
            } catch (Throwable e) {
                Log.e(TAG, "任务栈回调失败", e);
            }
            return null;
        }, null, TIMEOUT_DISPLAY_MS);
    }

    @Override
    public boolean injectTouchEvent(int displayId, MotionEvent event) {
        checkCaller();
        return displays.containsKey(displayId) && DisplayTouchInjector.inject(displayId, event);
    }

    // ===== 虚拟手柄 =====

    @Override
    public String openGamepad(int displayId, String deviceName) {
        checkCaller();
        String result = onCommandThread(
                () -> VirtualGamepadHost.getInstance().open(displayId, deviceName), "服务未就绪", 6000);
        return result == null ? "服务未就绪" : result;
    }

    @Override
    public boolean sendGamepad(int displayId, int buttons, float lx, float ly,
                               float rx, float ry, float lt, float rt) {
        checkCaller();
        return VirtualGamepadHost.getInstance().send(displayId, buttons, lx, ly, rx, ry, lt, rt);
    }

    @Override
    public void closeGamepad(int displayId) {
        checkCaller();
        VirtualGamepadHost.getInstance().close(displayId);
    }

    @Override
    public boolean injectGamepadKey(int displayId, int keyCode, int durationMs, int targetUid) {
        checkCaller();
        Boolean result = onCommandThread(
                () -> VirtualGamepadHost.getInstance().injectKey(displayId, keyCode, durationMs, targetUid),
                Boolean.FALSE, 6000);
        return Boolean.TRUE.equals(result);
    }

    @Override
    public boolean injectGamepadStick(int displayId, float lx, float ly, float rx, float ry,
                                      float lt, float rt, int durationMs, int targetUid) {
        checkCaller();
        Boolean result = onCommandThread(
                () -> VirtualGamepadHost.getInstance().injectMotion(displayId, lx, ly, rx, ry,
                        lt, rt, durationMs, targetUid), Boolean.FALSE, 6000);
        return Boolean.TRUE.equals(result);
    }

    @Override
    public String gamepadCapabilities() {
        checkCaller();
        return VirtualGamepadHost.getInstance().capabilities();
    }

    @Override
    public boolean injectTap(int displayId, int x, int y) {
        checkCaller();
        return execOnCommandThread("input -d " + displayId + " tap " + x + " " + y);
    }

    @Override
    public boolean injectKey(int displayId, int keyCode) {
        checkCaller();
        return execOnCommandThread("input -d " + displayId + " keyevent " + keyCode);
    }

    @Override
    public boolean injectStroke(int displayId, int[] xs, int[] ys, long[] times) {
        checkCaller();
        if (xs == null || ys == null || times == null || xs.length == 0
                || xs.length != ys.length || xs.length != times.length) return false;
        if (xs.length == 1) return injectTap(displayId, xs[0], ys[0]);
        int endX = xs[xs.length - 1];
        int endY = ys[ys.length - 1];
        if (endX == xs[0] && endY == ys[0]) endX++;
        int duration = (int) Math.min(Math.max(times[times.length - 1], 50), 10000);
        return execOnCommandThread("input -d " + displayId + " swipe "
                + xs[0] + " " + ys[0] + " " + endX + " " + endY + " " + duration);
    }

    // Root 通道没有 InputManager 注入，逐点 `input -d motionevent` 每次起一次命令、8ms 节流下会排队，
    // 因此这里明确返回 false，由客户端在 UP 时回退到 injectTap/injectStroke（整段手势一次性下发）。
    @Override
    public boolean injectDown(int displayId, float x, float y) {
        checkCaller();
        return false;
    }

    @Override
    public boolean injectMove(int displayId, float x, float y) {
        checkCaller();
        return false;
    }

    @Override
    public boolean injectUp(int displayId, float x, float y) {
        checkCaller();
        return false;
    }

    @Override
    public boolean injectKeyCombination(int displayId, int[] keyCodes) {
        checkCaller();
        if (keyCodes == null || keyCodes.length == 0) return false;
        StringBuilder command = new StringBuilder("input -d ").append(displayId).append(" keycombination");
        for (int keyCode : keyCodes) command.append(' ').append(keyCode);
        return execOnCommandThread(command.toString());
    }

    @Override
    public int getDisplayFlags(int displayId) {
        checkCaller();
        Integer flags = displayFlags.get(displayId);
        return flags == null ? 0 : flags;
    }

    // 首次按屏请求成功后才会保留周期任务。
    @Override
    public int getDisplayKeepAwakeState(int displayId) {
        checkCaller();
        if (!displays.containsKey(displayId)) return -1;
        return keepAwakeTasks.containsKey(displayId) ? 1 : 0;
    }

    @Override
    public int getDisplayImePolicy(int displayId) {
        checkCaller();
        Integer policy = imePolicies.get(displayId);
        return policy == null ? -1 : policy;
    }

    @Override
    public String runCommandOnDisplay(int displayId, String command) {
        checkCaller();
        // 服务端二次校验：只接受白名单命令，且不能含 shell 元字符
        if (!DisplayCommand.validateRaw(command)) {
            Log.w(TAG, "拒绝非白名单命令：" + command);
            return null;
        }
        return onCommandThread(() -> exec(command), null, TIMEOUT_DISPLAY_MS);
    }

    @Override
    public boolean setDisplayRotation(int displayId, int rotation) {
        checkCaller();
        String command = rotation < 0
                ? DisplayRotation.freeCommand(Build.VERSION.SDK_INT, displayId)
                : DisplayRotation.lockCommand(Build.VERSION.SDK_INT, displayId, rotation);
        if (command == null) {
            Log.w(TAG, "当前系统不支持按屏方向锁定");
            return false;
        }
        return execOnCommandThread(command);
    }

    @Override
    public boolean setClipboardText(String text) {
        checkCaller();
        try {
            android.content.ClipboardManager clipboard =
                    (android.content.ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) return false;
            android.content.ClipData clip = android.content.ClipData.newPlainText(
                    "touch_tool", text == null ? "" : text);
            android.os.PersistableBundle extras = new android.os.PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            extras.putBoolean("android.content.extra.SUPPRESS_CLIPBOARD_OVERLAY", true);
            clip.getDescription().setExtras(extras);
            clipboard.setPrimaryClip(clip);
            return true;
        } catch (Throwable e) {
            Log.e(TAG, "设置剪贴板失败", e);
            return false;
        }
    }

    @Override
    public String getClipboardText() {
        checkCaller();
        try {
            android.content.ClipboardManager clipboard =
                    (android.content.ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null || !clipboard.hasPrimaryClip()) return "";
            android.content.ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return "";
            CharSequence text = clip.getItemAt(0).coerceToText(context);
            return text == null ? "" : text.toString();
        } catch (Throwable e) {
            Log.e(TAG, "读取剪贴板失败", e);
            return "";
        }
    }

    @Override
    public void clearClipboard() {
        checkCaller();
        try {
            android.content.ClipboardManager clipboard =
                    (android.content.ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                clipboard.clearPrimaryClip();
            } else {
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("", ""));
            }
        } catch (Throwable e) {
            Log.e(TAG, "清空剪贴板失败", e);
        }
    }

    void shutdown() {
        try {
            VirtualGamepadHost.getInstance().closeAll();
            releaseAllInternal();
        } catch (Throwable ignored) {
        }
        displayHandler.removeCallbacksAndMessages(null);
        displayThread.quitSafely();
        commandHandler.removeCallbacksAndMessages(null);
        commandThread.quitSafely();
    }

    private DisplayManager manager() throws Exception {
        if (displayManager != null) return displayManager;
        Constructor<DisplayManager> constructor = DisplayManager.class.getDeclaredConstructor(Context.class);
        constructor.setAccessible(true);
        displayManager = constructor.newInstance(context);
        return displayManager;
    }

    // 建屏线程先执行一次，失败就不排后续保活。
    private void startKeepAwake(int displayId, int flags) {
        stopKeepAwake(displayId);
        Runnable[] holder = new Runnable[1];
        holder[0] = () -> {
            if (!displays.containsKey(displayId)) return;
            if (!DisplaySystemPolicy.userActivity(displayId, flags)) {
                keepAwakeTasks.remove(displayId);
                return;
            }
            displayHandler.postDelayed(holder[0], 30_000);
        };
        keepAwakeTasks.put(displayId, holder[0]);
        holder[0].run();
    }

    private void stopKeepAwake(int displayId) {
        Runnable task = keepAwakeTasks.remove(displayId);
        if (task != null) displayHandler.removeCallbacks(task);
    }

    // 反射取 ActivityTaskManager 服务（D2 切屏用）
    private Object activityTaskManager() {
        try {
            Class<?> clazz = Class.forName("android.app.ActivityTaskManager");
            Method method = clazz.getMethod("getService");
            return method.invoke(null);
        } catch (Throwable e) {
            Log.w(TAG, "取 ActivityTaskManager 失败", e);
            return null;
        }
    }

    private static Method findMethod(Class<?> clazz, String name, Class<?>... parameterTypes) {
        for (Class<?> current = clazz; current != null; current = current.getSuperclass()) {
            try {
                Method method = current.getDeclaredMethod(name, parameterTypes);
                method.setAccessible(true);
                return method;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    // dumpsys activity activities 结果缓存 1 秒（G3）：主屏占用检查与切屏共用
    private String activityDump() {
        synchronized (dumpLock) {
            long now = SystemClock.uptimeMillis();
            if (cachedActivityDump != null && now - cachedActivityDumpAt < DUMPSYS_CACHE_MS) {
                return cachedActivityDump;
            }
            cachedActivityDump = exec("dumpsys activity activities");
            cachedActivityDumpAt = now;
            return cachedActivityDump;
        }
    }

    private boolean execOnCommandThread(String command) {
        Boolean result = onCommandThread(() -> exec(command) != null, false, TIMEOUT_INJECT_MS);
        return Boolean.TRUE.equals(result);
    }

    // 执行 root shell 命令并返回合并后的输出；失败返回 null
    private String exec(String command) {
        Process process = null;
        try {
            process = new ProcessBuilder("/system/bin/sh", "-c", command)
                    .redirectErrorStream(true)
                    .start();
            StringBuilder builder = new StringBuilder();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = process.getInputStream().read(buffer)) != -1) {
                builder.append(new String(buffer, 0, read));
            }
            int code = process.waitFor();
            String output = builder.toString();
            if (code != 0) {
                Log.w(TAG, "命令失败 code=" + code + " cmd=" + command + " out=" + output);
                return null;
            }
            return output;
        } catch (Throwable e) {
            Log.e(TAG, "命令执行异常 " + command, e);
            return null;
        } finally {
            if (process != null) process.destroy();
        }
    }

    private <T> T onDisplayThread(Callable<T> callable, T fallback, long timeoutMs) {
        return runOnThread(displayThread, displayHandler, callable, fallback, timeoutMs);
    }

    private <T> T onCommandThread(Callable<T> callable, T fallback, long timeoutMs) {
        return runOnThread(commandThread, commandHandler, callable, fallback, timeoutMs);
    }

    private <T> T runOnThread(HandlerThread thread, Handler handler, Callable<T> callable,
                              T fallback, long timeoutMs) {
        if (Looper.myLooper() == thread.getLooper()) {
            try {
                return callable.call();
            } catch (Throwable e) {
                Log.e(TAG, "后台操作失败", e);
                return fallback;
            }
        }
        FutureTask<T> task = new FutureTask<>(callable);
        if (!handler.post(task)) return fallback;
        try {
            return task.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Throwable e) {
            task.cancel(true);
            Log.e(TAG, "后台操作超时", e);
            return fallback;
        }
    }
}
