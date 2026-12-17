package top.bogey.touch_tool.service;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.annotation.SuppressLint;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.hardware.HardwareBuffer;
import android.location.Location;
import android.location.LocationManager;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.SparseArray;
import android.view.Display;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.MutableLiveData;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.start.BroadcastStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.action.start.TimeStartAction;
import top.bogey.touch_tool.bean.action.start.UdpReceiveStartAction;
import top.bogey.touch_tool.bean.action.start.HttpServerStartAction;
import top.bogey.touch_tool.bean.action.start.CountdownStartAction;
import top.bogey.touch_tool.bean.action.start.SunriseSunsetStartAction;
import top.bogey.touch_tool.bean.action.start.InvertStartAction;
import top.bogey.touch_tool.bean.action.start.SensorStartAction;
import top.bogey.touch_tool.bean.action.start.VolumeKeyStartAction;
import top.bogey.touch_tool.bean.action.start.MediaButtonStartAction;
import top.bogey.touch_tool.utils.gamepad.GamepadEvent;
import top.bogey.touch_tool.utils.gamepad.GamepadInputManager;
import top.bogey.touch_tool.bean.action.start.ApplicationInstalledStartAction;
import top.bogey.touch_tool.bean.action.start.LogcatStartAction;
import top.bogey.touch_tool.bean.action.start.CronTriggerAction;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.UdpReceiverService;
import top.bogey.touch_tool.service.capture.CaptureService;
import top.bogey.touch_tool.service.receiver.BootCompletedReceiver;
import top.bogey.touch_tool.service.receiver.SystemEventReceiver;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.ui.InstantActivity;
import top.bogey.touch_tool.ui.PermissionActivity;
import top.bogey.touch_tool.ui.custom.float_view.KeepAliveFloatView;
import top.bogey.touch_tool.ui.play.PlayFloatView;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.SunriseSunsetUtil;
import top.bogey.touch_tool.utils.ThemeUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;
import top.bogey.touch_tool.utils.event.EventBus;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;
import top.bogey.touch_tool.utils.sensor.InvertConfig;
import top.bogey.touch_tool.utils.thread.BranchLimiter;
import top.bogey.touch_tool.utils.timing.TimedTask;

@SuppressLint("AccessibilityPolicy")
public class MainAccessibilityService extends AccessibilityService {
    static {
        System.loadLibrary("native");
    }

    public static final MutableLiveData<Boolean> enabled = new MutableLiveData<>(false);
    public static final MutableLiveData<Boolean> connected = new MutableLiveData<>(false);
    // 仅主线程的连接回调递增，供后台重启区分旧连接与新连接。
    static volatile long connectionGeneration;

    public static final String INTENT_KEY_DELETE_URI = "INTENT_KEY_DELETE_URI";
    public static final String URI = "URI";
    public static final String INTENT_KEY_AUTO_BACKUP = "INTENT_KEY_AUTO_BACKUP";

