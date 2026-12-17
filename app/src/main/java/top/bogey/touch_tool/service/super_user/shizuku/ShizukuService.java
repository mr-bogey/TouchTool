package top.bogey.touch_tool.service.super_user.shizuku;

import android.annotation.SuppressLint;
import android.app.ActivityOptions;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.view.Display;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

import androidx.annotation.Keep;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.service.display.DisplayTouchInjector;
import top.bogey.touch_tool.service.display.DisplayCommand;
import top.bogey.touch_tool.service.display.DisplayFlags;
import top.bogey.touch_tool.service.display.DisplaySystemPolicy;
import top.bogey.touch_tool.service.display.DisplaySurfaceFactory;
import top.bogey.touch_tool.service.display.DisplayRotation;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.service.display.ITaskStackCallback;
import top.bogey.touch_tool.service.display.ShellContext;
import top.bogey.touch_tool.service.display.TaskDumpParser;
import top.bogey.touch_tool.service.display.TaskStackWatcher;
import top.bogey.touch_tool.service.display.WindowTaskInfo;
import top.bogey.touch_tool.service.gamepad.VirtualGamepadHost;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.shell.CommandShellSession;
import top.bogey.touch_tool.service.super_user.shell.ProcessShellStream;
import top.bogey.touch_tool.service.super_user.shell.ShellStream;
import top.bogey.touch_tool.utils.AppLog;

public class ShizukuService extends IShizukuService.Stub {
    private static final String TAG_DISPLAY = "虚拟屏";
    private static final String DISPLAY_NAME = "touch-tool";
    // UserHandle.USER_CURRENT 没有公开，数值是 -2（启动到当前用户的屏）
    private static final int USER_CURRENT = -2;
    // 按屏保活的唤醒间隔；按屏 userActivity 不可用时不做保活（不用会点亮主屏的全局唤醒）
    private static final long KEEP_AWAKE_INTERVAL_MS = 30_000;

    private CommandShellSession commandShellSession;
    // 流式进程：id → 进程，结束或停止时移除
    private final Map<Integer, ProcessShellStream> streams = new ConcurrentHashMap<>();
    private final AtomicInteger streamIds = new AtomicInteger(0);

    // 虚拟屏：displayId → VirtualDisplay，destory 与 releaseAllDisplays 时逐个释放
    private final Map<Integer, VirtualDisplay> displays = new ConcurrentHashMap<>();
    // 各屏当前启动的包：定向按键注入按包名取 uid
    private final Map<Integer, String> displayApps = new ConcurrentHashMap<>();
    // 各屏实际 flags 与 IME 策略（A4/B2 回传 App）
    private final Map<Integer, Integer> displayFlags = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> imePolicies = new ConcurrentHashMap<>();
    // 按屏保活任务：displayId → 周期 Runnable，释放时移除
    private final Map<Integer, Runnable> keepAwakeTasks = new ConcurrentHashMap<>();
    // DisplayManager/VirtualDisplay 的部分路径要求有 Looper，显示操作统一走专属线程
    private HandlerThread displayThread;
    private Handler displayHandler;
    // 命令型操作独立线程（G3）：dumpsys / am start 不再占显示线程
    private HandlerThread commandThread;
    private Handler commandHandler;
    private DisplayManager displayManager;
    // dumpsys 缓存（1 秒）：主屏占用检查与切屏共用
    private final Object dumpLock = new Object();
    private String cachedActivityDump;
    private long cachedActivityDumpAt;
    // 调用方 uid 白名单（E2）：本应用 uid、UserService 自身 uid（shell）与 root
    private volatile int appUid = -1;
    private volatile boolean appUidResolved = false;

    // 任务栈事件（H1）：注册一个 TaskStackListener，把主屏栈顶变化推回 App
    private final Object taskStackLock = new Object();
    private TaskStackWatcher taskStackWatcher;
    private volatile ITaskStackCallback taskStackCallback;
    private String lastTaskStackKey;

    // Shizuku 以 Context 构造服务时传入的 App 上下文，仅用于包管理与包名伪装
    private final Context context;

    @Keep
    public ShizukuService() {
        this(null);
    }

    @Keep
    public ShizukuService(Context context) {
        this.context = context == null ? null
                : (context.getApplicationContext() == null ? context : context.getApplicationContext());
        // Shizuku UserService 由 shell 启动，通常继承隐藏 API 豁免；这里兜底，
        // injectInputEvent / setDisplayId / startActivityAsUser / DisplayManager 构造都是隐藏 API
        try {
            HiddenApiBypass.addHiddenApiExemptions("L");
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "隐藏 API 豁免失败", e);
        }
        openSession();
    }

    @Override
    public void destory() {
        try {
            unregisterTaskStackListener(null);
        } catch (Throwable ignored) {
        }
        for (ProcessShellStream stream : streams.values()) {
            stream.kill();
        }
        streams.clear();
        // 特权服务退出前释放全部虚拟屏，避免屏上 App 窗口残留
        VirtualGamepadHost.getInstance().closeAll();
        releaseAllDisplays();
        closeSession();
        System.exit(0);
    }

    // 特权侧调用方校验（E2）：只接受本应用、UserService 自身进程与 root 的 Binder 调用。
    // 显示相关方法与剪贴板通道都先过这一层，防止同机其它拿到 binder 的进程操作屏。
    private void checkCaller() {
        int uid = Binder.getCallingUid();
        if (uid == 0 || uid == Process.myUid()) return;
        int resolved = resolveAppUid();
        if (resolved > 0) {
            if (uid == resolved) return;
        } else if (matchesAppPackage(uid)) {
            appUid = uid;
            appUidResolved = true;
            return;
        }
        // 解析不到包管理器时按「首个普通应用调用方」记住一次，避免把本应用锁在门外
        if (resolved <= 0 && uid >= 10000 && !appUidResolved) {
            appUid = uid;
            appUidResolved = true;
            AppLog.d(TAG_DISPLAY, "无法解析包名，按首个调用方记住应用 uid=" + uid);
            return;
        }
        AppLog.e(TAG_DISPLAY, "拒绝非本应用的显示调用 uid=" + uid);
        throw new SecurityException("caller uid not allowed: " + uid);
    }

    // 解析本应用 uid：优先用系统侧 PackageManager，拿不到返回 -1（调用方走包名/记住首个调用方兜底）
    private int resolveAppUid() {
        if (appUidResolved) return appUid;
        synchronized (this) {
            if (appUidResolved) return appUid;
            try {
                Context base = baseContext();
                if (base != null) {
                    int uid = base.getPackageManager()
                            .getApplicationInfo(base.getPackageName(), 0).uid;
                    appUid = uid;
                    appUidResolved = true;
                    return appUid;
                }
            } catch (Throwable ignored) {
            }
            try {
                String packageName = appPackageName();
                if (packageName != null) {
                    Object packageManager = Class.forName("android.app.AppGlobals")
                            .getMethod("getPackageManager").invoke(null);
                    Method method = packageManager.getClass().getMethod("getPackageInfo", String.class, long.class, int.class);
                    Object info = method.invoke(packageManager, packageName, 0L, 0);
                    Object applicationInfo = info == null ? null
                            : info.getClass().getField("applicationInfo").get(info);
                    if (applicationInfo != null) {
                        appUid = applicationInfo.getClass().getField("uid").getInt(applicationInfo);
                        appUidResolved = true;
                        return appUid;
                    }
                }
            } catch (Throwable ignored) {
            }
            return -1;
        }
    }

    // 本应用包名：Shizuku UserService 里 context 可能为空，按 ShellContext 的包名反推不可靠，
    // 用 ActivityThread 的当前包名兜底；仍取不到就交给「记住首个调用方」逻辑
    private String appPackageName() {
        Context base = baseContext();
        if (base != null) return base.getPackageName();
        return null;
    }

    // 按 uid 查包名，校验是否本应用（debug 包名带 .debug 后缀，运行时取当前包名）
    private boolean matchesAppPackage(int uid) {
        try {
            String packageName = appPackageName();
            if (packageName == null) return false;
            String[] packages = null;
            Object packageManager = Class.forName("android.app.AppGlobals")
                    .getMethod("getPackageManager").invoke(null);
            Object result = packageManager.getClass().getMethod("getPackagesForUid", int.class)
                    .invoke(packageManager, uid);
            if (result instanceof String[] array) packages = array;
            if (packages == null) return false;
            for (String name : packages) {
                if (packageName.equals(name)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    @Override
    public int startStream(String cmd, IStreamCallback callback) {
        if (cmd == null) return -1;
        int id = streamIds.incrementAndGet();
        try {
            ProcessShellStream stream = new ProcessShellStream(new String[]{"sh", "-c", cmd}, null, this::runDetachedScript, null,
                    new ShellStream.Listener() {
                        @Override
                        public void onLine(boolean error, String line) {
                            try {
                                callback.onLine(error, line);
                            } catch (RemoteException ignored) {
                                // 调用方已退出，进程由 stopStream 或进程结束时收尾
                            }
                        }

                        @Override
                        public void onExit(int exitCode) {
                            streams.remove(id);
                            try {
                                callback.onExit(exitCode);
                            } catch (RemoteException ignored) {
                            }
                        }
                    });
            streams.put(id, stream);
            return id;
        } catch (Exception e) {
            AppLog.e(e);
            return -1;
        }
    }

    @Override
    public void stopStream(int id) {
        ProcessShellStream stream = streams.remove(id);
        if (stream != null) stream.kill();
    }

    @Override
    public boolean writeStream(int id, String text) {
        ProcessShellStream stream = streams.get(id);
        return stream != null && stream.write(text);
    }

    @Override
    public CmdResult connectBluetooth(String target, int timeoutSeconds) {
        try {
            return ShellConnector.connectBluetooth(target, timeoutSeconds);
        } catch (Throwable e) {
            AppLog.e(e);
            return new CmdResult(false, "蓝牙连接异常：" + e);
        }
    }

    @Override
    public CmdResult connectWifi(String ssid, String password, int securityIndex, int timeoutSeconds) {
        try {
            return ShellConnector.connectWifi(ssid, password, securityIndex, timeoutSeconds);
        } catch (Throwable e) {
            AppLog.e(e);
            return new CmdResult(false, "WiFi 连接异常：" + e);
        }
    }

    // 虚拟屏 ------------------------------------------------------------------------- start

    @Override
    public int createDisplay(Surface surface, int width, int height, int densityDpi) {
        checkCaller();
        return createDisplayEx(surface, width, height, densityDpi, DisplayFlags.PRESET_DEFAULT, true);
    }

    // 建屏（A4/A3）：flags 预设 + 是否随屏结束销毁内容；实际 flags 记下来供 App 自检回显
    @Override
    public int createDisplayEx(Surface surface, int width, int height, int densityDpi,
                               int flagsPreset, boolean destroyContent) {
        checkCaller();
        if (surface == null || !surface.isValid()) return -1;
        int preset = DisplayFlags.clampPreset(flagsPreset);
        Integer displayId = runOnDisplayThread(() ->
                createDisplayInternal(surface, width, height, densityDpi, preset, destroyContent), -1);
        return displayId == null ? -1 : displayId;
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

    // 按屏执行白名单命令（E3）：服务端二次校验后再走 shell 会话
    @Override
    public String runCommandOnDisplay(int displayId, String command) {
        checkCaller();
        if (!DisplayCommand.validateRaw(command)) {
            AppLog.e(TAG_DISPLAY, "拒绝非白名单命令：" + command);
            return null;
        }
        // 直接在当前 Binder 线程执行：命令型操作已不在显示线程；按屏命令有独立超时，避免拖死调用方
        CmdResult result = runCommandWithTimeout(command, 10);
        boolean ok = result != null && result.getResult();
        AppLog.d(TAG_DISPLAY, "runCommandOnDisplay id=" + displayId + " result=" + ok
                + " outLen=" + (result == null || result.getOutput() == null ? 0 : result.getOutput().length()));
        if (!ok) return null;
        return result.getOutput();
    }

    // 锁定/恢复屏方向（A5）：Android 12+ 才有 user-rotation 命令
    @Override
    public boolean setDisplayRotation(int displayId, int rotation) {
        checkCaller();
        String command = rotation < 0
                ? DisplayRotation.freeCommand(Build.VERSION.SDK_INT, displayId)
                : DisplayRotation.lockCommand(Build.VERSION.SDK_INT, displayId, rotation);
        if (command == null) {
            AppLog.e(TAG_DISPLAY, "当前系统不支持按屏方向锁定");
            return false;
        }
        CmdResult result = runCommandWithTimeout(command, 10);
        return result != null && result.getResult();
    }

    @Override
    public boolean resizeDisplay(int displayId, Surface surface, int width, int height, int densityDpi) {
        checkCaller();
        Boolean result = runOnDisplayThread(() -> {
            VirtualDisplay virtualDisplay = displays.get(displayId);
            if (virtualDisplay == null) return false;
            try {
                virtualDisplay.resize(Math.max(width, 1), Math.max(height, 1), densityDpi <= 0 ? 320 : densityDpi);
                if (surface != null && surface.isValid()) virtualDisplay.setSurface(surface);
                return true;
            } catch (Throwable e) {
                AppLog.e(TAG_DISPLAY, "调整虚拟屏失败", e);
                return false;
            }
        }, Boolean.FALSE);
        return Boolean.TRUE.equals(result);
    }

    @Override
    public void releaseDisplay(int displayId) {
        checkCaller();
        runOnDisplayThread(() -> {
            releaseDisplayInternal(displayId);
            return Boolean.TRUE;
        }, Boolean.FALSE);
    }

    @Override
    public int releaseAllDisplays() {
        checkCaller();
        Integer count = runOnDisplayThread(() -> {
            int total = displays.size();
            for (Integer displayId : new ArrayList<>(displays.keySet())) {
                releaseDisplayInternal(displayId);
            }
            return total;
        }, 0);
        return count == null ? 0 : count;
    }

    @Override
    public int startAppOnDisplay(int displayId, String packageName) {
        checkCaller();
        if (packageName == null || packageName.isEmpty()) return IDisplayService.START_NO_LAUNCH_INTENT;
        // 命令线程（G3）：启动包含 dumpsys 与 am 回退，不占显示线程
        Integer code = runOnCommandThread(() -> startAppInternal(displayId, packageName), IDisplayService.START_FAILED);
        return code == null ? IDisplayService.START_FAILED : code;
    }

    @Override
    public boolean moveTaskToDisplay(int taskId, int displayId) {
        checkCaller();
        Boolean result = runOnCommandThread(() -> {
            // 优先走官方 shell 命令：Android 17 上反射 moveTaskToDisplay 可能返回成功但实际不搬
            CmdResult shellMoved = runCommand("cmd activity display move-stack " + taskId + " " + displayId);
            if (shellMoved != null && shellMoved.getResult()) return true;
            Object service = activityTaskManager();
            if (service == null) return false;
            // 不同系统版本的方法名不同：moveTaskToDisplay / moveRootTaskToDisplay
            for (String name : new String[]{"moveTaskToDisplay", "moveRootTaskToDisplay"}) {
                try {
                    Method method = findMethod(service.getClass(), name, int.class, int.class);
                    if (method == null) continue;
                    method.invoke(service, taskId, displayId);
                    return true;
                } catch (Throwable ignored) {
                }
            }
            AppLog.e(TAG_DISPLAY, "moveTaskToDisplay 不可用（系统接口被裁剪）");
            return false;
        }, Boolean.FALSE);
        return Boolean.TRUE.equals(result);
    }

    @Override
    public int topTaskId(int displayId) {
        checkCaller();
        Integer taskId = runOnCommandThread(() -> {
            Object service = activityTaskManager();
            if (service == null) return -1;
            // getTasks 的参数列表各版本不同，按「前两个参数是 int/boolean、中间是 boolean/int」匹配
            for (Method method : service.getClass().getMethods()) {
                if (!"getTasks".equals(method.getName())) continue;
                Class<?>[] types = method.getParameterTypes();
                try {
                    method.setAccessible(true);
                    List<?> tasks;
                    if (types.length == 4) {
                        tasks = (List<?>) method.invoke(service, 1, false, false, displayId);
                    } else if (types.length == 5) {
                        tasks = (List<?>) method.invoke(service, 1, false, false, displayId, false);
                    } else {
                        continue;
                    }
                    if (tasks == null || tasks.isEmpty()) return -1;
                    Object task = tasks.get(0);
                    Method getTaskId = findMethod(task.getClass(), "getTaskId");
                    if (getTaskId == null) return -1;
                    Object id = getTaskId.invoke(task);
                    return id instanceof Integer ? (Integer) id : -1;
                } catch (Throwable ignored) {
                }
            }
            return -1;
        }, -1);
        return taskId == null ? -1 : taskId;
    }

    @Override
    public WindowTaskInfo topWindowTask(int displayId) {
        checkCaller();
        // 复用 1 秒缓存：小窗检测会按事件 + 轮询查询，避免每次都跑一遍 dumpsys
        return runOnCommandThread(() -> {
            CmdResult dump = activityDump();
            if (dump == null || !dump.getResult()) return null;
            return TaskDumpParser.topWindowTask(dump.getOutput(), displayId);
        }, null);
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
                TaskStackWatcher watcher = new TaskStackWatcher(ensureCommandHandler(), this::onTaskStackChanged, () -> taskStackCallback);
                if (TaskStackWatcher.register(watcher)) {
                    taskStackWatcher = watcher;
                } else {
                    AppLog.e(TAG_DISPLAY, "TaskStackListener 注册失败，继续用无障碍/轮询兜底");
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

    // 任务栈变化：查询主屏栈顶（dumpsys），去重后推回 App；查询失败不回调
    private void onTaskStackChanged() {
        ITaskStackCallback callback;
        synchronized (taskStackLock) {
            callback = taskStackCallback;
        }
        if (callback == null) return;
        WindowTaskInfo info = runOnCommandThread(() -> {
            CmdResult dump = activityDump();
            if (dump == null || !dump.getResult()) return null;
            return TaskDumpParser.topWindowTask(dump.getOutput(), Display.DEFAULT_DISPLAY);
        }, null);
        if (info == null || info.packageName == null || info.packageName.isEmpty()) return;
        String key = info.taskId + "|" + info.packageName + "|" + info.activityName;
        synchronized (taskStackLock) {
            if (callback != taskStackCallback || key.equals(lastTaskStackKey)) return;
            lastTaskStackKey = key;
        }
        try {
            callback.onTaskStackChanged(Display.DEFAULT_DISPLAY, info.taskId, info.packageName, info.activityName);
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "任务栈回调失败", e);
        }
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
        String result = runOnCommandThread(
                () -> VirtualGamepadHost.getInstance().open(displayId, deviceName), "服务未就绪");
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
        Boolean result = runOnCommandThread(
                () -> VirtualGamepadHost.getInstance().injectKey(displayId, keyCode, durationMs, targetUid),
                Boolean.FALSE);
        return Boolean.TRUE.equals(result);
    }

    @Override
    public boolean injectGamepadStick(int displayId, float lx, float ly, float rx, float ry,
                                      float lt, float rt, int durationMs, int targetUid) {
        checkCaller();
        Boolean result = runOnCommandThread(
                () -> VirtualGamepadHost.getInstance().injectMotion(displayId, lx, ly, rx, ry,
                        lt, rt, durationMs, targetUid), Boolean.FALSE);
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
        Boolean result = runOnCommandThread(() -> {
            if (injectMotionTap(displayId, x, y)) return true;
            // 回退：shell 的 input 命令（兼容性最好）
            CmdResult cmdResult = runCommand("input -d " + displayId + " tap " + x + " " + y);
            return cmdResult != null && cmdResult.getResult();
        }, Boolean.FALSE);
        return Boolean.TRUE.equals(result);
    }

    @Override
    public boolean injectKey(int displayId, int keyCode) {
        checkCaller();
        Boolean result = runOnCommandThread(() -> {
            // 系统按键按「焦点窗口」路由、不认事件上的 displayId：13+ 先试定向投给该屏顶部任务的 uid，
            // 不行再退回 shell 的 input -d（兼容性最好）
            if (injectKeyTargeted(displayId, keyCode)) return true;
            CmdResult cmdResult = runCommand("input -d " + displayId + " keyevent " + keyCode);
            return cmdResult != null && cmdResult.getResult();
        }, Boolean.FALSE);
        return Boolean.TRUE.equals(result);
    }

    @Override
    public boolean injectStroke(int displayId, int[] xs, int[] ys, long[] times) {
        checkCaller();
        if (xs == null || ys == null || times == null) return false;
        if (xs.length == 0 || xs.length != ys.length || xs.length != times.length) return false;
        if (xs.length == 1) return injectTap(displayId, xs[0], ys[0]);
        Boolean result = runOnCommandThread(() -> {
            if (injectMotionStroke(displayId, xs, ys, times)) return true;
            // 回退：input -d swipe（只保留首尾两点与总时长）
            int duration = (int) Math.min(Math.max(times[times.length - 1], 100), 10000);
            CmdResult cmdResult = runCommand("input -d " + displayId + " swipe "
                    + xs[0] + " " + ys[0] + " " + xs[xs.length - 1] + " " + ys[ys.length - 1] + " " + duration);
            return cmdResult != null && cmdResult.getResult();
        }, Boolean.FALSE);
        return Boolean.TRUE.equals(result);
    }

    // 分步触摸注入（预览悬浮窗实时拖拽用）：DOWN/MOVE/UP 各自一次 Binder 调用，MOVE 由客户端 8ms 节流。
    // 不走命令线程，避免 dumpsys/am 占住线程时拖动事件排队。
    private volatile long touchDownTime = 0L;

    @Override
    public boolean injectDown(int displayId, float x, float y) {
        checkCaller();
        long now = SystemClock.uptimeMillis();
        boolean sent = injectMotionEvent(displayId, MotionEvent.ACTION_DOWN, x, y, now, now);
        touchDownTime = sent ? now : 0;
        return sent;
    }

    @Override
    public boolean injectMove(int displayId, float x, float y) {
        checkCaller();
        long downTime = touchDownTime;
        if (downTime == 0L) return false;
        return injectMotionEvent(displayId, MotionEvent.ACTION_MOVE, x, y, downTime, SystemClock.uptimeMillis());
    }

    @Override
    public boolean injectUp(int displayId, float x, float y) {
        return endTouch(displayId, x, y, MotionEvent.ACTION_UP);
    }

    @Override
    public boolean injectCancel(int displayId, float x, float y) {
        return endTouch(displayId, x, y, MotionEvent.ACTION_CANCEL);
    }

    // 结束分步注入；取消手势不触发目标应用的点击。
    private boolean endTouch(int displayId, float x, float y, int action) {
        checkCaller();
        long downTime = touchDownTime;
        if (downTime == 0L) return false;
        boolean sent = injectMotionEvent(displayId, action, x, y, downTime, SystemClock.uptimeMillis());
        if (sent || action == MotionEvent.ACTION_CANCEL) touchDownTime = 0L;
        return sent;
    }

    private boolean injectMotionEvent(int displayId, int action, float x, float y, long downTime, long eventTime) {
        MotionEvent event = null;
        try {
            event = MotionEvent.obtain(downTime, eventTime, action, x, y, 0);
            setEventDisplayId(event, displayId);
            return injectInputEvent(event);
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "分步触摸注入失败 action=" + action, e);
            return false;
        } finally {
            if (event != null) event.recycle();
        }
    }

    @Override
    public boolean setClipboardText(String text) {
        checkCaller();
        try {
            ClipboardManager clipboard = clipboard();
            if (clipboard == null) return false;
            ClipData clip = ClipData.newPlainText("", text == null ? "" : text);
            android.os.PersistableBundle persistable = new android.os.PersistableBundle();
            persistable.putBoolean("android.content.extra.IS_SENSITIVE", true);
            persistable.putBoolean("android.content.extra.SUPPRESS_CLIPBOARD_OVERLAY", true);
            clip.getDescription().setExtras(persistable);
            clipboard.setPrimaryClip(clip);
            return true;
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "设置剪贴板失败", e);
            return false;
        }
    }

    @Override
    public String getClipboardText() {
        checkCaller();
        try {
            ClipboardManager clipboard = clipboard();
            if (clipboard == null || !clipboard.hasPrimaryClip()) return "";
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return "";
            CharSequence text = clip.getItemAt(0).coerceToText(new ShellContext(baseContext()));
            return text == null ? "" : text.toString();
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "读取剪贴板失败", e);
            return "";
        }
    }

    @Override
    public void clearClipboard() {
        checkCaller();
        try {
            ClipboardManager clipboard = clipboard();
            if (clipboard == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                clipboard.clearPrimaryClip();
            } else {
                clipboard.setPrimaryClip(ClipData.newPlainText("", ""));
            }
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "清空剪贴板失败", e);
        }
    }

    // UserService 的 uid 是 shell、Context 包名却是 App，剪贴板服务会校验包名归属；
    // 用 ShellContext 构造 ClipboardManager 才能以 com.android.shell 身份写入
    private ClipboardManager clipboard() throws Exception {
        Context base = baseContext();
        if (base == null) return null;
        Context shell = new ShellContext(base);
        try {
            java.lang.reflect.Constructor<ClipboardManager> constructor =
                    ClipboardManager.class.getDeclaredConstructor(Context.class, android.os.Handler.class);
            constructor.setAccessible(true);
            return constructor.newInstance(shell, null);
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "构造 shell 剪贴板失败，回退普通 Context", e);
            return (ClipboardManager) base.getSystemService(Context.CLIPBOARD_SERVICE);
        }
    }

    @Override
    public boolean injectKeyCombination(int displayId, int[] keyCodes) {
        checkCaller();
        if (keyCodes == null || keyCodes.length == 0) return false;
        Boolean result = runOnCommandThread(() -> {
            StringBuilder command = new StringBuilder("input -d ").append(displayId).append(" keycombination");
            for (int keyCode : keyCodes) command.append(' ').append(keyCode);
            CmdResult cmdResult = runCommand(command.toString());
            return cmdResult != null && cmdResult.getResult();
        }, Boolean.FALSE);
        return Boolean.TRUE.equals(result);
    }

    private int createDisplayInternal(Surface surface, int width, int height, int densityDpi,
                                      int preset, boolean destroyContent) {
        int w = Math.max(width, 1);
        int h = Math.max(height, 1);
        int dpi = densityDpi <= 0 ? 320 : densityDpi;
        // 兼容预设：直接用非可信标志建屏，避免部分 ROM 在可信路径上抢焦点
        try {
            return createDisplayWith(surface, w, h, dpi, true, preset, destroyContent);
        } catch (SecurityException e) {
            AppLog.e(TAG_DISPLAY, "带可信标志建屏被拒绝：" + e.getMessage());
            // 包名与 uid 不匹配时，进程内的 DisplayManagerGlobal 可能已用别的 Context 初始化过：
            // 重置单例后再按 ShellContext 重建一次
            if (isPackageMismatch(e)) {
                resetDisplayManagerGlobal();
                try {
                    return createDisplayWith(surface, w, h, dpi, true, preset, destroyContent);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "建屏失败", e);
            if (!(e instanceof SecurityException)) return -1;
        }

        // 有的系统 shell 没有 ADD_TRUSTED_DISPLAY：去掉可信标志再建一次，
        // 代价是这块屏没有自己的焦点，主屏焦点可能被短暂影响
        try {
            return createDisplayWith(surface, w, h, dpi, false, preset, destroyContent);
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "去掉可信标志后建屏仍失败", e);
            return -1;
        }
    }

    private int createDisplayWith(Surface surface, int width, int height, int densityDpi,
                                  boolean trusted, int preset, boolean destroyContent) throws Exception {
        DisplayManager manager = displayManager();
        int flags = DisplayFlags.of(Build.VERSION.SDK_INT, trusted && preset != DisplayFlags.PRESET_COMPAT,
                preset, destroyContent);
        VirtualDisplay virtualDisplay = DisplaySurfaceFactory.create(manager, DISPLAY_NAME, width, height, densityDpi, surface, flags);
        if (virtualDisplay == null) return -1;
        int displayId = virtualDisplay.getDisplay().getDisplayId();
        displays.put(displayId, virtualDisplay);
        displayFlags.put(displayId, flags);
        AppLog.d(TAG_DISPLAY, "已创建虚拟屏 displayId=" + displayId + " trusted=" + trusted
                + " preset=" + preset + " flags=" + flags);
        imePolicies.put(displayId, DisplaySystemPolicy.applyImePolicy(displayId, flags));
        if ((flags & DisplayFlags.OWN_DISPLAY_GROUP) != 0) startKeepAwake(displayId, flags);
        return displayId;
    }

    private void releaseDisplayInternal(int displayId) {
        VirtualGamepadHost.getInstance().close(displayId);
        stopKeepAwake(displayId);
        displayApps.remove(displayId);
        displayFlags.remove(displayId);
        imePolicies.remove(displayId);
        VirtualDisplay virtualDisplay = displays.remove(displayId);
        if (virtualDisplay == null) return;
        try {
            virtualDisplay.release();
            AppLog.d(TAG_DISPLAY, "已释放虚拟屏 displayId=" + displayId);
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "释放虚拟屏失败", e);
        }
    }

    private int startAppInternal(int displayId, String packageName) {
        try {
            Context base = baseContext();
            if (base == null) return IDisplayService.START_FAILED;
            Intent launchIntent = base.getPackageManager().getLaunchIntentForPackage(packageName);
            if (launchIntent == null) return IDisplayService.START_NO_LAUNCH_INTENT;
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

            // 用户正在主屏用这个 App：不把用户正在看的界面挪走
            String topPackage = topVisibleTaskPackage(Display.DEFAULT_DISPLAY);
            if (packageName.equals(topPackage)) {
                AppLog.d(TAG_DISPLAY, "目标应用正在主屏前台，跳过启动到虚拟屏：" + packageName);
                return IDisplayService.START_IN_USE_ON_MAIN;
            }

            boolean started = false;
            if (startWithActivityTaskManager(launchIntent, displayId)) {
                started = true;
            } else if (startWithShell(launchIntent, displayId)) {
                started = true;
            }
            if (started) {
                displayApps.put(displayId, packageName);
                return IDisplayService.START_OK;
            }
            return IDisplayService.START_FAILED;
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "启动到虚拟屏失败", e);
            return IDisplayService.START_FAILED;
        }
    }

    // 反射 IActivityTaskManager.startActivityAsUser（12 参数），带 setLaunchDisplayId 的 options
    private boolean startWithActivityTaskManager(Intent intent, int displayId) {
        Object service = activityTaskManager();
        if (service == null) return false;
        Method startActivityAsUser = null;
        for (Method method : service.getClass().getMethods()) {
            if (!"startActivityAsUser".equals(method.getName())) continue;
            Class<?>[] types = method.getParameterTypes();
            if (types.length == 12 && types[3] == Intent.class) {
                startActivityAsUser = method;
                break;
            }
        }
        if (startActivityAsUser == null) return false;
        try {
            startActivityAsUser.setAccessible(true);
            ActivityOptions activityOptions = ActivityOptions.makeBasic();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                activityOptions.setLaunchDisplayId(displayId);
            }
            Bundle options = activityOptions.toBundle();
            Object result = startActivityAsUser.invoke(service,
                    null, ShellContext.PACKAGE_NAME, null, intent, null,
                    null, null, 0, 0, null, options, USER_CURRENT);
            int code = result instanceof Integer ? (Integer) result : IDisplayService.START_FAILED;
            return code >= 0;
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "startActivityAsUser 失败，回退 am start", e);
            return false;
        }
    }

    private boolean startWithShell(Intent intent, int displayId) {
        ComponentName component = intent.getComponent();
        if (component == null) return false;
        StringBuilder command = new StringBuilder("am start --display ").append(displayId);
        if (intent.getAction() != null) command.append(" -a ").append(intent.getAction());
        command.append(" -n ").append(component.getPackageName()).append('/').append(component.getClassName());
        if (intent.getCategories() != null) {
            for (String category : intent.getCategories()) command.append(" -c ").append(category);
        }
        CmdResult result = runCommand(command.toString());
        return isCommandSuccess(result);
    }

    // am start 失败时退出码也可能是 0，按输出里的错误关键字再判一次
    private static boolean isCommandSuccess(CmdResult result) {
        if (result == null || !result.getResult()) return false;
        String output = result.getOutput();
        if (output == null) return true;
        return !output.contains("Error:") && !output.contains("Exception:") && !output.contains("does not exist");
    }

    private synchronized DisplayManager displayManager() throws Exception {
        if (displayManager != null) return displayManager;
        Context base = baseContext();
        if (base == null) throw new IllegalStateException("无法取得 shell 上下文");
        // 不能直接用 App 的 Context：DisplayManager 绑定的包名必须属于调用方 uid（shell 是 com.android.shell）
        Constructor<DisplayManager> constructor = DisplayManager.class.getDeclaredConstructor(Context.class);
        constructor.setAccessible(true);
        displayManager = constructor.newInstance(new ShellContext(base));
        return displayManager;
    }

    private Context baseContext() {
        if (context != null) return context;
        // Shizuku UserService 里不一定拿得到构造参数，按 ActivityThread 兜底
        try {
            Class<?> activityThreadClass = Class.forName("android.app.ActivityThread");
            Object thread = activityThreadClass.getMethod("currentActivityThread").invoke(null);
            if (thread != null) {
                Object systemContext = activityThreadClass.getMethod("getSystemContext").invoke(thread);
                if (systemContext instanceof Context) return (Context) systemContext;
            }
            Object application = activityThreadClass.getMethod("currentApplication").invoke(null);
            if (application instanceof Context) return (Context) application;
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "取 shell 上下文失败", e);
        }
        return null;
    }

    private synchronized void resetDisplayManagerGlobal() {
        displayManager = null;
        try {
            Class<?> globalClass = Class.forName("android.hardware.display.DisplayManagerGlobal");
            Field instance = globalClass.getDeclaredField("sInstance");
            instance.setAccessible(true);
            instance.set(null, null);
            AppLog.d(TAG_DISPLAY, "已重置 DisplayManagerGlobal，将按 ShellContext 重建");
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "重置 DisplayManagerGlobal 失败", e);
        }
    }

    private static boolean isPackageMismatch(Throwable throwable) {
        Throwable cause = throwable;
        for (int i = 0; i < 4 && cause != null; i++) {
            String message = cause.getMessage();
            if (message != null) {
                String lower = message.toLowerCase(Locale.ROOT);
                if (lower.contains("package") || lower.contains("calling uid")) return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private boolean injectMotionTap(int displayId, int x, int y) {
        MotionEvent down = null;
        MotionEvent up = null;
        try {
            long now = SystemClock.uptimeMillis();
            down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
            up = MotionEvent.obtain(now, now + 50, MotionEvent.ACTION_UP, x, y, 0);
            setEventDisplayId(down, displayId);
            setEventDisplayId(up, displayId);
            return injectInputEvent(down) && injectInputEvent(up);
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "注入点击失败", e);
            return false;
        } finally {
            if (down != null) down.recycle();
            if (up != null) up.recycle();
        }
    }

    private boolean injectMotionStroke(int displayId, int[] xs, int[] ys, long[] times) {
        // 一笔有节奏的滑动：时间上限约 10 秒
        if (times[times.length - 1] > 10000) return false;
        MotionEvent down = null;
        try {
            long start = SystemClock.uptimeMillis();
            down = MotionEvent.obtain(start, start, MotionEvent.ACTION_DOWN, xs[0], ys[0], 0);
            setEventDisplayId(down, displayId);
            if (!injectInputEvent(down)) return false;

            for (int i = 1; i < xs.length; i++) {
                long wait = start + times[i] - SystemClock.uptimeMillis();
                if (wait > 0) Thread.sleep(wait);
                MotionEvent move = MotionEvent.obtain(start, start + times[i], MotionEvent.ACTION_MOVE, xs[i], ys[i], 0);
                setEventDisplayId(move, displayId);
                boolean injected = injectInputEvent(move);
                move.recycle();
                if (!injected) return false;
            }

            long end = start + times[times.length - 1];
            MotionEvent up = MotionEvent.obtain(start, end, MotionEvent.ACTION_UP, xs[xs.length - 1], ys[ys.length - 1], 0);
            setEventDisplayId(up, displayId);
            boolean injected = injectInputEvent(up);
            up.recycle();
            return injected;
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "注入滑动失败", e);
            return false;
        } finally {
            if (down != null) down.recycle();
        }
    }

    private static void setEventDisplayId(InputEvent event, int displayId) {
        try {
            Method method = InputEvent.class.getMethod("setDisplayId", int.class);
            method.setAccessible(true);
            method.invoke(event, displayId);
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "设置事件屏号失败", e);
        }
    }

    private static boolean injectInputEvent(InputEvent event) {
        try {
            Class<?> inputManagerClass = Class.forName("android.hardware.input.InputManager");
            Method getInstance = inputManagerClass.getDeclaredMethod("getInstance");
            getInstance.setAccessible(true);
            Object inputManager = getInstance.invoke(null);
            if (inputManager == null) return false;
            Method inject = inputManagerClass.getMethod("injectInputEvent", InputEvent.class, int.class);
            inject.setAccessible(true);
            // 0 = INJECT_INPUT_EVENT_MODE_ASYNC
            Object result = inject.invoke(inputManager, event, 0);
            return Boolean.TRUE.equals(result);
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "注入输入事件失败", e);
            return false;
        }
    }

    // Android 13+ 的定向注入：injectInputEvent(event, mode, targetUid)，让按键进入指定屏的顶部任务
    private static boolean injectInputEvent(InputEvent event, int targetUid) {
        try {
            Class<?> inputManagerClass = Class.forName("android.hardware.input.InputManager");
            Method getInstance = inputManagerClass.getDeclaredMethod("getInstance");
            getInstance.setAccessible(true);
            Object inputManager = getInstance.invoke(null);
            if (inputManager == null) return false;
            Method inject = inputManagerClass.getMethod("injectInputEvent", InputEvent.class, int.class, int.class);
            inject.setAccessible(true);
            Object result = inject.invoke(inputManager, event, 0, targetUid);
            return Boolean.TRUE.equals(result);
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "定向注入失败", e);
            return false;
        }
    }

    private boolean injectKeyTargeted(int displayId, int keyCode) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false;
        int targetUid = targetUidOnDisplay(displayId);
        if (targetUid <= 0) return false;
        try {
            long now = SystemClock.uptimeMillis();
            KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0);
            KeyEvent up = new KeyEvent(now, now + 1, KeyEvent.ACTION_UP, keyCode, 0);
            setEventDisplayId(down, displayId);
            setEventDisplayId(up, displayId);
            return injectInputEvent(down, targetUid) && injectInputEvent(up, targetUid);
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "定向按键注入失败", e);
            return false;
        }
    }

    private int targetUidOnDisplay(int displayId) {
        String packageName = displayApps.get(displayId);
        if (packageName == null) return -1;
        Context base = baseContext();
        if (base == null) return -1;
        try {
            return base.getPackageManager().getApplicationInfo(packageName, 0).uid;
        } catch (Throwable e) {
            return -1;
        }
    }

    // 按屏保活：每 30 秒给该屏补一次用户活动，避免自成一组的屏跟随主屏休眠
    private void startKeepAwake(int displayId, int flags) {
        Handler handler = ensureDisplayHandler();
        if (handler == null) return;
        stopKeepAwake(displayId);
        Runnable[] holder = new Runnable[1];
        holder[0] = () -> {
            if (!displays.containsKey(displayId)) return;
            if (!DisplaySystemPolicy.userActivity(displayId, flags)) {
                // 当前系统拿不到 per-display 唤醒接口：不保活，也不退回会点亮主屏的全局唤醒
                keepAwakeTasks.remove(displayId);
                return;
            }
            if (displays.containsKey(displayId)) {
                handler.postDelayed(holder[0], KEEP_AWAKE_INTERVAL_MS);
            }
        };
        keepAwakeTasks.put(displayId, holder[0]);
        holder[0].run();
    }

    private void stopKeepAwake(int displayId) {
        Runnable task = keepAwakeTasks.remove(displayId);
        if (task != null && displayHandler != null) {
            displayHandler.removeCallbacks(task);
        }
    }

    // 主屏顶部可见任务的包名（用于「用户正在主屏使用该 App」检查）：dumpsys 结果按 1 秒缓存
    private String topVisibleTaskPackage(int displayId) {
        CmdResult result = activityDump();
        if (result == null) return null;
        return TaskDumpParser.topVisiblePackage(result.getOutput(), displayId);
    }

    private CmdResult activityDump() {
        synchronized (dumpLock) {
            long now = SystemClock.uptimeMillis();
            if (cachedActivityDump != null && now - cachedActivityDumpAt < 1_000) {
                return new CmdResult(true, cachedActivityDump);
            }
            CmdResult result = runCommand("dumpsys activity activities");
            if (result != null && result.getResult()) {
                cachedActivityDump = result.getOutput();
                cachedActivityDumpAt = now;
            }
            return result;
        }
    }

    // 反射拿系统服务：targetSdk 37 下 lint 会按 BlockedPrivateApi 拦 release 构建，
    // 这里本来就用 try/catch 兜底（拿不到就退回 dumpsys 解析），所以显式抑制
    @SuppressLint("BlockedPrivateApi")
    private Object activityTaskManager() {
        try {
            Class<?> clazz = Class.forName("android.app.ActivityTaskManager");
            Method getService = clazz.getDeclaredMethod("getService");
            getService.setAccessible(true);
            return getService.invoke(null);
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "获取 ActivityTaskManager 失败", e);
            return null;
        }
    }

    private static Method findMethod(Class<?> clazz, String name, Class<?>... parameterTypes) {
        try {
            Method method = clazz.getMethod(name, parameterTypes);
            method.setAccessible(true);
            return method;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private synchronized Handler ensureDisplayHandler() {
        if (displayHandler != null) return displayHandler;
        try {
            displayThread = new HandlerThread("touch-tool-display");
            displayThread.start();
            displayHandler = new Handler(displayThread.getLooper());
            return displayHandler;
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "创建显示线程失败", e);
            return null;
        }
    }

    // 命令线程（G3）：dumpsys / am / input 等耗时命令不占显示线程
    private synchronized Handler ensureCommandHandler() {
        if (commandHandler != null) return commandHandler;
        try {
            commandThread = new HandlerThread("touch-tool-command");
            commandThread.start();
            commandHandler = new Handler(commandThread.getLooper());
            return commandHandler;
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "创建命令线程失败", e);
            return null;
        }
    }

    private <T> T runOnDisplayThread(Callable<T> callable, T fallback) {
        Handler handler = ensureDisplayHandler();
        if (handler == null) return fallback;
        FutureTask<T> task = new FutureTask<>(callable);
        if (!handler.post(task)) return fallback;
        try {
            return task.get(20, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            AppLog.e(TAG_DISPLAY, "显示操作超时", e);
            return fallback;
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "显示操作失败", e);
            return fallback;
        }
    }

    private <T> T runOnCommandThread(Callable<T> callable, T fallback) {
        Handler handler = ensureCommandHandler();
        if (handler == null) return fallback;
        if (Looper.myLooper() == handler.getLooper()) {
            try {
                return callable.call();
            } catch (Exception e) {
                AppLog.e(TAG_DISPLAY, "执行命令失败", e);
                return fallback;
            }
        }
        FutureTask<T> task = new FutureTask<>(callable);
        if (!handler.post(task)) return fallback;
        try {
            return task.get(15, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            AppLog.e(TAG_DISPLAY, "命令执行超时", e);
            return fallback;
        } catch (Throwable e) {
            AppLog.e(TAG_DISPLAY, "命令执行失败", e);
            return fallback;
        }
    }

    // 虚拟屏 ------------------------------------------------------------------------- end

    @Override
    public CmdResult runCommand(String cmd) {
        return runCommandWithTimeout(cmd, CommandShellSession.DEFAULT_TIMEOUT_SECONDS);
    }

    @Override
    public CmdResult runCommandWithTimeout(String cmd, int timeoutSeconds) {
        // 会话在超时清理后作废，这里按需重开
        if (commandShellSession == null || !commandShellSession.isValid()) openSession();
        if (commandShellSession == null) return null;
        return commandShellSession.runCommand(cmd, timeoutSeconds);
    }

    private void openSession() {
        closeSession();
        try {
            commandShellSession = new CommandShellSession("sh", this::runDetachedScript);
        } catch (Exception e) {
            AppLog.e(e);
        }
    }

    private void closeSession() {
        if (commandShellSession != null) {
            commandShellSession.close();
            commandShellSession = null;
        }
    }

    // 超时清理走独立 sh 进程：持久会话此刻正卡在挂起的命令上，不能再往里写
    private void runDetachedScript(String script) {
        try {
            ProcessBuilder builder = new ProcessBuilder("sh", "-c", script);
            builder.redirectErrorStream(true);
            java.lang.Process process = builder.start();
            byte[] buffer = new byte[1024];
            while (process.getInputStream().read(buffer) != -1) {
                // 丢弃输出
            }
        } catch (Exception e) {
            AppLog.e(e);
        }
    }
}