    private SystemEventReceiver systemEventReceiver;
    private final TaskInfoSummary taskInfoSummary = TaskInfoSummary.getInstance();
    // 无障碍事件上总线的节流器（G8）：每类事件最小间隔 100ms，窗口内容变化最多 10 次/秒
    private final top.bogey.touch_tool.utils.tree.EventThrottle a11yEventThrottle =
            new top.bogey.touch_tool.utils.tree.EventThrottle(100);

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        // 事件处理里抛异常会让系统把服务判定为崩溃并停用，这里统一兜底记录
        try {
            handleAccessibilityEvent(event);
        } catch (Throwable e) {
            AppLog.e("无障碍事件", "onAccessibilityEvent 异常", e);
        }
    }

    private void handleAccessibilityEvent(AccessibilityEvent event) {
        // 每个事件都拼 event.toString() 开销很大，默认不记录，调试时可在日志弹窗开启
        if (SettingSaver.APP_LOG_EVENT.get()) AppLog.d("事件", "onAccessibilityEvent: " + event);
        // 窗口变化事件不带包名与类名，这里按需取值
        String packageName = event.getPackageName() == null ? null : event.getPackageName().toString();
        String className = event.getClassName() == null ? null : event.getClassName().toString();

        int eventType = event.getEventType();
        int displayId = displayIdOf(event);
        // 窗口切换时同步目标应用的声音归属，副屏不驱动主屏触发器与活动日志。
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            top.bogey.touch_tool.service.display.DisplaySession.onAppWindow(displayId, packageName);
        }
        boolean mainDisplay = displayId == Display.DEFAULT_DISPLAY;
        if (eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            // 窗口列表变化按屏通知：虚拟屏上的等待/快照类动作据此刷新
            EventBus.emit(EventBus.EVENT_A11Y_WINDOWS_CHANGED, displayId);
            // 主屏窗口变化可能来自系统小窗：交给检测器判断 freeform（P1/P2）
            if (mainDisplay) top.bogey.touch_tool.utils.app.SmallWindowWatch.onWindowsChanged();
        }
        // 事件驱动等待（G8）：按类型节流后上总线，洪泛的窗口内容变化最多 10 次/秒
        if (a11yEventThrottle.allow(eventType)) {
            EventBus.emit(EventBus.EVENT_A11Y_EVENT, eventType, packageName, event.getEventTime(), displayId);
        }
        if (!mainDisplay) return;
        // 主屏占用检测：任务在虚拟屏用的 App 被用户在主屏打开时暂停，切走后自动继续
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            top.bogey.touch_tool.utils.app.MainScreenWatch.onWindowsChanged();
            top.bogey.touch_tool.service.display.AppTakeoverController.changed();
        }
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (packageName == null || className == null) return;
            if (packageName.isEmpty() || className.isEmpty()) return;
            // 采集窗口事件，供设置页的日志查看，不去重
            AppLog.add(AppLog.CATEGORY_ACTIVITY, packageName, className);
            // 桌面应用需要检查实际界面与事件是否匹配
            if (taskInfoSummary.isLauncherApp(packageName)) {
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root != null && root.getPackageName() != null) {
                    if (!Objects.equals(packageName, root.getPackageName().toString())) {
                        // 界面不匹配直接退出
                        return;
                    }
                }
            }
            taskInfoSummary.enterActivity(packageName, className);
        } else if (eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            // 部分桌面切回桌面不发窗口状态变化事件，按激活窗口兜底
            String windowPackage = null;
            for (AccessibilityWindowInfo window : getWindows()) {
                if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                if (!window.isActive()) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null || root.getPackageName() == null) continue;
                windowPackage = root.getPackageName().toString();
                break;
            }
            if (windowPackage != null && taskInfoSummary.isLauncherApp(windowPackage)) {
                taskInfoSummary.enterLauncher(windowPackage);
            }
        } else if (eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            if (packageName == null || className == null) return;
            Map<String, String> content = new HashMap<>();
            List<CharSequence> textList = event.getText();

            if (className.contains(Notification.class.getSimpleName())) {
                if (SettingSaver.PERMISSION_NOTIFICATION.get() != 0) return;

                Notification notification = (Notification) event.getParcelableData();
                if (notification != null && notification.extras != null) {
                    Bundle extras = notification.extras;
                    for (String key : extras.keySet()) {
                        String value = extras.getString(key);
                        content.put(key, value);
                    }
                } else if (!textList.isEmpty()) {
                    String s = textList.get(0).toString();
                    Pattern pattern = AppUtil.getPattern("^(.+?): (.+)$");
                    if (pattern != null) {
                        Matcher matcher = pattern.matcher(s);
                        if (matcher.find()) {
                            content.put(Notification.EXTRA_TITLE, matcher.group(1));
                            content.put(Notification.EXTRA_TEXT, matcher.group(2));
                        }
                    }
                }

                taskInfoSummary.setNotification(TaskInfoSummary.NotificationType.NOTIFICATION, packageName, content);
            } else if (className.contains(Toast.class.getSimpleName())) {
                if (textList.isEmpty()) return;
                String text = textList.get(0).toString();
                content.put(Notification.EXTRA_TEXT, text);
                taskInfoSummary.setNotification(TaskInfoSummary.NotificationType.TOAST, packageName, content);
            }
        }
    }

    // 事件的屏号：Android 13+ 事件自带 displayId；更早的版本按窗口 id 遍历各屏窗口反查
    private int displayIdOf(AccessibilityEvent event) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                return event.getDisplayId();
            } catch (Throwable ignored) {
            }
        }
        int windowId = event.getWindowId();
        if (windowId < 0) return Display.DEFAULT_DISPLAY;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            SparseArray<List<AccessibilityWindowInfo>> all = getWindowsOnAllDisplays();
            if (all != null) {
                for (int i = 0; i < all.size(); i++) {
                    List<AccessibilityWindowInfo> windows = all.valueAt(i);
                    if (windows == null) continue;
                    for (AccessibilityWindowInfo window : windows) {
                        if (window != null && window.getId() == windowId) return all.keyAt(i);
                    }
                }
            }
        }
        return Display.DEFAULT_DISPLAY;
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        try {
            SettingSaver.APP_SERVICE_LAST_CONNECTED.set(true);
            connectionGeneration++;
            connected.setValue(true);
            // 系统无障碍已连接：用户没主动关过总开关就视为首次授权、自动补开，
            // 授予无障碍权限后无需再进设置页点一次总开关
            if (!SettingSaver.APP_SERVICE.get() && !SettingSaver.APP_SERVICE_MANUAL_OFF.get()) {
                SettingSaver.APP_SERVICE.set(true);
            }
            A11yServiceController.syncBackgroundCheck(this);
            // 启用通知会同步创建保活窗口，先清旧令牌，避免刚建好的窗口又被拆掉重建。
            FloatWindow.resetAndRemove();
            setEnabled(SettingSaver.APP_SERVICE.get(), true);
            EventBus.emit(EventBus.EVENT_ACCESSIBILITY_CONNECTED);
        } catch (Throwable e) {
            AppLog.e("无障碍服务", "onServiceConnected 异常", e);
        }
        top.bogey.touch_tool.utils.app.SmallWindowWatch.onServiceConnected();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        // 系统设置中正常停用服务会收到解绑，强行停止进程则没有这个回调。
        SettingSaver.APP_SERVICE_LAST_CONNECTED.set(false);
        connected.setValue(false);
        A11yServiceController.syncBackgroundCheck(this);
        A11yServiceController.scheduleRestart(this);
        // 手势/手柄类挂起状态跟随服务生命周期清理，重连后不会残留按住态
        GamepadInputManager.getInstance().resetBackgroundState();
        top.bogey.touch_tool.utils.app.SmallWindowWatch.onServiceDisconnected();
        // 解绑不一定走 onDestroy，这里必须自己清，否则静态表与系统窗口状态不一致
        FloatWindow.resetAndRemove();
        EventBus.emit(EventBus.EVENT_ACCESSIBILITY_DISCONNECTED);
        return super.onUnbind(intent);
    }

    // 用自愈控制器重启无障碍绑定：按可用通道写启用列表并等重绑结果
    public static boolean reconnectSelf(Context context) {
        return A11yServiceController.restart(context);
    }

    // 服务已连接且应用内总开关没开时补同步：用户没主动关过（首次授权）就自动补开——
    // 只补开、绝不自动关，总开关已开或已主动关闭的状态一律不动
    public static void syncEnableState() {
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null || !service.isConnected()) return;
        if (SettingSaver.APP_SERVICE.get()) return;
        if (SettingSaver.APP_SERVICE_MANUAL_OFF.get()) return;
        SettingSaver.APP_SERVICE.set(true);
        A11yServiceController.syncBackgroundCheck(service);
        service.setEnabled(true);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            MainApplication.getInstance().setService(this);
            ensureRegistryObserver();
        } catch (Throwable e) {
            AppLog.e("无障碍服务", "onCreate 异常", e);
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        screenShot.clear();
        projectionFrame.clear();
        GamepadInputManager.getInstance().resetBackgroundState();
        top.bogey.touch_tool.utils.app.SmallWindowWatch.onServiceDisconnected();
        try {
            SettingSaver.APP_SERVICE_LAST_CONNECTED.set(false);
            connected.setValue(false);
            // 部分系统直接销毁服务，未经过 onUnbind 也能安排恢复。
            A11yServiceController.syncBackgroundCheck(this);
            A11yServiceController.scheduleRestart(this);
            setEnabled(false);
            MainApplication.getInstance().setService(null);
            FloatWindow.resetAndRemove();
            EventBus.emit(EventBus.EVENT_ACCESSIBILITY_DISCONNECTED);
        } catch (Throwable e) {
            AppLog.e("无障碍服务", "onDestroy 异常", e);
        }
    }

    public boolean isConnected() {
        return Boolean.TRUE.equals(connected.getValue());
    }

    public boolean isEnabled() {
        return Boolean.TRUE.equals(enabled.getValue()) && isConnected();
    }

    public void setEnabled(boolean bool) {
        setEnabled(bool, false);
    }

    private void setEnabled(boolean bool, boolean warmTriggers) {
        // 启停会注册广播、闹钟、TTS 等，任何一步异常都不该让服务崩掉
        try {
            doSetEnabled(bool, warmTriggers);
        } catch (Throwable e) {
            AppLog.e("无障碍服务", "setEnabled 异常", e);
        }
    }

    private long triggerSetupRevision;

    private void doSetEnabled(boolean bool, boolean warmTriggers) {
        long revision = ++triggerSetupRevision;
        enabled.setValue(bool);

        if (isEnabled()) {
            systemEventReceiver = new SystemEventReceiver(this);
            systemEventReceiver.register();

            if (warmTriggers) prepareTriggerSetup(revision);
            else finishEnabling();
        } else {
            if (systemEventReceiver != null) systemEventReceiver.unregister();
            systemEventReceiver = null;

            if (tts != null) tts.shutdown();
            tts = null;

            stopAllTask();
            stopCapture();
            stopSound(null);
            cancelAllAlarm();
            cancelAllBroadcast();
            cancelAllCountdown();
            cancelAllSunriseSunset();
            cancelAllCron();
            destroyTTS();
            SuperUser.getInstance().exit();
            FloatWindow.dismiss(KeepAliveFloatView.class.getName());
        }
    }

    // 系统重连时先在后台读取触发器所需存档，避免和首页卡片布局争用主线程。
    private void prepareTriggerSetup(long revision) {
        Handler handler = new Handler(Looper.getMainLooper());
        try {
            ThreadUtil.getExecutorService().execute(() -> {
                try {
                    TaskSaver saver = TaskSaver.getInstance();
                    for (var type : List.of(TimeStartAction.class, CountdownStartAction.class,
                            SunriseSunsetStartAction.class, CronTriggerAction.class)) {
                        saver.getTasks(type);
                    }
                    Set<Task> tasksWithOrigin = new LinkedHashSet<>();
                    for (var type : List.of(BroadcastStartAction.class, UdpReceiveStartAction.class,
                            HttpServerStartAction.class, LogcatStartAction.class)) {
                        tasksWithOrigin.addAll(saver.getTasks(type));
                    }
                    for (var type : MONITOR_START_CLASSES) tasksWithOrigin.addAll(saver.getTasks(type));
                    for (Task task : tasksWithOrigin) saver.getOriginTask(task.getId());
                } catch (RuntimeException e) {
                    AppLog.e("无障碍服务", "读取触发器存档失败", e);
                } finally {
                    handler.post(() -> {
                        if (revision != triggerSetupRevision || !isEnabled()) return;
                        try {
                            finishEnabling();
                        } catch (Throwable e) {
                            AppLog.e("无障碍服务", "注册触发器失败", e);
                        }
                    });
                }
            });
        } catch (RejectedExecutionException e) {
            finishEnabling();
        }
    }

    // 注册仍统一在主线程，使用当前存档，读取期间的保存和删除按原有规则生效。
    private void finishEnabling() {
        resetAllAlarm();
        resetAllBroadcast();
        resetAllUdp();
        resetAllHttp();
        resetAllCountdown();
        resetAllSunriseSunset();
        resetAllCron();
        resetAllMonitor();
        resetAllLogcat();
        initTTS();
        SuperUser.getInstance().init(result -> {
            if (result) ThreadUtil.execute(top.bogey.touch_tool.utils.audio.AppMuter::recover);
        });
        // 等 onServiceConnected 清理完旧窗口再创建新窗口。
        new Handler(Looper.getMainLooper()).post(this::prepareFloatWindow);
    }

    // 后台重连直接恢复悬浮窗所需的主题和应用信息，避免启动 Activity 抢走当前界面。
    public void prepareFloatWindow() {
        MainApplication app = MainApplication.getInstance();
        if (app.getService() != this || !isEnabled()) return;
        if (FloatWindow.getView(KeepAliveFloatView.class.getName()) != null) return;
        if (!BootCompletedReceiver.isBootCompleted()) {
            new Handler(Looper.getMainLooper()).postDelayed(this::prepareFloatWindow, 1000);
            return;
        }
        try {
            if (app.getActivity() == null) taskInfoSummary.resetApps();
            new KeepAliveFloatView(ThemeUtil.wrap(this)).show();
        } catch (RuntimeException e) {
            AppLog.e("无障碍服务", "恢复悬浮窗失败", e);
        }
    }

    // 任务 ----------------------------------------------------------------------------- start
    // 运行中任务登记在 TaskExecutionRegistry（C6）：停止/查询/快照统一走注册表
    private final Set<ITaskListener> listeners = Collections.newSetFromMap(new ConcurrentHashMap<>());
    // 注册表观察者只挂一次：任务停止/结束时刷新手动执行悬浮窗的运行状态
    private static volatile boolean registryObserverRegistered = false;

    private static void ensureRegistryObserver() {
        if (registryObserverRegistered) return;
        synchronized (MainAccessibilityService.class) {
            if (registryObserverRegistered) return;
            registryObserverRegistered = true;
            TaskExecutionRegistry.addObserver(new ITaskExeObserver() {
                @Override
                public void onStop(TaskExecutionRegistry.TaskExecution execution) {
                    PlayFloatView.refreshRunningState();
                }

                @Override
                public void onFinish(TaskExecutionRegistry.TaskExecution execution) {
                    PlayFloatView.refreshRunningState();
                }
            });
        }
    }

    public void addListener(ITaskListener listener) {
        listeners.add(listener);
    }

    public void removeListener(ITaskListener listener) {
        listeners.remove(listener);
    }

    public void runTask(Task task, StartAction startAction) {
        runTask(task, startAction, null, null);
    }

    public TaskRunnable runTask(Task task, StartAction startAction, ITaskListener listener) {
        return runTask(task, startAction, listener, null);
    }

    // 传感器类触发器带上事件快照：ready() 在主线程判定，execute() 在线程池，中间可能夹进别的传感器事件
    public TaskRunnable runTask(Task task, StartAction startAction, TaskInfoSummary.SensorInfo sensorInfo) {
        return runTask(task, startAction, null, null, sensorInfo);
    }

    // 手柄触发器带上事件快照：与传感器同理，execute() 必须读到触发瞬间的按键与设备
    public TaskRunnable runTask(Task task, StartAction startAction, GamepadEvent gamepadEvent) {
        return runTask(task, startAction, null, null, null, gamepadEvent);
    }

    // parent 不为空表示这是一条分支：父运行暂停/恢复时同步传给分支，各分支入口不用各写一遍
    public TaskRunnable runTask(Task task, StartAction startAction, ITaskListener listener, TaskRunnable parent) {
        return runTask(task, startAction, listener, parent, null, null);
    }

    public TaskRunnable runTask(Task task, StartAction startAction, ITaskListener listener, TaskRunnable parent, TaskInfoSummary.SensorInfo sensorInfo) {
        return runTask(task, startAction, listener, parent, sensorInfo, null);
    }

    public TaskRunnable runTask(Task task, StartAction startAction, ITaskListener listener, TaskRunnable parent, TaskInfoSummary.SensorInfo sensorInfo, GamepadEvent gamepadEvent) {
        cleanInterruptTask();

        if (task == null || startAction == null) return null;
        if (!isEnabled()) return null;

        if (startAction.getRestartType() == StartAction.RestartType.CANCEL) {
            if (isTaskRunning(task, startAction)) return null;
        }

        TaskRunnable runnable = new TaskRunnable(task, startAction, sensorInfo, gamepadEvent);
        if (listener != null) runnable.addListener(listener);

        if (parent != null) {
            TaskRunnable root = parent.getRoot();
            runnable.setRoot(root);
            // 每任务运行的分支上限：拿不到名额就按「未启动」返回，由调用方计数并写日志
            if (!BranchLimiter.tryAcquire(root)) {
                AppLog.e("线程", "runTask: 本任务运行的分支数已达上限，分支未启动");
                return null;
            }
            runnable.addListener(new ITaskListener() {
                @Override
                public void onFinish(TaskRunnable run) {
                    BranchLimiter.release(root);
                }
            });
        }

        runnable.addListener(new ITaskListener() {

            @Override
            public void onStart(TaskRunnable runnable) {
                try {
                    StartAction action = runnable.getStartAction();
                    if (!action.isShow()) return;

                    ActionType actionType = action.getType();
                    if (actionType == ActionType.MANUAL_START) return;
                    if (actionType == ActionType.INNER_START) return;
                    PlayFloatView.addRunningAction(runnable);
                } catch (Throwable e) {
                    AppLog.e("任务", "onStart 回调异常", e);
                }
            }

            @Override
            public void onFinish(TaskRunnable runnable) {
                try {
                    TaskExecutionRegistry.unregister(runnable.getRunId());
                } catch (Throwable e) {
                    AppLog.e("任务", "onFinish 回调异常", e);
                }
            }
        });

        // 直接加入到任务列表。如果在开始里加入，需要等待线程启动，当同时有多条开始进来时，重入策略会失效
        if (startAction.getRestartType() == StartAction.RestartType.RESTART) {
            TaskRunnable taskRunnable = getTaskRunnable(task.getId(), startAction.getId());
            if (taskRunnable != null) {
                stopRunnable(taskRunnable);
            }
        }
        TaskExecutionRegistry.register(runnable, parent == null
                ? startAction.getType().name() : startAction.getType().name() + "（分支）");

        listeners.stream().filter(Objects::nonNull).forEach(runnable::addListener);
        Future<?> future;
        if (parent != null) runnable.prepareBranchLog(parent);
        try {
            future = ThreadUtil.submitTask(runnable);
        } catch (RejectedExecutionException e) {
            // 线程池容量已满，任务没有真正提交，也就永远不会触发 onFinish，
            // 必须立刻从运行列表里移除，否则会被当成运行中的任务
            TaskExecutionRegistry.unregister(runnable.getRunId());
            // 已经占用的分支名额也要还回去，否则这个任务运行会一直少一个名额
            if (parent != null) {
                runnable.finishBranchLog();
                BranchLimiter.release(runnable.getRoot());
            }
            AppLog.e("线程", "runTask: 线程池已满，任务未能提交", e);
            return null;
        }
        runnable.setFuture(future);

        // 分支真正提交成功后再挂暂停桥接：提交失败时不用再回滚父运行上的监听
        if (parent != null) {
            ITaskListener pauseBridge = new ITaskListener() {
                @Override
                public void onPauseChanged(TaskRunnable run, boolean paused) {
                    if (paused) runnable.forcePause();
                    else runnable.forceResume();
                }
            };
            parent.addListener(pauseBridge);
            // 分支结束后把桥接监听摘掉，否则父运行会一直攒着监听
            runnable.addListener(new ITaskListener() {
                @Override
                public void onFinish(TaskRunnable run) {
                    parent.removeListener(pauseBridge);
                }
            });
            // 分支建立前父运行可能已经处于暂停状态，这段窗口里要让分支也停住
            if (parent.isForcePaused()) runnable.forcePause();
        }
        // 任务生命周期事件（G4）：提交成功后才发「开始」，被拒绝的运行不会误报
        EventBus.emit(EventBus.EVENT_TASK_STARTED, task.getId(), runnable.getRunId());
        return runnable;
    }

    public boolean isTaskRunning(Task task) {
        if (task == null) return false;
        TaskRunnable runnable = getTaskRunnable(task.getId(), null);
        return runnable != null && !runnable.isInterrupt();
    }

    public boolean isTaskRunning(Task task, Action action) {
        if (task == null || action == null) return false;
        TaskRunnable runnable = getTaskRunnable(task.getId(), action.getId());
        return runnable != null && !runnable.isInterrupt();
    }

    public TaskRunnable getTaskRunnable(String taskId, String actionId) {
        for (TaskExecutionRegistry.TaskExecution execution : TaskExecutionRegistry.snapshot()) {
            TaskRunnable runnable = execution.getRunnable();
            if (runnable == null || runnable.isInterrupt()) continue;

            Task startTask = runnable.getStartTask();
            if (taskId.equals(startTask.getId())) {
                if (actionId != null) {
                    Action action = runnable.getStartAction();
                    if (actionId.equals(action.getId())) {
                        return runnable;
                    }
                } else {
                    return runnable;
                }
            }
        }
        return null;
    }

    public List<TaskRunnable> getRunningTask() {
        // 任务中断后要等线程跑完 onFinish 才会从列表移除，
        // 这段窗口里已停止的任务不能算运行中，过滤掉才与 isTaskRunning 的判断一致
        List<TaskRunnable> runningTasks = new ArrayList<>();
        for (TaskExecutionRegistry.TaskExecution execution : TaskExecutionRegistry.snapshot()) {
            TaskRunnable runnable = execution.getRunnable();
            if (runnable == null || runnable.isInterrupt()) continue;
            runningTasks.add(runnable);
        }
        return runningTasks;
    }

    private void cleanInterruptTask() {
        for (TaskExecutionRegistry.TaskExecution execution : TaskExecutionRegistry.snapshot()) {
            TaskRunnable runnable = execution.getRunnable();
            if (runnable != null && runnable.isInterrupt()) {
                TaskExecutionRegistry.unregister(execution.getRunId());
            }
        }
    }

    // 统一停止入口（C6）：先标记 STOPPING 通知观察者，再真正停运行
    private void stopRunnable(TaskRunnable runnable) {
        if (runnable == null || runnable.isInterrupt()) return;
        TaskExecutionRegistry.markStopping(runnable.getRunId());
        runnable.stop();
    }

    public void stopTask(Task task) {
        if (task == null) return;
        for (TaskExecutionRegistry.TaskExecution execution : TaskExecutionRegistry.snapshot()) {
            TaskRunnable runnable = execution.getRunnable();
            if (runnable == null || runnable.isInterrupt()) continue;

            Task startTask = runnable.getStartTask();
            if (task.equals(startTask)) {
                stopRunnable(runnable);
            }
        }
    }

    public void stopAllTask() {
        for (TaskExecutionRegistry.TaskExecution execution : TaskExecutionRegistry.snapshot()) {
            stopRunnable(execution.getRunnable());
        }
    }

    public void stopAllTask(Task excludeTask, StartAction excludeAction) {
        for (TaskExecutionRegistry.TaskExecution execution : TaskExecutionRegistry.snapshot()) {
            TaskRunnable runnable = execution.getRunnable();
            if (runnable == null || runnable.isInterrupt()) continue;
            if (runnable.getStartTask().equals(excludeTask) && runnable.getStartAction().equals(excludeAction)) continue;
            stopRunnable(runnable);
        }
    }
    // 任务 ----------------------------------------------------------------------------- end

    // 定时 ----------------------------------------------------------------------------- start
    private PendingIntent getAlarmPendingIntent(String taskId, String actionId) {
        Intent intent = new Intent(InstantActivity.INTENT_KEY_DO_ACTION);
        intent.putExtra(InstantActivity.TASK_ID, taskId);
        intent.putExtra(InstantActivity.ACTION_ID, actionId);

        return PendingIntent.getBroadcast(this, Objects.hashCode(taskId + actionId), intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private PendingIntent getAlarmPendingIntent(Uri uri) {
        Intent intent = new Intent(INTENT_KEY_DELETE_URI);
        intent.putExtra(URI, uri);
        return PendingIntent.getBroadcast(this, Objects.hashCode(uri.toString()), intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private PendingIntent getAlarmPendingIntent() {
        Intent intent = new Intent(INTENT_KEY_AUTO_BACKUP);
        return PendingIntent.getBroadcast(this, Objects.hashCode(INTENT_KEY_AUTO_BACKUP), intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    public void resetAllAlarm() {
        List<Task> tasks = TaskSaver.getInstance().getTasks(TimeStartAction.class);
        for (Task task : tasks) {
            for (Action action : task.getActions(TimeStartAction.class)) {
                TimeStartAction timeStartAction = (TimeStartAction) action;
                cancelAlarm(task, timeStartAction);
                if (timeStartAction.isEnable()) {
                    addAlarm(task, timeStartAction);
                }
            }
        }
        addAlarm();
    }

    public void cancelAllAlarm() {
        List<Task> tasks = TaskSaver.getInstance().getTasks(TimeStartAction.class);
        for (Task task : tasks) {
            for (Action action : task.getActions(TimeStartAction.class)) {
                TimeStartAction timeStartAction = (TimeStartAction) action;
                cancelAlarm(task, timeStartAction);
            }
        }
        cancelAlarm();
    }

    public void cancelAlarm(Task task, TimeStartAction timeStartAction) {
        if (task == null || timeStartAction == null) return;
        ScheduleManager.cancel(this, task.getId() + timeStartAction.getId());
    }

    public void cancelAlarm() {
        ScheduleManager.cancel(this, INTENT_KEY_AUTO_BACKUP);
    }

    public void addAlarm(Uri uri, long periodic) {
        if (uri == null) return;
        if (periodic <= 0) return;

        ScheduleManager.schedule(this, INTENT_KEY_DELETE_URI + ":" + uri, getAlarmPendingIntent(uri), System.currentTimeMillis() + periodic);
    }

    public void addAlarm() {
        if (SettingSaver.TASK_AUTO_BACKUP.get() == 0) {
            cancelAlarm();
            return;
        }

        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(System.currentTimeMillis());
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        calendar.add(Calendar.DAY_OF_MONTH, 1);

        ScheduleManager.schedule(this, INTENT_KEY_AUTO_BACKUP, getAlarmPendingIntent(), calendar.getTimeInMillis());
    }

    public void addAlarm(Task task, TimeStartAction timeStartAction) {
        if (task == null || timeStartAction == null) return;
        if (!timeStartAction.isEnable()) return;
        if (!isEnabled()) return;
        if (!SettingSaver.PERMISSION_EXACT_ALARM.get()) return;

        long timeMillis = System.currentTimeMillis();
        long startTime = timeStartAction.getStartTime();
        long periodic = timeStartAction.getPeriodic();

        long nextStartTime = startTime;
        if (periodic > 0) {
            long l = timeMillis - startTime;
            // 当前时间没达到定时时间，下次执行时间就是开始时间
            if (l > 0) {
                // 当前时间大于开始时间，需要计算下次开始的时间，防止定时任务刚设定就执行了
                int loop = (int) Math.ceil(l * 1f / periodic);
                nextStartTime = startTime + loop * periodic;
                // 如果算出的下个开始时间没有大于现在时间30s，应该是算错了，下个开始时间再加个间隔
                if (nextStartTime - timeMillis < 30 * 1000) {
                    nextStartTime += periodic;
                }
            }
        }
        if (nextStartTime < timeMillis) return;

        ScheduleManager.schedule(this, task.getId() + timeStartAction.getId(), getAlarmPendingIntent(task.getId(), timeStartAction.getId()), nextStartTime);
        if (timeStartAction.isShowTimeLog()) {
            String timeTips = getString(R.string.time_start_action_set_tips, AppUtil.formatDateTime(this, nextStartTime, false, true));
            LogSaver.getInstance().addMessage(task.getId(), timeTips);
            AppLog.add(AppLog.CATEGORY_ALARM, task.getTitle(), timeTips);
        }
    }

    public void replaceAlarm(Task task) {
        if (task == null) return;
        Task originTask = TaskSaver.getInstance().getOriginTask(task.getId());
        List<Action> actions = task.getActions(TimeStartAction.class);

        if (originTask != null) {
            originTask.getActions(TimeStartAction.class).forEach(startAction -> {
                TimeStartAction timeStartAction = (TimeStartAction) startAction;
                if (!timeStartAction.isEnable()) return;

                boolean isExist = false;
                for (Action action : actions) {
                    if (action.getId().equals(timeStartAction.getId())) {
                        isExist = true;
                        break;
                    }
                }
                if (!isExist) {
                    cancelAlarm(task, timeStartAction);
                }
            });
        }

        actions.forEach(startAction -> {
            TimeStartAction timeStartAction = (TimeStartAction) startAction;
            if (timeStartAction.isEnable()) {
                addAlarm(task, timeStartAction);
            } else {
                cancelAlarm(task, timeStartAction);
            }
        });
    }

    // 定时 ----------------------------------------------------------------------------- end

    // 倒计时与日出日落 ----------------------------------------------------------------------------- start

    // 通用排程：与定时动作共用 doAction 广播路由（taskId+actionId 定位任务与动作）
    private void scheduleAlarm(String taskId, String actionId, long nextStartTime) {
        ScheduleManager.schedule(this, taskId + actionId, getAlarmPendingIntent(taskId, actionId), nextStartTime);
    }

    private void cancelScheduleAlarm(String taskId, String actionId) {
        ScheduleManager.cancel(this, taskId + actionId);
    }

    // 倒计时：一次性，到点执行后不自动循环
    public void resetAllCountdown() {
        for (Task task : TaskSaver.getInstance().getTasks(CountdownStartAction.class)) {
            for (Action action : task.getActions(CountdownStartAction.class)) {
                CountdownStartAction countdownStartAction = (CountdownStartAction) action;
                cancelAlarm(task, countdownStartAction);
                if (countdownStartAction.isEnable()) {
                    addAlarm(task, countdownStartAction);
                }
            }
        }
    }

    public void cancelAllCountdown() {
        for (Task task : TaskSaver.getInstance().getTasks(CountdownStartAction.class)) {
            for (Action action : task.getActions(CountdownStartAction.class)) {
                cancelAlarm(task, (CountdownStartAction) action);
            }
        }
    }

    public void cancelAlarm(Task task, CountdownStartAction countdownStartAction) {
        if (task == null || countdownStartAction == null) return;
        cancelScheduleAlarm(task.getId(), countdownStartAction.getId());
    }

    public void addAlarm(Task task, CountdownStartAction countdownStartAction) {
        if (task == null || countdownStartAction == null) return;
        if (!countdownStartAction.isEnable()) return;
        if (!isEnabled()) return;
        if (!SettingSaver.PERMISSION_EXACT_ALARM.get()) return;

        long duration = countdownStartAction.getCountdownTime();
        if (duration <= 0) return;
        long nextStartTime = System.currentTimeMillis() + duration;
        scheduleAlarm(task.getId(), countdownStartAction.getId(), nextStartTime);

        String timeTips = getString(R.string.countdown_start_action_set_tips, AppUtil.formatDateTime(this, nextStartTime, false, true));
        LogSaver.getInstance().addMessage(task.getId(), timeTips);
        AppLog.add(AppLog.CATEGORY_ALARM, task.getTitle(), timeTips);
    }

    public void replaceCountdown(Task task) {
        if (task == null) return;
        Task originTask = TaskSaver.getInstance().getOriginTask(task.getId());
        List<Action> actions = task.getActions(CountdownStartAction.class);

        if (originTask != null) {
            originTask.getActions(CountdownStartAction.class).forEach(startAction -> {
                CountdownStartAction countdownStartAction = (CountdownStartAction) startAction;
                if (!countdownStartAction.isEnable()) return;
                boolean isExist = false;
                for (Action action : actions) {
                    if (action.getId().equals(countdownStartAction.getId())) {
                        isExist = true;
                        break;
                    }
                }
                if (!isExist) cancelAlarm(task, countdownStartAction);
            });
        }

        actions.forEach(startAction -> {
            CountdownStartAction countdownStartAction = (CountdownStartAction) startAction;
            if (countdownStartAction.isEnable()) {
                addAlarm(task, countdownStartAction);
            } else {
                cancelAlarm(task, countdownStartAction);
            }
        });
    }

    // 日出日落：到点执行后在 doAction 里自动排下一轮（alarm 链）
    public void resetAllSunriseSunset() {
        for (Task task : TaskSaver.getInstance().getTasks(SunriseSunsetStartAction.class)) {
            for (Action action : task.getActions(SunriseSunsetStartAction.class)) {
                SunriseSunsetStartAction sunriseSunsetStartAction = (SunriseSunsetStartAction) action;
                cancelAlarm(task, sunriseSunsetStartAction);
                if (sunriseSunsetStartAction.isEnable()) {
                    addAlarm(task, sunriseSunsetStartAction);
                }
            }
        }
    }

    public void cancelAllSunriseSunset() {
        for (Task task : TaskSaver.getInstance().getTasks(SunriseSunsetStartAction.class)) {
            for (Action action : task.getActions(SunriseSunsetStartAction.class)) {
                cancelAlarm(task, (SunriseSunsetStartAction) action);
            }
        }
    }

    public void cancelAlarm(Task task, SunriseSunsetStartAction sunriseSunsetStartAction) {
        if (task == null || sunriseSunsetStartAction == null) return;
        cancelScheduleAlarm(task.getId(), sunriseSunsetStartAction.getId());
    }

    public void addAlarm(Task task, SunriseSunsetStartAction sunriseSunsetStartAction) {
        if (task == null || sunriseSunsetStartAction == null) return;
        if (!sunriseSunsetStartAction.isEnable()) return;
        if (!isEnabled()) return;
        if (!SettingSaver.PERMISSION_EXACT_ALARM.get()) return;

        // 粗略位置：网络定位优先，回退 GPS 最近位置；拿不到就跳过并记日志
        LocationManager locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        Location location = null;
        if (locationManager != null) {
            try {
                location = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            } catch (SecurityException ignored) {
            }
            if (location == null) {
                try {
                    location = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                } catch (SecurityException ignored) {
                }
            }
        }
        if (location == null) {
            LogSaver.getInstance().addMessage(task.getId(), getString(R.string.sunrise_sunset_start_action_no_location));
            return;
        }

        long nextStartTime = SunriseSunsetUtil.nextOccurrence(System.currentTimeMillis(), location.getLatitude(), location.getLongitude(),
                sunriseSunsetStartAction.isSunrise(), sunriseSunsetStartAction.getOffsetMinute());
        scheduleAlarm(task.getId(), sunriseSunsetStartAction.getId(), nextStartTime);

        String timeTips = getString(R.string.sunrise_sunset_start_action_set_tips, AppUtil.formatDateTime(this, nextStartTime, false, true));
        LogSaver.getInstance().addMessage(task.getId(), timeTips);
        AppLog.add(AppLog.CATEGORY_ALARM, task.getTitle(), timeTips);
    }

    public void replaceSunriseSunset(Task task) {
        if (task == null) return;
        Task originTask = TaskSaver.getInstance().getOriginTask(task.getId());
        List<Action> actions = task.getActions(SunriseSunsetStartAction.class);

        if (originTask != null) {
            originTask.getActions(SunriseSunsetStartAction.class).forEach(startAction -> {
                SunriseSunsetStartAction sunriseSunsetStartAction = (SunriseSunsetStartAction) startAction;
                if (!sunriseSunsetStartAction.isEnable()) return;
                boolean isExist = false;
                for (Action action : actions) {
                    if (action.getId().equals(sunriseSunsetStartAction.getId())) {
                        isExist = true;
                        break;
                    }
                }
                if (!isExist) cancelAlarm(task, sunriseSunsetStartAction);
            });
        }

        actions.forEach(startAction -> {
            SunriseSunsetStartAction sunriseSunsetStartAction = (SunriseSunsetStartAction) startAction;
            if (sunriseSunsetStartAction.isEnable()) {
                addAlarm(task, sunriseSunsetStartAction);
            } else {
                cancelAlarm(task, sunriseSunsetStartAction);
            }
        });
    }

    // 倒计时与日出日落 ----------------------------------------------------------------------------- end

    // cron 触发（C7） ----------------------------------------------------------------------------- start

    // 错过补一次的判定窗口：上次触发时间早于「现在 - 1 分钟」才补，避免补执行后的重排连续补
    private final static long MISS_CATCH_UP_THRESHOLD_MS = 60_000;

    // 与倒计时/日出日落共用 alarm 链：到点执行后在 doAction 里自动重排下一次
    public void resetAllCron() {
        for (Task task : TaskSaver.getInstance().getTasks(CronTriggerAction.class)) {
            for (Action action : task.getActions(CronTriggerAction.class)) {
                CronTriggerAction cronTriggerAction = (CronTriggerAction) action;
                cancelAlarm(task, cronTriggerAction);
                if (cronTriggerAction.isEnable()) {
                    addAlarm(task, cronTriggerAction);
                }
            }
        }
    }

    public void cancelAllCron() {
        for (Task task : TaskSaver.getInstance().getTasks(CronTriggerAction.class)) {
            for (Action action : task.getActions(CronTriggerAction.class)) {
                cancelAlarm(task, (CronTriggerAction) action);
            }
        }
    }

    public void cancelAlarm(Task task, CronTriggerAction cronTriggerAction) {
        if (task == null || cronTriggerAction == null) return;
        cancelScheduleAlarm(task.getId(), cronTriggerAction.getId());
    }

    public void addAlarm(Task task, CronTriggerAction cronTriggerAction) {
        if (task == null || cronTriggerAction == null) return;
        if (!cronTriggerAction.isEnable()) return;
        if (!isEnabled()) return;
        if (!SettingSaver.PERMISSION_EXACT_ALARM.get()) return;

        TimedTask timedTask = cronTriggerAction.buildTimedTask();
        if (!timedTask.isValid()) {
            LogSaver.getInstance().addMessage(task.getId(), getString(R.string.cron_trigger_action_invalid));
            return;
        }

        long now = System.currentTimeMillis();
        long next = timedTask.nextFireAt(now);
        // 错过只补一次：用「上次真实触发后的第一次期望时间」判定，重启后未到下一次触发点不误补
        String key = task.getId() + cronTriggerAction.getId();
        long lastFire = ScheduleManager.getLastFire(key);
        if (cronTriggerAction.getMissPolicy() == TimedTask.MissPolicy.CATCH_UP
                && timedTask.missedSince(lastFire, now, MISS_CATCH_UP_THRESHOLD_MS)) {
            next = now + 1000;
        }
        if (next <= now) return;

        cronTriggerAction.setNextFireAt(next);
        scheduleAlarm(task.getId(), cronTriggerAction.getId(), next);

        String timeTips = getString(R.string.cron_trigger_action_set_tips, AppUtil.formatDateTime(this, next, false, true));
        LogSaver.getInstance().addMessage(task.getId(), timeTips);
        AppLog.add(AppLog.CATEGORY_ALARM, task.getTitle(), timeTips);
    }

    public void replaceCron(Task task) {
        if (task == null) return;
        Task originTask = TaskSaver.getInstance().getOriginTask(task.getId());
        List<Action> actions = task.getActions(CronTriggerAction.class);

        if (originTask != null) {
            originTask.getActions(CronTriggerAction.class).forEach(startAction -> {
                CronTriggerAction cronTriggerAction = (CronTriggerAction) startAction;
                if (!cronTriggerAction.isEnable()) return;
                boolean isExist = false;
                for (Action action : actions) {
                    if (action.getId().equals(cronTriggerAction.getId())) {
                        isExist = true;
                        break;
                    }
                }
                if (!isExist) cancelAlarm(task, cronTriggerAction);
            });
        }

        actions.forEach(startAction -> {
            CronTriggerAction cronTriggerAction = (CronTriggerAction) startAction;
            if (cronTriggerAction.isEnable()) {
                addAlarm(task, cronTriggerAction);
            } else {
                cancelAlarm(task, cronTriggerAction);
            }
        });
    }

    // cron 触发 ----------------------------------------------------------------------------- end

    // 传感器/媒体/电源监控 ----------------------------------------------------------------------------- start

    // 由 MonitorService 托管的开始动作：触发器重排与全量重扫都按这份清单过滤任务
    private static final List<Class<? extends StartAction>> MONITOR_START_CLASSES = List.of(
            SensorStartAction.class, InvertStartAction.class, VolumeKeyStartAction.class, MediaButtonStartAction.class, ApplicationInstalledStartAction.class);

    // 四类监控开始动作统一走 MonitorService 键控注册：启用的保活、停用的释放
    public void replaceMonitor(Task task) {
        if (task == null) return;
        Task originTask = TaskSaver.getInstance().getOriginTask(task.getId());

        for (Class<? extends StartAction> clazz : MONITOR_START_CLASSES) {
            List<Action> actions = task.getActions(clazz);

            if (originTask != null) {
                originTask.getActions(clazz).forEach(startAction -> {
                    StartAction originStartAction = (StartAction) startAction;
                    if (!originStartAction.isEnable()) return;
                    boolean isExist = false;
                    for (Action action : actions) {
                        if (action.getId().equals(originStartAction.getId())) {
                            isExist = true;
                            break;
                        }
                    }
                    if (!isExist) MonitorService.releaseKey(task.getId() + originStartAction.getId());
                });
            }

            actions.forEach(startAction -> {
                StartAction start = (StartAction) startAction;
                String key = task.getId() + start.getId();
                if (start.isEnable()) {
                    MonitorService.ensureKey(key);
                } else {
                    MonitorService.releaseKey(key);
                }
            });
        }
        MonitorService.refresh(this);
        replaceInvertConfigs(task);
    }

    // 倒立卡片的判定参数：启用中的卡片把参数推给监控服务，停用/删除的任务移除自己的参数
    private void replaceInvertConfigs(Task task) {
        Map<String, InvertConfig> configs = new LinkedHashMap<>();
        // 删除流程里任务已经不在存档中，这里只做清理
        if (TaskSaver.getInstance().getTask(task.getId()) != null) {
            for (Action action : task.getActions(InvertStartAction.class)) {
                InvertStartAction startAction = (InvertStartAction) action;
                if (startAction.isEnable()) configs.put(startAction.getId(), startAction.getInvertConfig());
            }
        }
        MonitorService.updateInvertConfigs(task.getId(), configs);
    }

    private void resetAllMonitor() {
        MonitorService.clearAllKeys();
        MonitorService.clearInvertConfigs();
        // 只解析「摘要里含监控类触发器」的任务：没有这类触发器的任务（比如上千张卡的业务任务）
        // 在服务连接时完全不反序列化，避免冷启动被整任务解析拖住
        java.util.Set<Task> tasks = new java.util.LinkedHashSet<>();
        for (Class<? extends StartAction> clazz : MONITOR_START_CLASSES) {
            tasks.addAll(TaskSaver.getInstance().getTasks(clazz));
        }
        for (Task task : tasks) {
            replaceMonitor(task);
        }
    }

    // 传感器/媒体/电源监控 ----------------------------------------------------------------------------- end

    // Logcat ----------------------------------------------------------------------------- start

    public void replaceLogcat(Task task) {
        if (task == null) return;
        Task originTask = TaskSaver.getInstance().getOriginTask(task.getId());
        List<Action> actions = task.getActions(LogcatStartAction.class);

        if (originTask != null) {
            originTask.getActions(LogcatStartAction.class).forEach(startAction -> {
                StartAction originStartAction = (StartAction) startAction;
                if (!originStartAction.isEnable()) return;
                boolean isExist = false;
                for (Action action : actions) {
                    if (action.getId().equals(originStartAction.getId())) {
                        isExist = true;
                        break;
                    }
                }
                if (!isExist) LogcatService.releaseKey(task.getId() + originStartAction.getId());
            });
        }

        actions.forEach(startAction -> {
            StartAction start = (StartAction) startAction;
            String key = task.getId() + start.getId();
            if (start.isEnable()) {
                LogcatService.ensureKey(key);
            } else {
                LogcatService.releaseKey(key);
            }
        });
        LogcatService.refresh(this);
    }

    private void resetAllLogcat() {
        LogcatService.clearAllKeys();
        for (Task task : TaskSaver.getInstance().getTasks(LogcatStartAction.class)) {
            replaceLogcat(task);
        }
    }

    // Logcat ----------------------------------------------------------------------------- end

    // 广播 ----------------------------------------------------------------------------- start

    private final Map<String, BroadcastReceiver> broadcastReceivers = new HashMap<>();

    private void resetAllBroadcast() {
        cancelAllBroadcast();
        for (Task task : TaskSaver.getInstance().getTasks(BroadcastStartAction.class)) {
            replaceBroadcast(task);
        }
    }

    private void cancelAllBroadcast() {
        for (BroadcastReceiver receiver : broadcastReceivers.values()) {
            unregisterReceiver(receiver);
        }
        broadcastReceivers.clear();
    }

    public void cancelBroadcast(Task task, BroadcastStartAction broadcastStartAction) {
        if (task == null || broadcastStartAction == null) return;
        String key = task.getId() + broadcastStartAction.getId();
        BroadcastReceiver receiver = broadcastReceivers.get(key);
        if (receiver == null) return;
        unregisterReceiver(receiver);
        broadcastReceivers.remove(key);
    }

    @SuppressWarnings("deprecation")
    public void addBroadcast(Task task, BroadcastStartAction broadcastStartAction) {
        if (task == null || broadcastStartAction == null) return;
        if (!broadcastStartAction.isEnable()) return;
        if (broadcastStartAction.getAction() == null || broadcastStartAction.getAction().isEmpty()) return;
        if (!isEnabled()) return;

        String key = task.getId() + broadcastStartAction.getId();
        // 同一个触发器多次注册时先摘掉旧的，否则改了监听广播名后旧过滤器残留、新名字收不到
        BroadcastReceiver oldReceiver = broadcastReceivers.remove(key);
        if (oldReceiver != null) unregisterReceiver(oldReceiver);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                if (action == null) return;
                Uri uri = intent.getData();
                String data = "";
                if (uri != null) data = uri.toString();
                Map<String, String> extras = new HashMap<>();
                Bundle bundle = intent.getExtras();
                if (bundle != null) {
                    for (String name : bundle.keySet()) {
                        // extra 可能是 int/bool 等非字符串类型，getString 会静默取到 null
                        Object value = bundle.get(name);
                        if (value != null) extras.put(name, String.valueOf(value));
                    }
                }
                TaskInfoSummary.getInstance().setBroadcastInfo(action, data, extras);
            }
        };
        broadcastReceivers.put(key, receiver);
        IntentFilter filter = new IntentFilter(broadcastStartAction.getAction());
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_EXPORTED);
    }

    public void replaceBroadcast(Task task) {
        if (task == null) return;
        Task originTask = TaskSaver.getInstance().getOriginTask(task.getId());
        List<Action> actions = task.getActions(BroadcastStartAction.class);

        if (originTask != null) {
            originTask.getActions(BroadcastStartAction.class).forEach(startAction -> {
                BroadcastStartAction broadcastStartAction = (BroadcastStartAction) startAction;
                if (!broadcastStartAction.isEnable()) return;

                boolean isExist = false;
                for (Action action : actions) {
                    if (action.getId().equals(broadcastStartAction.getId())) {
                        isExist = true;
                        break;
                    }
                }
                if (!isExist) {
                    cancelBroadcast(task, broadcastStartAction);
                }
            });
        }

        actions.forEach(startAction -> {
            BroadcastStartAction broadcastStartAction = (BroadcastStartAction) startAction;
            if (broadcastStartAction.isEnable()) {
                addBroadcast(task, broadcastStartAction);
            } else {
                cancelBroadcast(task, broadcastStartAction);
            }
        });
    }

    // 广播 ----------------------------------------------------------------------------- end

    // UDP ----------------------------------------------------------------------------- start

    public void replaceUdp(Task task) {
        if (task == null) return;
        Task originTask = TaskSaver.getInstance().getOriginTask(task.getId());
        List<Action> actions = task.getActions(UdpReceiveStartAction.class);

        if (originTask != null) {
            originTask.getActions(UdpReceiveStartAction.class).forEach(startAction -> {
                UdpReceiveStartAction udpReceiveStartAction = (UdpReceiveStartAction) startAction;
                if (!udpReceiveStartAction.isEnable()) return;

                boolean isExist = false;
                for (Action action : actions) {
                    if (action.getId().equals(udpReceiveStartAction.getId())) {
                        isExist = true;
                        break;
                    }
                }
                if (!isExist) {
                    UdpReceiverService.releasePort(task.getId() + udpReceiveStartAction.getId());
                }
            });
        }

        actions.forEach(startAction -> {
            UdpReceiveStartAction udpReceiveStartAction = (UdpReceiveStartAction) startAction;
            String key = task.getId() + udpReceiveStartAction.getId();
            int port = udpReceiveStartAction.getPort();
            if (udpReceiveStartAction.isEnable() && port > 0) {
                UdpReceiverService.ensurePort(key, port);
            } else {
                UdpReceiverService.releasePort(key);
            }
        });
        UdpReceiverService.refresh(this);
    }

    private void resetAllUdp() {
        UdpReceiverService.clearAllPorts();
        for (Task task : TaskSaver.getInstance().getTasks(UdpReceiveStartAction.class)) {
            replaceUdp(task);
        }
    }

    // UDP ----------------------------------------------------------------------------- end

    // HTTP 服务器 ----------------------------------------------------------------------------- start

    public void replaceHttp(Task task) {
        if (task == null) return;
        Task originTask = TaskSaver.getInstance().getOriginTask(task.getId());
        List<Action> actions = task.getActions(HttpServerStartAction.class);

        if (originTask != null) {
            originTask.getActions(HttpServerStartAction.class).forEach(startAction -> {
                HttpServerStartAction httpServerStartAction = (HttpServerStartAction) startAction;
                if (!httpServerStartAction.isEnable()) return;

                boolean isExist = false;
                for (Action action : actions) {
                    if (action.getId().equals(httpServerStartAction.getId())) {
                        isExist = true;
                        break;
                    }
                }
                if (!isExist) {
                    HttpServerService.releasePort(task.getId() + httpServerStartAction.getId());
                }
            });
        }

        actions.forEach(startAction -> {
            HttpServerStartAction httpServerStartAction = (HttpServerStartAction) startAction;
            String key = task.getId() + httpServerStartAction.getId();
            int port = httpServerStartAction.getPort();
            if (httpServerStartAction.isEnable() && port > 0) {
                HttpServerService.ensurePort(key, port);
            } else {
                HttpServerService.releasePort(key);
            }
        });
        HttpServerService.refresh(this);
    }

    private void resetAllHttp() {
        HttpServerService.clearAllPorts();
        for (Task task : TaskSaver.getInstance().getTasks(HttpServerStartAction.class)) {
            replaceHttp(task);
        }
    }

    // HTTP 服务器 ----------------------------------------------------------------------------- end

    // 录屏 ----------------------------------------------------------------------------- start
    private BooleanResultCallback captureCallback;
    private ServiceConnection captureConnection = null;
    private volatile CaptureService.CaptureBinder captureBinder = null;

    public boolean isCaptureEnabled() {
        if (isEnabled()) {
            return captureBinder != null;
        }
        return false;
    }

    public boolean startCapture(BooleanResultCallback callback) {
        if (captureBinder == null) {
            captureCallback = callback;
            Intent intent = new Intent(this, PermissionActivity.class);
            intent.putExtra(PermissionActivity.CAPTURE_PERMISSION, true);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return true;
        } else {
            if (callback != null) callback.onResult(true);
            return false;
        }
    }

    public synchronized void stopCapture() {
        if (captureConnection != null) {
            try {
                unbindService(captureConnection);
                captureConnection = null;
                stopService(new Intent(this, CaptureService.class));
            } catch (Exception ignored) {
            }
        }
        captureBinder = null;
        projectionFrame.clear();
    }

    public void bindCapture(boolean result, Intent data) {
        if (result) {
            captureConnection = new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName name, IBinder service) {
                    captureBinder = (CaptureService.CaptureBinder) service;
                    callCaptureCallback(true);
                }

                @Override
                public void onServiceDisconnected(ComponentName name) {
                    stopCapture();
                }
            };

            Intent intent = new Intent(this, CaptureService.class);
            intent.putExtra(CaptureService.DATA, data);
            if (!bindService(intent, captureConnection, Context.BIND_AUTO_CREATE)) callCaptureCallback(false);
        } else {
            callCaptureCallback(false);
        }
    }

    private void callCaptureCallback(boolean result) {
        if (captureCallback != null) {
            captureCallback.onResult(result);
            captureCallback = null;
        }
    }

    // 录屏 ----------------------------------------------------------------------------- end

    // 截图 ----------------------------------------------------------------------------- start

    private final ScreenFrame.Cache screenShot = new ScreenFrame.Cache(ScreenFrame.Channel.ACCESSIBILITY);
    private final ScreenFrame.Cache projectionFrame = new ScreenFrame.Cache(ScreenFrame.Channel.PROJECTION);
    // 无障碍截图有系统级最小间隔限制，连续截图会以限频错误失败：按 50ms 间隔重试，总预算 3 秒
    private final static long SCREENSHOT_RETRY_INTERVAL_MS = 50;
    private final static long SCREENSHOT_RETRY_BUDGET_MS = 3000;

    // 录屏服务返回独立位图，短暂没有新帧时借用缓存。
    private synchronized ScreenFrame acquireCaptureFrame() {
        long startedAt = SystemClock.uptimeMillis();
        return projectionFrame.publish(captureBinder == null ? null : captureBinder.getScreenShot(), startedAt);
    }

    // 限频等待期间不持有缓存锁。
    public ScreenFrame acquireAccessibilityFrame() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return acquireCaptureFrame();

        long deadline = SystemClock.uptimeMillis() + SCREENSHOT_RETRY_BUDGET_MS;
        int retryCount = 0;
        while (true) {
            long startedAt = SystemClock.uptimeMillis();
            ScreenShotAttempt attempt = takeScreenShotOnce();
            if (attempt.bitmap != null) {
                if (retryCount > 0) AppLog.d("截图", "无障碍截图限频重试 " + retryCount + " 次后成功");
                return screenShot.publish(attempt.bitmap, startedAt);
            }
            // 只有限频错误值得重试：无权限、显示无效等错误重试也不会成功
            boolean retryable = attempt.errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && SystemClock.uptimeMillis() < deadline;
            if (!retryable) {
                AppLog.d("截图", "无障碍截图失败，错误码 " + attempt.errorCode + "，重试 " + retryCount + " 次");
                return getScreenShotFallback();
            }
            retryCount++;
            try {
                Thread.sleep(SCREENSHOT_RETRY_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return getScreenShotFallback();
            }
        }
    }

    // 单次无障碍截图：成功返回新位图，失败返回错误码（位图为空）
    private ScreenShotAttempt takeScreenShotOnce() {
        CompletableFuture<ScreenShotAttempt> future = new CompletableFuture<>();
        TakeScreenshotCallback callback = new TakeScreenshotCallback() {
            @Override
            public void onSuccess(@NonNull ScreenshotResult result) {
                Bitmap copy = null;
                try (HardwareBuffer hardwareBuffer = result.getHardwareBuffer()) {
                    Bitmap bitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, result.getColorSpace());
                    if (bitmap != null) {
                        copy = bitmap.copy(Bitmap.Config.ARGB_8888, true);
                        bitmap.recycle();
                    }
                } catch (Exception e) {
                    AppLog.e("截图", "无障碍截图转为软件位图失败", e);
                }
                if (copy == null) {
                    future.complete(new ScreenShotAttempt(null, ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR));
                    return;
                }

                if (!future.complete(new ScreenShotAttempt(copy, 0))) copy.recycle();
            }

            @Override
            public void onFailure(int errorCode) {
                future.complete(new ScreenShotAttempt(null, errorCode));
            }
        };

        try {
            takeScreenshot(0, ThreadUtil.getExecutorService(), callback);
        } catch (RejectedExecutionException e) {
            // 线程池已满，截图请求没有提交，直接退回缓存的截图
            AppLog.e("截图", "getScreenShotByAccessibility: 线程池已满，截图未能提交", e);
            return new ScreenShotAttempt(null, ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR);
        }

        try {
            // 等待上限略大于重试预算：回调丢失时不能把任务线程永久卡住
            return future.get(SCREENSHOT_RETRY_BUDGET_MS + 1000, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            // 退出后迟到的回调由 complete 的返回值判断是否需要直接回收。
            if (!future.cancel(false)) {
                ScreenShotAttempt late = future.getNow(null);
                if (late != null && late.bitmap != null) late.bitmap.recycle();
            }
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            else AppLog.e("截图", "无障碍截图等待超时", e);
            return new ScreenShotAttempt(null, ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR);
        }
    }

    // 无障碍截图失败后的兜底：先给缓存的上一帧，没有缓存再退回录屏通道
    private ScreenFrame getScreenShotFallback() {
        ScreenFrame cached = screenShot.acquire();
        if (cached.bitmap() != null || !isCaptureEnabled()) return cached;
        cached.close();
        return acquireCaptureFrame();
    }

    private record ScreenShotAttempt(Bitmap bitmap, int errorCode) {
    }

    // 识图调用者在整个读取期间持有租约。
    public ScreenFrame acquireScreenFrame() {
        if (isCaptureEnabled()) return acquireCaptureFrame();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return acquireAccessibilityFrame();
        return ScreenFrame.borrowed(null);
    }

    // 其他入口沿用缓存有效期，下一次换帧后不再保证位图可用。
    public Bitmap tryGetScreenShot() {
        try (ScreenFrame frame = acquireScreenFrame()) {
            return frame.bitmap();
        }
    }

    // 截图 ----------------------------------------------------------------------------- end

    // 按键 ----------------------------------------------------------------------------- start
    private Handler handler;

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (event == null) return super.onKeyEvent(event);
        if (handler == null) handler = new Handler(Looper.getMainLooper());

        // 手柄输入：数字键命中手柄来源时归一化并分发任务，事件本身仍原样放行给前台应用
        if (GamepadInputManager.getInstance().handleBackgroundKeyEvent(event)) {
            return super.onKeyEvent(event);
        }

        // 「音量按键关闭任务」开关：音量减短按停止全部任务、长按开关软件功能（原逻辑不动）
        if (SettingSaver.TASK_VOLUME_KEY_STOP.get() && event.getKeyCode() == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                handler.postDelayed(() -> {
                    Toast.makeText(this, isEnabled() ? R.string.app_setting_disable : R.string.app_setting_enabled, Toast.LENGTH_SHORT).show();
                    setEnabled(!isEnabled());
                }, 2000);
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                handler.removeCallbacksAndMessages(null);
                if (isEnabled()) stopAllTask();
            }
            return super.onKeyEvent(event);
        }

        // 音量键任务触发：长按 2 秒上报事件中心（音量加任何时候可用；音量减仅在停止开关关闭时走到这里）
        if (event.getKeyCode() == KeyEvent.KEYCODE_VOLUME_DOWN || event.getKeyCode() == KeyEvent.KEYCODE_VOLUME_UP) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                handler.postDelayed(() -> TaskInfoSummary.getInstance().setVolumeKeyInfo(event.getKeyCode()), 2000);
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                handler.removeCallbacksAndMessages(null);
            }
        }
        return super.onKeyEvent(event);
    }
    // 按键 ----------------------------------------------------------------------------- end

    // 手势 ----------------------------------------------------------------------------- start
    public void runGesture(int x, int y, int time, BooleanResultCallback callback) {
        runGesture(Display.DEFAULT_DISPLAY, x, y, time, callback);
    }

    // 按屏下发单击/长按：Android 11+ 用 GestureDescription.Builder.setDisplayId
    public void runGesture(int displayId, int x, int y, int time, BooleanResultCallback callback) {
        if (x >= 0 && y >= 0 && time > 0) {
            Path path = new Path();
            path.moveTo(x, y);
            runGesture(displayId, Collections.singleton(new GestureDescription.StrokeDescription(path, 0, time)), callback);
            return;
        }
        if (callback != null) callback.onResult(false);
    }

    public void runGesture(Set<GestureDescription.StrokeDescription> strokeDescriptions, BooleanResultCallback callback) {
        runGesture(Display.DEFAULT_DISPLAY, strokeDescriptions, callback);
    }

    public void runGesture(int displayId, Set<GestureDescription.StrokeDescription> strokeDescriptions, BooleanResultCallback callback) {
        // 注入通道观测（B1）：任务线程调用时把无障碍手势的成败记到当前任务上
        TaskRunnable currentTask = TaskRunnable.current();
        long startedAt = SystemClock.uptimeMillis();
        if (strokeDescriptions == null || strokeDescriptions.isEmpty()) {
            if (currentTask != null) currentTask.recordAccessibilityGesture(false, 0, "空手势");
            if (callback != null) callback.onResult(false);
            return;
        }

        GestureDescription.Builder builder = new GestureDescription.Builder();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setDisplayId(displayId);
        } else if (displayId != Display.DEFAULT_DISPLAY) {
            // 低版本没有按屏手势，不能把副屏坐标当主屏坐标下发
            if (currentTask != null) {
                currentTask.recordAccessibilityGesture(false,
                        SystemClock.uptimeMillis() - startedAt, "低版本不支持按屏手势");
            }
            if (callback != null) callback.onResult(false);
            return;
        }
        for (GestureDescription.StrokeDescription strokeDescription : strokeDescriptions) {
            builder.addStroke(strokeDescription);
        }
        boolean dispatched = dispatchGesture(builder.build(), new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gestureDescription) {
                super.onCompleted(gestureDescription);
                if (currentTask != null) {
                    currentTask.recordAccessibilityGesture(true,
                            SystemClock.uptimeMillis() - startedAt, null);
                }
                if (callback != null) callback.onResult(true);
            }

            @Override
            public void onCancelled(GestureDescription gestureDescription) {
                super.onCancelled(gestureDescription);
                if (currentTask != null) {
                    currentTask.recordAccessibilityGesture(false,
                            SystemClock.uptimeMillis() - startedAt, "手势被系统取消");
                }
                if (callback != null) callback.onResult(false);
            }
        }, null);
        if (!dispatched) {
            if (currentTask != null) currentTask.recordAccessibilityGesture(false,
                    SystemClock.uptimeMillis() - startedAt, "系统拒绝下发手势");
            if (callback != null) callback.onResult(false);
        }
    }

    public void runGesture(List<Set<GestureDescription.StrokeDescription>> strokeDescriptions, BooleanResultCallback callback) {
        runGesture(Display.DEFAULT_DISPLAY, strokeDescriptions, callback);
    }

    public void runGesture(int displayId, List<Set<GestureDescription.StrokeDescription>> strokeDescriptions, BooleanResultCallback callback) {
        if (strokeDescriptions == null || strokeDescriptions.isEmpty()) {
            if (callback != null) callback.onResult(false);
            return;
        }

        GestureHandler gestureHandler = new GestureHandler(displayId, strokeDescriptions, callback);
        gestureHandler.dispatchGesture();
    }

    private class GestureHandler {
        private final int displayId;
        private final List<Set<GestureDescription.StrokeDescription>> strokeList;
        private final BooleanResultCallback callback;

        public GestureHandler(int displayId, List<Set<GestureDescription.StrokeDescription>> strokeList, BooleanResultCallback callback) {
            this.displayId = displayId;
            this.strokeList = strokeList;
            this.callback = callback;
        }

        private void dispatchGesture() {
            if (strokeList.isEmpty()) {
                if (callback != null) callback.onResult(true);
                return;
            }
            runGesture(displayId, strokeList.remove(0), result -> {
                if (result) {
                    dispatchGesture();
                } else {
                    if (callback != null) callback.onResult(false);
                }
            });
        }
    }
    // 手势 ----------------------------------------------------------------------------- end

    // 播放声音 ----------------------------------------------------------------------------- start
    private final Map<String, MediaPlayer> playerMap = new HashMap<>();

    public void playSound(String path, int index) {
        stopSound(path);
        try {
            MediaPlayer mediaPlayer = new MediaPlayer();
            mediaPlayer.setDataSource(this, Uri.parse(path));
            mediaPlayer.setAudioAttributes(new AudioAttributes.Builder().setUsage(index == 0 ? AudioAttributes.USAGE_MEDIA : AudioAttributes.USAGE_NOTIFICATION_RINGTONE).setContentType(index == 0 ? AudioAttributes.CONTENT_TYPE_MUSIC : AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            mediaPlayer.setOnPreparedListener(mp -> {
                playerMap.put(path, mp);
                mp.start();
                int duration = mp.getDuration();
                new Handler(Looper.getMainLooper()).postDelayed(() -> stopSound(path), duration);
            });
            mediaPlayer.prepareAsync();
        } catch (Exception e) {
            AppLog.e(e);
        }
    }

    public void stopSound(String path) {
        if (path == null || path.isEmpty()) {
            playerMap.forEach((s, mediaPlayer) -> {
                mediaPlayer.stop();
                mediaPlayer.release();
            });
            playerMap.clear();
            return;
        }

        MediaPlayer mediaPlayer = playerMap.remove(path);
        if (mediaPlayer != null) {
            mediaPlayer.stop();
            mediaPlayer.release();
        }
    }

    private TextToSpeech tts;
    private final Map<String, BooleanResultCallback> speakCallbacks = new HashMap<>();

    private void initTTS() {
        if (tts != null) return;
        tts = new TextToSpeech(this, status -> {
            // 服务可能已销毁并把 tts 置空，初始化回调此时才到会空指针
            if (status == TextToSpeech.SUCCESS && tts != null) {
                tts.setLanguage(Locale.CHINA);
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override
                    public void onDone(String utteranceId) {
                        BooleanResultCallback callback = speakCallbacks.remove(utteranceId);
                        if (callback != null) callback.onResult(true);
                    }

                    @Override
                    public void onError(String utteranceId) {
                        BooleanResultCallback callback = speakCallbacks.remove(utteranceId);
                        if (callback != null) callback.onResult(false);
                    }

                    @Override
                    public void onStart(String utteranceId) {

                    }
                });
            }
        });
    }

    private void destroyTTS() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
    }

    public void speak(String text, BooleanResultCallback callback) {
        if (tts == null) return;
        String id = UUID.randomUUID().toString();
        speakCallbacks.put(id, callback);

        Bundle params = new Bundle();
        params.putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, id);

        tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, id);
    }

    // 播放声音 ----------------------------------------------------------------------------- end

    // 震动 ----------------------------------------------------------------------------- start
    public void vibrate(long duration) {
        Vibrator vibrator;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager manager = (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            vibrator = manager.getDefaultVibrator();
        } else {
            vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        }
        if (vibrator == null) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(duration, VibrationEffect.DEFAULT_AMPLITUDE));
        } else {
            vibrator.vibrate(duration);
        }
    }
    // 震动 ----------------------------------------------------------------------------- end
}
