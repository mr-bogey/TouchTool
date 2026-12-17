package top.bogey.touch_tool.service;

import android.app.KeyguardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Display;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Stack;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.parent.DynamicPinsAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.action.start.InnerStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.other.log.DateTimeLog;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.other.log.NormalLog;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.service.display.DisplayBootstrap;
import top.bogey.touch_tool.service.display.DisplayCapability;
import top.bogey.touch_tool.service.display.DisplayFailureReason;
import top.bogey.touch_tool.service.display.DisplayKeepAlivePolicy;
import top.bogey.touch_tool.service.display.DisplayProfile;
import top.bogey.touch_tool.service.display.DisplayRecorder;
import top.bogey.touch_tool.service.display.DisplayRotation;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.DisplaySessionPool;
import top.bogey.touch_tool.service.display.DisplayFlags;
import top.bogey.touch_tool.service.display.DisplayGesture;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.service.display.InjectResult;
import top.bogey.touch_tool.service.display.TaskDumpParser;
import top.bogey.touch_tool.service.display.WindowDumpParser;
import top.bogey.touch_tool.service.display.WindowTaskInfo;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.app.MainScreenWatch;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.event.EventBus;
import top.bogey.touch_tool.utils.gamepad.GamepadEvent;
import top.bogey.touch_tool.utils.thread.BranchLimiter;

public class TaskRunnable implements Runnable {
    private final Stack<TaskContext> taskContextStack = new Stack<>();
    // 监听器可能由任意线程回调（分支在自己的线程里结束、取消排队中的运行由调用方线程触发），用并发集合
    private final Set<ITaskListener> listeners = Collections.newSetFromMap(new ConcurrentHashMap<>());

    private final Task task;
    private final StartAction startAction;
    private StartAction executionStart;
    private boolean debug;


    private int progress = 0;
    // 诊断：统计每个动作被执行的次数，用来发现执行链成环导致的重复执行
    private static final Pattern THREAD_SPACES = Pattern.compile("\\s+");
    private final ConcurrentHashMap<String, AtomicInteger> execCounts = new ConcurrentHashMap<>();
    // 单次运行的编号：日志里带上它，能区分「同一个运行跑飞」和「多次运行叠加」
    private static final AtomicLong RUN_SEQ = new AtomicLong(0);
    private final String runId;
    private volatile EngineDiagnostics.Path executionPath = EngineDiagnostics.Path.JAVA;
    private volatile String executionFallback = "";
    // 单次运行的步数上限：即使执行链成环，也不会把任务线程一直占着
    private static final int MAX_STEPS = 200_000;

    private volatile Future<?> future;
    private volatile boolean interrupt = false;
    private volatile long pauseTime = -1;
    private volatile boolean forcePaused = false;

    // run() 是否已经开始执行：用来区分「排队中被取消（run() 永不执行）」和「已在跑」
    private volatile boolean started = false;
    // 收尾只做一次：run() 的 finally 与 stop() 取消排队任务都可能走到收尾
    private final AtomicBoolean finished = new AtomicBoolean(false);
    // 完成信号：等待异步分支时直接等它，不用轮询
    private final CompletableFuture<Void> done = new CompletableFuture<>();
    // 「被停止」信号：等待方用它提前退出，不必等卡在不可中断动作里的分支真正跑完
    private final CompletableFuture<Void> stopSignal = new CompletableFuture<>();
    // 「完成或停止」的合并信号，见 getDoneOrStopped()
    private volatile CompletableFuture<Void> doneOrStopped;
    // 所属任务运行的根运行：分支共享同一个根，用于按任务运行限流与统计
    private volatile TaskRunnable root;
    // 停止后的宽限报告只排一次
    private final AtomicBoolean stopReportScheduled = new AtomicBoolean(false);

    // 提交前就把分支挂到所属动作上，异步分支晚于父动作结束也能继续写。
    private LogInfo branchLog;

    // 目标屏幕：默认主屏，任务选择虚拟屏时在第一次需要手机动作时懒创建
    private volatile int displayId = Display.DEFAULT_DISPLAY;
    // 屏池租约（A2/G1）：会话由 DisplaySessionPool 统一申请/归还
    private volatile DisplaySessionPool.Leased displayLeased;
    // 本次运行开始时的虚拟屏代次：一键释放后旧运行不再自动建屏，避免刚释放又建一块
    private volatile long displayEpoch;
    // 虚拟屏上启动的 App 包名：用户在主屏打开它时暂停任务
    private volatile String displayAppPackage;
    private volatile boolean mainTakeoverPaused;
    // 建屏失败后本次运行不再重试，避免每个动作都卡在同样的失败上
    private boolean displayFallback = false;
    private final String requestedScreen;
    private final boolean virtualRequested;
    private final boolean namedRequested;
    private final Object displayLock = new Object();
    private boolean retainDisplayOnRelease;
    // 失败原因分级（D3）：运行态列表/自检汇总用，只记首个原因
    private volatile DisplayFailureReason displayFailure = DisplayFailureReason.NONE;
    private volatile String displayFailureDetail = "";
    // 主屏接管与用户手动暂停独立，只有两种暂停都解除后才继续。
    public enum TakeoverState { NONE, OCCUPIED, AWAY, FREEFORM, MOVING, FRAME, FAILED, BLOCKED, RESUMED }
    private volatile TakeoverState takeoverState = TakeoverState.NONE;
    private volatile long takeoverDue;
    private volatile int displayAppTaskId = -1;
    // 注入通道聚合（B1）：任务结束写一行日志
    private final AtomicBoolean gestureFallbackLogged = new AtomicBoolean(false);
    private final InjectResult.Stats injectStats = new InjectResult.Stats();
    // 建屏后的黑屏探测只排一次
    private final AtomicBoolean renderProbeScheduled = new AtomicBoolean(false);
    // E1 保活：定期「活性触摸」线程与 PARTIAL_WAKE_LOCK（绝不使用会点亮主屏的全局唤醒）
    private volatile Thread keepAliveThread;
    private volatile PowerManager.WakeLock displayWakeLock;
    // 任务录制（C4）：JPEG 序列 + 时间戳清单，任务结束停止
    private volatile top.bogey.touch_tool.service.display.DisplayRecorder recorder;

    // 普通日志也可能只来自并行分支，结束时间统一由根运行补一次。
    private volatile boolean logged;
    private final Stack<LogInfo> logStack = new Stack<>();
    private final Stack<Integer> logStackIndex = new Stack<>();

    // 触发时的事件快照：传感器这类「主线程判定、线程池执行」的触发器靠它拿到触发瞬间的值，
    // 否则 execute() 读 TaskInfoSummary 时可能已被后续事件覆盖
    private final TaskInfoSummary.SensorInfo sensorInfo;
    // 手柄触发快照：与传感器同理，execute() 读到的是触发瞬间的按键与设备
    private final GamepadEvent gamepadInfo;

    public TaskRunnable(Task task, StartAction startAction) {
        this(task, startAction, null);
    }

    public TaskRunnable(Task task, StartAction startAction, TaskInfoSummary.SensorInfo sensorInfo) {
        this(task, startAction, sensorInfo, null);
    }

    public TaskRunnable(Task task, StartAction startAction, TaskInfoSummary.SensorInfo sensorInfo, GamepadEvent gamepadInfo) {
        this.task = task;
        this.requestedScreen = task.resolvedScreenId();
        this.namedRequested = task.getDisplayMode() == Task.DISPLAY_MODE_NAMED || !requestedScreen.isEmpty();
        this.virtualRequested = namedRequested || task.isRunOnVirtualDisplay();
        this.startAction = startAction;
        this.sensorInfo = sensorInfo;
        this.gamepadInfo = gamepadInfo;
        this.displayEpoch = DisplayBootstrap.epoch();
        this.debug = task.hasFlag(Task.FLAG_DEBUG) && SettingSaver.TASK_DETAIL_LOG.get();
        String title = task.getTitle();
        if (title == null || title.isEmpty()) title = task.getId();
        this.runId = title + "#" + RUN_SEQ.incrementAndGet();
    }

    // 触发时的传感器事件快照；非传感器触发器为 null
    public TaskInfoSummary.SensorInfo getSensorInfo() {
        return sensorInfo;
    }

    // 触发时的手柄事件快照；非手柄触发器为 null
    public GamepadEvent getGamepadInfo() {
        return gamepadInfo;
    }

    // 重复执行最多的前几个动作，用于定位成环点
    private String topRepeats(int count) {
        List<Map.Entry<String, AtomicInteger>> list = new ArrayList<>(execCounts.entrySet());
        list.sort((a, b) -> Integer.compare(b.getValue().get(), a.getValue().get()));
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < Math.min(count, list.size()); i++) {
            Map.Entry<String, AtomicInteger> entry = list.get(i);
            builder.append(entry.getKey()).append('x').append(entry.getValue().get()).append(' ');
        }
        return builder.toString();
    }

    @Override
    public void run() {
        // 排队中的任务在真正开跑时取当前代次；已跑起来的旧运行仍用开始时的旧代次
        displayEpoch = DisplayBootstrap.epoch();
        started = true;
        CURRENT.set(this);
        long execStartNanos = System.nanoTime();            // 执行耗时打点起点（压测用）
        // 线程名带上任务标题，logcat / ANR trace / dumpsys 里能对上号；跑完还原池线程原名
        Thread thread = Thread.currentThread();
        String oldThreadName = thread.getName();
        thread.setName(buildThreadName());
        try {
            try {
                if (getRoot() == this && SettingSaver.TASK_RESET_DETAIL_LOG.get()) {
                    LogSaver.getInstance().clearLog(task.getId());
                }

                // 指定屏在首个动作之前取得控制，缺失、占用或启动失败时整次运行停止。
                if (getRoot() == this && namedRequested) {
                    if (requestedScreen.isEmpty()) throw stopForDisplayLoss("缺少指定屏幕标识，请重新选择");
                    requireDisplay();
                }
                task.execute(this, startAction, result -> {
                    if (result && !listeners.isEmpty()) {
                        for (ITaskListener listener : listeners) listener.onStart(this);
                    }
                });
            } catch (Throwable e) {
                AppLog.e(e);

                String errorInfo = e.toString();
                try {
                    StringWriter stringWriter = new StringWriter();
                    PrintWriter printWriter = new PrintWriter(stringWriter);
                    e.printStackTrace(printWriter);
                    errorInfo = stringWriter.toString();
                } catch (Exception ignored) {
                }
                addLog(errorInfo);
            }

            try {
                while (!logStack.isEmpty()) {
                    finishLog(null);
                }
                if (logged && getRoot() == this) addLog(new LogInfo(new DateTimeLog()), 0);
            } catch (Exception e) {
                AppLog.e(e);
            }
        } finally {
            thread.setName(oldThreadName);
            CURRENT.remove();
            // 正常跑完（非被停止）时打印执行耗时；被 stop() 置 interrupt 的不计
            if (!interrupt) {
                long execMs = (System.nanoTime() - execStartNanos) / 1_000_000;
                int maxRepeat = 0;
                String maxId = null;
                for (Map.Entry<String, AtomicInteger> e : execCounts.entrySet()) {
                    int repeats = e.getValue().get();
                    if (repeats > maxRepeat) {
                        maxRepeat = repeats;
                        maxId = e.getKey();
                    }
                }
                android.util.Log.d("BlueprintPerf", "exec " + runId + ": " + execMs + " ms, actions=" + progress
                        + " distinct=" + execCounts.size() + " maxRepeat=" + maxRepeat + " maxId=" + maxId);
            }
            finishOnce();
        }
    }

    private String buildThreadName() {
        String prefix = startAction instanceof InnerStartAction ? "tt-branch-" : "tt-task-";
        String title = task.getTitle();
        if (title == null || title.isEmpty()) title = task.getId();
        title = THREAD_SPACES.matcher(title).replaceAll("_");
        if (title.length() > 12) title = title.substring(0, 12);
        return prefix + title;
    }

    // 统一的收尾出口：正常跑完和「取消排队中的运行」都走这里，保证 onFinish 只触发一次
    private void finishOnce() {
        if (!finished.compareAndSet(false, true)) return;
        interrupt = true;
        // 注入通道聚合（B1）：结束时写一行，不逐次刷日志
        reportInjectStats();
        stopRecorder();
        stopActivityKeepAlive();
        // 任务级虚拟屏统一在这里释放；分支共享根运行的屏，只由根运行释放
        releaseDisplayAsync();
        finishBranchLog();
        for (ITaskListener listener : new ArrayList<>(listeners)) {
            if (listener == null) continue;
            // 先摘掉再回调：与 addListener 的「已收尾立即补一次」互斥，避免同一个监听被回调两次
            if (!listeners.remove(listener)) continue;
            try {
                listener.onFinish(this);
            } catch (Throwable e) {
                AppLog.e("线程", "onFinish 回调异常", e);
            }
        }
        done.complete(null);
        // 任务生命周期事件（G4）：只带基本类型参数，不把 TaskRunnable 引用挂到总线上
        // finishOnce 可能在任意线程执行，EventBus 线程安全
        EventBus.emit(EventBus.EVENT_TASK_FINISHED, task.getId(), runId, interrupt);
    }

    // 已适配根任务冻结本次入口，运行中编辑存档不能改变该实例的停止条件。
    public void pushCompiledStack(Task task, StartAction entry) {
        pushStack(task, entry);
        executionStart = entry;
    }

    public void pushStack(Task task, Action action) {
        taskContextStack.push(new TaskContext(task, action));
        if (debug) logStackIndex.push(logStack.size());
    }

    public void popStack() {
        taskContextStack.pop();
        if (debug) {
            int index = logStackIndex.pop();
            while (logStack.size() > index) {
                finishLog(null);
            }
        }
    }

    public Task getTask() {
        if (taskContextStack.isEmpty()) return task;
        return taskContextStack.peek().getTask();
    }

    // 未进入执行帧的预览/编辑调用保留原有动态输入列表。
    public <T extends Action & DynamicPinsAction> List<Pin> inputPins(T action) {
        if (!RuntimeBindings.DYNAMIC_INPUT_CACHE || taskContextStack.isEmpty()) return action.getDynamicPins();
        return taskContextStack.peek().bindings.inputs(action);
    }

    // 查询只解析目标，取值、输出重置、短路和日志仍由动作按需执行。
    public Pin resolveLink(Pin pin) {
        if (!RuntimeBindings.JAVA_RUNTIME_INDEX || taskContextStack.isEmpty()) return pin.getLinkedPin(getTask());
        TaskContext frame = taskContextStack.peek();
        return frame.bindings.resolve(frame.task, pin);
    }

    public Action getAction() {
        return taskContextStack.peek().getStartAction();
    }

    public Task getStartTask() {
        return task;
    }

    public StartAction getStartAction() {
        return startAction;
    }

    // 单次运行的编号：与日志里的运行编号一致，用来在事件总线上区分并发运行
    public String getRunId() {
        return runId;
    }

    // 样本按运行实例记录，分支或其它并发任务不能改写本次执行路径。
    public void recordExecutionPath(EngineDiagnostics.Path path, String fallback) {
        executionFallback = fallback;
        executionPath = path;
    }

    public String getExecutionPath() { return executionPath.name(); }

    public String getExecutionFallback() { return executionFallback; }

    // 显示路由 --------------------------------------------------------------------- start

    // 当前线程正在跑的任务：无障碍手势在系统回调里拿不到 runnable，用线程级引用把注入通道记到任务上
    private static final ThreadLocal<TaskRunnable> CURRENT = new ThreadLocal<>();

    public static TaskRunnable current() {
        return CURRENT.get();
    }

    public static void recordInjectForCurrent(InjectResult result) {
        TaskRunnable runnable = CURRENT.get();
        if (runnable != null) runnable.recordInject(result);
    }

    // 管理页停止任务前核对控制者，屏号复用后不干扰新任务。
    public boolean controlsScreen(DisplaySessionPool.Target target) {
        return target != null && target.controlled() && target.controller() == displayLeased;
    }

    // 分支沿用根运行的屏，避免同一任务内跨屏。
    public int getDisplayId() {
        TaskRunnable rootRunnable = getRoot();
        if (rootRunnable != this) return rootRunnable.getDisplayId();
        return displayId;
    }

    // 任务级建屏参数（A1）：任务自己配了就用任务的，否则用全局默认
    public DisplayProfile resolveDisplayProfile() {
        String json = task == null ? null : task.getDisplayProfile();
        if (json == null || json.isEmpty()) {
            try {
                json = SettingSaver.TASK_DISPLAY_PROFILE.get();
            } catch (Throwable ignored) {
            }
        }
        return DisplayProfile.fromJson(json);
    }

    // 任务级生命周期策略（A3）：任务没配就跟随全局默认
    public DisplayKeepAlivePolicy resolveKeepAlivePolicy() {
        if (task != null && task.hasDisplayKeepAliveOverride()) {
            return DisplayKeepAlivePolicy.of(task.getDisplayKeepAliveMode(), task.getDisplayKeepAliveMinutes());
        }
        try {
            return DisplayKeepAlivePolicy.of(SettingSaver.TASK_DISPLAY_KEEP_ALIVE_MODE.get(),
                    SettingSaver.TASK_DISPLAY_KEEP_ALIVE_MINUTES.get());
        } catch (Throwable e) {
            return DisplayKeepAlivePolicy.destroy();
        }
    }

    // 实验性 flags 预设（A4）：全局设置，误配时设置页一键恢复默认
    public int resolveFlagsPreset() {
        try {
            return DisplayFlags.clampPreset(SettingSaver.TASK_DISPLAY_FLAGS_PRESET.get());
        } catch (Throwable e) {
            return DisplayFlags.PRESET_DEFAULT;
        }
    }

    // 取当前运行的目标屏：需要虚拟屏时从屏池租借，失败回退主屏并记原因，不阻塞任务
    public int requireDisplay() {
        TaskRunnable rootRunnable = getRoot();
        if (rootRunnable != this) return rootRunnable.requireDisplay();

        synchronized (displayLock) {
            if (isStopped()) throw new IllegalStateException("任务已停止");
            if (displayEpoch != DisplayBootstrap.epoch()) {
                if (displayLeased != null || !requestedScreen.isEmpty()) throw stopForDisplayLoss("虚拟屏已被手动释放");
                return Display.DEFAULT_DISPLAY;
            }
            DisplaySession session = getDisplaySessionLocked();
            if (session != null) {
                if (!session.isUsable() || !DisplayCapability.hasDisplayService()) {
                    throw stopForDisplayLoss("虚拟屏或特权通道已断开");
                }
                session.syncGeometry(false);
                return displayId;
            }
            if (displayFallback || task == null || !virtualRequested) return displayId;

            try {
                DisplaySessionPool.Leased leased = acquireDisplayLocked(resolveKeepAlivePolicy());
                if (leased != null) {
                    attachDisplayLocked(leased);
                } else {
                    if (!requestedScreen.isEmpty()) throw stopForDisplayLoss("无法启动指定虚拟屏，请检查特权通道及配置");
                    displayFallback = true;
                    addLog("初次申请虚拟屏失败，已回退主屏");
                }
            } catch (DisplaySessionPool.BusyException busy) {
                recordDisplayFailure(DisplayFailureReason.DISPLAY_BUSY, busy.getMessage());
                stop();
                throw busy;
            }
            return displayId;
        }
    }

    // 屏已失效时停止本次运行，避免旧的坐标和节点落到主屏。
    private IllegalStateException stopForDisplayLoss(String detail) {
        recordDisplayFailure(DisplayFailureReason.SYSTEM_RECYCLED, detail);
        addLog(detail + "，已停止本次任务");
        stop();
        return new IllegalStateException(detail);
    }

    // 迁移或启动成功后再提交路由，失败时归还临时租约。
    public boolean transitionToVirtualDisplay(DisplayKeepAlivePolicy policy, IntPredicate transition) {
        TaskRunnable rootRunnable = getRoot();
        return rootRunnable.transitionToVirtualDisplay(policy, null, transition);
    }

    // 应用流转在临时租约里先处理声音，搬移动作则等确认离开主屏后再接管。
    public boolean transitionToVirtualDisplay(DisplayKeepAlivePolicy policy, String launchPackage, IntPredicate transition) {
        TaskRunnable rootRunnable = getRoot();
        if (rootRunnable != this) return rootRunnable.transitionToVirtualDisplay(policy, launchPackage, transition);
        synchronized (displayLock) {
            if (displayEpoch != DisplayBootstrap.epoch() || isStopped() || isFinished()) return false;
            DisplaySessionPool.Leased previous = displayLeased;
            DisplaySessionPool.Leased candidate = previous;
            try {
                if (candidate != null && !candidate.session.isUsable()) return false;
                if (candidate == null) candidate = acquireDisplayLocked(policy);
                if (candidate == null || isStopped() || !candidate.session.isUsable()) return false;
                int targetId = candidate.getDisplayId();
                if (launchPackage == null) {
                    if (!transition.test(targetId)) return false;
                } else if (!candidate.session.launch(launchPackage, () -> transition.test(targetId))) return false;
                if (!candidate.session.isUsable() || displayEpoch != DisplayBootstrap.epoch()
                        || isStopped() || isFinished()) return false;
                if (previous == null) attachDisplayLocked(candidate);
                displayFallback = false;
                retainDisplayOnRelease |= policy.getMode() != DisplayKeepAlivePolicy.MODE_DESTROY;
                return true;
            } catch (DisplaySessionPool.BusyException busy) {
                recordDisplayFailure(DisplayFailureReason.DISPLAY_BUSY, busy.getMessage());
                return false;
            } finally {
                if (previous == null && candidate != null && displayLeased != candidate) {
                    candidate.session.endTask();
                    DisplaySessionPool.getInstance().cancel(candidate);
                }
            }
        }
    }

    // 重绑中的通道最多重试一次，代次改变和停止运行都结束申请。
    private DisplaySessionPool.Leased acquireDisplayLocked(DisplayKeepAlivePolicy policy) {
        if (!DisplayCapability.isAvailable()) {
            recordDisplayFailure(DisplayFailureReason.NO_CHANNEL, "需要 Root 或 Shizuku 特权通道");
            return null;
        }
        DisplayProfile profile = resolveDisplayProfile();
        for (int attempt = 0; attempt < 2 && !isStopped() && !isFinished()
                && displayEpoch == DisplayBootstrap.epoch(); attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
            DisplaySessionPool pool = DisplaySessionPool.getInstance();
            DisplaySessionPool.Leased leased = requestedScreen.isEmpty()
                    ? pool.acquireControl(profile, resolveFlagsPreset(), policy, displayEpoch, false, task.getTitle())
                    : pool.acquireNamed(requestedScreen, displayEpoch, task.getTitle(), false);
            if (leased != null) {
                if (!isStopped() && !isFinished() && leased.session.isUsable()
                        && displayEpoch == DisplayBootstrap.epoch()) {
                    leased.session.beginTask(leased.reused);
                    return leased;
                }
                DisplaySessionPool.getInstance().cancel(leased);
                return null;
            }
        }
        recordDisplayFailure(DisplayFailureReason.CREATE_FAILED, "未取得可用会话");
        return null;
    }

    // 会话确定后启动会话拥有的预览、录制与保活。
    private void attachDisplayLocked(DisplaySessionPool.Leased leased) {
        displayLeased = leased;
        displayId = leased.getDisplayId();
        DisplaySession session = leased.session;
        addLog("已在虚拟屏上运行，displayId=" + displayId + "，实际参数 " + session.getProfile().label()
                + " " + session.getWidth() + "×" + session.getHeight() + "@" + session.getDensityDpi());
        startActivityKeepAlive();
        startRecorderIfNeeded();
        try {
            if (task.isDisplayPreviewEnabled() && SettingSaver.TASK_DISPLAY_PREVIEW.get()) {
                top.bogey.touch_tool.ui.custom.float_view.DisplayPreviewFloatView.show(this, true);
            }
        } catch (Throwable ignored) {
        }
    }

    // 启动与切屏串行，回退后后续动作与本次启动使用同一路由。
    public void openAppOnCurrentDisplay(String packageName, IntPredicate startOnDisplay, Runnable startOnMain) {
        TaskRunnable rootRunnable = getRoot();
        if (rootRunnable != this) {
            rootRunnable.openAppOnCurrentDisplay(packageName, startOnDisplay, startOnMain);
            return;
        }
        synchronized (displayLock) {
            int targetDisplay = requireDisplay();
            if (isStopped() || isFinished()) return;
            if (targetDisplay == Display.DEFAULT_DISPLAY) {
                startOnMain.run();
                return;
            }
            if (displayLeased.session.launch(packageName, () -> startOnDisplay.test(targetDisplay)) || isStopped()) return;
            if (displayEpoch != DisplayBootstrap.epoch() || !displayLeased.session.isUsable()) {
                throw stopForDisplayLoss("启动应用期间虚拟屏已失效");
            }
            if (!requestedScreen.isEmpty()) throw stopForDisplayLoss("未能在指定屏幕打开应用");
            startOnMain.run();
            displayFallback = true;
            releaseDisplayLocked();
        }
    }

    // 以启动确认时的系统任务号为准，避免再次按包名查找时选中另一个同包实例。
    public int confirmedTaskId(IDisplayService service, int targetDisplay, String packageName) {
        return waitTopTaskId(service, targetDisplay, packageName, 1500);
    }

    // 无包名的隐式 Intent 沿用启动结果，不接管无法确认的应用。
    public boolean confirmAndTrackApp(IDisplayService service, int targetDisplay, String packageName) {
        if (packageName == null || packageName.isEmpty()) return true;
        int taskId = confirmedTaskId(service, targetDisplay, packageName);
        if (taskId <= 0) return false;
        trackDisplayApp(packageName, taskId);
        return true;
    }

    // 打开应用时主屏正占用目标应用，停止本次运行以保留用户正在操作的窗口。
    public void stopForDisplayConflict(String packageName) {
        TaskRunnable rootRunnable = getRoot();
        rootRunnable.recordDisplayFailure(DisplayFailureReason.MAIN_IN_USE, packageName);
        rootRunnable.addLog("目标应用正在主屏使用，已停止本次任务：" + packageName);
        rootRunnable.stop();
    }


    public Bitmap tryGetScreenShot() {
        DisplaySession.FrameSnapshot frame = tryGetScreenFrame();
        return frame == null ? null : frame.bitmap();
    }

    // 截图与序号同时取得；主屏没有虚拟屏帧元数据。
    public DisplaySession.FrameSnapshot tryGetScreenFrame() {
        int current = requireDisplay();
        if (current != Display.DEFAULT_DISPLAY) return getVirtualFrame();
        MainAccessibilityService service = MainApplication.getInstance().getService();
        Bitmap bitmap = service == null ? null : service.tryGetScreenShot();
        return bitmap == null || current != getDisplayId() ? null : new DisplaySession.FrameSnapshot(bitmap, null);
    }

    // 识图结束前保护主屏旧帧，虚拟屏独立快照用完即回收。
    public ScreenFrame acquireVisionFrame() {
        int current = requireDisplay();
        if (current != Display.DEFAULT_DISPLAY) {
            DisplaySession.FrameSnapshot frame = getVirtualFrame();
            return ScreenFrame.owned(frame == null ? null : frame.bitmap());
        }
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null) return ScreenFrame.borrowed(null);
        ScreenFrame frame = service.acquireScreenFrame();
        if (current == getDisplayId()) return frame;
        frame.close();
        return ScreenFrame.borrowed(null);
    }

    // 同时获取虚拟屏图片与元数据，切屏后的旧结果不可返回。
    private DisplaySession.FrameSnapshot getVirtualFrame() {
        DisplaySession session = getDisplaySession();
        if (session == null) return null;
        Object consumer = new Object();
        // 截图只在取帧期间持有消费者引用：取完立即释放，挂机时不额外拷贝
        session.addConsumer(consumer);
        try {
            if (isCurrentInterrupt()) return null;
            DisplaySession.FrameSnapshot frame = session.awaitTaskFrame(1000);
            if (frame != null && getDisplaySession() != session) {
                frame.bitmap().recycle();
                return null;
            }
            return frame;
        } finally {
            session.removeConsumer(consumer);
        }
    }

    // 注入通道记录（B1）：统一聚合到任务，结束写一行
    public void recordInject(InjectResult result) {
        if (result == null) return;
        injectStats.record(result);
    }

    // 无障碍手势结果：由 MainAccessibilityService 在回调里上报
    public void recordAccessibilityGesture(boolean ok, long elapsedMs, String detail) {
        recordInject(ok ? InjectResult.ok(InjectResult.Channel.ACCESSIBILITY, elapsedMs)
                : InjectResult.failed(InjectResult.Channel.ACCESSIBILITY, elapsedMs, detail));
    }

    // 系统按键按焦点窗口路由，由特权通道向虚拟屏发送。
    public InjectResult injectDisplayKey(int keyCode) {
        int current = requireDisplay();
        if (current == Display.DEFAULT_DISPLAY) return InjectResult.none("主屏不需要特权按键");
        long start = System.currentTimeMillis();
        IDisplayService service = DisplayCapability.displayService();
        if (service == null) {
            InjectResult result = InjectResult.none("无特权通道");
            recordInject(result);
            recordDisplayFailure(DisplayFailureReason.INJECT_FAILED, "无特权通道");
            return result;
        }
        boolean ok = false;
        try {
            DisplaySession session = getDisplaySession();
            if (session != null) session.noteActivity();
            ok = service.injectKey(current, keyCode);
        } catch (Throwable e) {
            AppLog.e("虚拟屏", "注入失败", e);
        }
        // Root 按键走 input -d；Shizuku 优先使用定向 InputManager。
        InjectResult.Channel channel = service instanceof top.bogey.touch_tool.service.display.RootDisplayService
                ? InjectResult.Channel.SHELL : InjectResult.Channel.PRIVILEGED;
        InjectResult result = ok ? InjectResult.ok(channel, System.currentTimeMillis() - start)
                : InjectResult.failed(channel, System.currentTimeMillis() - start, "按键");
        recordInject(result);
        if (!ok) recordDisplayFailure(DisplayFailureReason.INJECT_FAILED, "按键");
        return result;
    }

    // 手势固定投递到开始执行时的副屏，切屏、销毁或停止时取消当前触摸。
    public boolean playDisplayGesture(int target, List<PinTouchPath.PathPart> parts, float speed) {
        IDisplayService service = DisplayCapability.displayService();
        DisplaySession session = getDisplaySession();
        if (session != null) session.noteActivity();
        Rect bounds = DisplayUtil.getScreenArea(MainApplication.getInstance(), target);
        DisplayGesture.Result result = DisplayGesture.run(service, target, bounds, parts, speed,
                () -> isCurrentInterrupt() || getDisplayId() != target || session == null || !session.isUsable());
        result.attempts().forEach(this::recordInject);
        if (!result.ok() && !isCurrentInterrupt()) {
            recordDisplayFailure(DisplayFailureReason.INJECT_FAILED, "屏 " + target + "，" + result.detail());
        } else if (result.ok() && result.attempts().size() > 1 && gestureFallbackLogged.compareAndSet(false, true)) {
            addLog("虚拟屏手势已切换通道：屏 " + target + "，" + result.detail());
        }
        return result.ok();
    }

    private DisplaySession getDisplaySessionLocked() {
        DisplaySessionPool.Leased leased = displayLeased;
        return leased == null ? null : leased.session;
    }

    private DisplaySession getDisplaySession() {
        TaskRunnable rootRunnable = getRoot();
        if (rootRunnable != this) return rootRunnable.getDisplaySession();
        synchronized (displayLock) {
            return getDisplaySessionLocked();
        }
    }

    // 预览/录制等消费者：持有时才会拷贝整帧（C1）
    public DisplaySession addFrameConsumer(Object token) {
        requireDisplay();
        DisplaySession session = getDisplaySession();
        if (session != null) session.addConsumer(token);
        return session;
    }

    // 返回实际挂载的会话，归还租约后预览仍能从旧会话解绑。
    public DisplaySession addFrameListener(DisplaySession.FrameListener listener) {
        DisplaySession session = getDisplaySession();
        if (session != null) session.addFrameListener(listener);
        return session;
    }

    // IME 策略结果（B2）：仅 1 表示已确认本屏输入法策略
    private final AtomicBoolean imeFallbackLogged = new AtomicBoolean(false);

    public boolean isDisplayImeLocal() {
        DisplaySession session = getDisplaySession();
        return session != null && session.getImePolicy() == 1;
    }

    // 卡级降级标记：只记一次，避免每个输入动作刷一行日志
    public void logImeFallbackIfNeeded() {
        DisplaySession session = getDisplaySession();
        if (session == null || session.getImePolicy() == 1) return;
        if (imeFallbackLogged.compareAndSet(false, true)) {
            addLog("未确认虚拟屏本地输入法策略，已降级为节点 setText / 剪贴板注入");
        }
    }


    // 图片/OCR 坐标 → 当前屏逻辑坐标（C5）：
    // 图片针脚会按当前屏尺寸缩放，OCR 返回的是位图像素；建屏参数（A1）改变尺寸/DPI 后，
    // 必须按位图与目标屏的实际尺寸换算，否则 OCR 点到的是旧比例的位置。
    public android.graphics.Rect mapImageAreaToDisplay(android.graphics.Rect area, Bitmap bitmap) {
        if (area == null) return null;
        if (bitmap == null || bitmap.isRecycled() || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) {
            return area;
        }
        int targetWidth;
        int targetHeight;
        DisplaySession session = getDisplaySession();
        if (session != null) {
            targetWidth = session.getWidth();
            targetHeight = session.getHeight();
        } else {
            int[] main = DisplaySession.mainMetrics();
            targetWidth = main[0];
            targetHeight = main[1];
        }
        float scaleX = (float) targetWidth / bitmap.getWidth();
        float scaleY = (float) targetHeight / bitmap.getHeight();
        if (Math.abs(scaleX - 1f) < 0.001f && Math.abs(scaleY - 1f) < 0.001f) return area;
        android.graphics.Rect mapped = new android.graphics.Rect(
                Math.round(area.left * scaleX), Math.round(area.top * scaleY),
                Math.round(area.right * scaleX), Math.round(area.bottom * scaleY));
        mapped.left = Math.max(0, mapped.left);
        mapped.top = Math.max(0, mapped.top);
        mapped.right = Math.min(targetWidth, Math.max(mapped.left, mapped.right));
        mapped.bottom = Math.min(targetHeight, Math.max(mapped.top, mapped.bottom));
        return mapped;
    }

    // 主屏真实尺寸与密度
    private int[] getMainDisplayMetrics() {
        return DisplaySession.mainMetrics();
    }

    // 释放虚拟屏：任务结束、被停止、异常都从这里收尾；屏池按 A3 策略决定销毁或保留
    public void releaseDisplay() {
        TaskRunnable rootRunnable = getRoot();
        if (rootRunnable != this) {
            rootRunnable.releaseDisplay();
            return;
        }
        synchronized (displayLock) {
            releaseDisplayLocked();
        }
    }

    private void releaseDisplayLocked() {
        releaseDisplayLocked(null);
    }

    // 指定应用召回后只销毁来源屏。调用方另有运行屏时，结束控制并留池。
    private void releaseDisplayLocked(DisplaySessionPool.Leased recalled) {
        top.bogey.touch_tool.ui.custom.float_view.DisplayPreviewFloatView.dismissFor(this);
        stopRecorder();
        stopActivityKeepAlive();
        DisplaySessionPool.Leased leased = displayLeased;
        displayLeased = null;
        MainScreenWatch.detach(this);
        displayAppTaskId = -1;
        boolean retain = retainDisplayOnRelease;
        retainDisplayOnRelease = false;
        int releasedId = displayId;
        displayId = Display.DEFAULT_DISPLAY;
        if (leased == null) return;
        leased.session.endTask();
        try {
            // 应用流转可以显式请求保留，普通任务按有效的生命周期收尾。
            if (leased == recalled) {
                DisplaySessionPool.getInstance().destroyControlled(leased);
            } else if (recalled != null || (retain && leased.policy.getMode() == DisplayKeepAlivePolicy.MODE_DESTROY)) {
                DisplaySessionPool.getInstance().releaseKeeping(leased);
                addLog("保留虚拟屏到空闲（displayId=" + releasedId + "）");
            } else {
                DisplaySessionPool.getInstance().releaseAfterTask(leased);
            }
        } catch (Throwable e) {
            AppLog.e("虚拟屏", "释放虚拟屏失败", e);
        }
        DisplayBootstrap.logInventory("任务结束");
    }

    // 收尾路径可能在主线程（取消排队中的运行）触发，释放放后台做，别卡 UI
    private void releaseDisplayAsync() {
        if (!isRoot()) return;
        ThreadUtil.execute(this::releaseDisplay);
    }

    // 失败原因分级（D3）：只保留首个原因，避免后续回退把根因覆盖掉
    public void recordDisplayFailure(DisplayFailureReason reason, String detail) {
        if (reason == null || reason == DisplayFailureReason.NONE) return;
        if (displayFailure == DisplayFailureReason.NONE) {
            displayFailure = reason;
            displayFailureDetail = detail == null ? "" : detail;
            addLog("虚拟屏失败原因：" + reason.logLine(detail));
        }
    }

    // 小窗接管成功后清掉上次失败标记，避免运行角标一直显示旧原因
    public void clearDisplayFailure() {
        displayFailure = DisplayFailureReason.NONE;
        displayFailureDetail = "";
    }

    public TakeoverState getTakeoverState() {
        return takeoverState;
    }

    public int getTakeoverSeconds() {
        return (int) Math.max(0, (takeoverDue - SystemClock.uptimeMillis() + 999) / 1000);
    }

    public void setTakeoverState(TakeoverState state, long due) {
        takeoverDue = due;
        takeoverState = state;
    }

    public DisplayFailureReason getDisplayFailure() {
        return displayFailure;
    }

    public String getDisplayFailureDetail() {
        return displayFailureDetail;
    }

    // 注入聚合行（B1）：任务结束前写一次，不逐次刷日志
    private void reportInjectStats() {
        try {
            if (injectStats.hasData()) {
                addLog(injectStats.summary());
            }
        } catch (Throwable ignored) {
        }
    }

    // 启动到虚拟屏后的方向锁定（A5）：读目标 Activity 的 screenOrientation，锁成横屏/竖屏
    public void applyDisplayRotation(String packageName, String activityClass) {
        DisplaySession session = getDisplaySession();
        if (session == null || packageName == null) return;
        if (!DisplayRotation.isSupported(Build.VERSION.SDK_INT)) {
            AppLog.d("虚拟屏", "系统版本低于 Android 12，方向锁定降级为主屏跟随");
            return;
        }
        try {
            PackageManager packageManager = MainApplication.getInstance().getPackageManager();
            Intent launchIntent = activityClass == null
                    ? packageManager.getLaunchIntentForPackage(packageName) : null;
            ComponentName component = launchIntent != null && launchIntent.getComponent() != null
                    ? launchIntent.getComponent()
                    : new ComponentName(packageName, activityClass == null ? "" : activityClass);
            ActivityInfo info = packageManager.getActivityInfo(component, 0);
            int rotation = DisplayRotation.fromScreenOrientation(info.screenOrientation);
            if (rotation == DisplayRotation.ROTATION_UNKNOWN) {
                // 跟随系统/传感器时不锁定，避免和 App 自己的旋转打架
                return;
            }
            boolean ok = session.applyRotationLock(rotation);
            if (ok) {
                addLog("已按目标应用方向锁定虚拟屏 rotation=" + rotation);
            } else {
                addLog("方向锁定下发失败，虚拟屏继续跟随主屏");
            }
        } catch (Throwable e) {
            AppLog.e("虚拟屏", "方向锁定失败", e);
        }
    }

    // 黑屏/拒绝副屏探测（C3）：先看顶层窗口是否 FLAG_SECURE，再等首帧采样结果
    public void probeRenderState(String packageName) {
        DisplaySession session = getDisplaySession();
        if (session == null) return;
        if (!renderProbeScheduled.compareAndSet(false, true)) return;
        final int probeDisplayId = session.getDisplayId();
        ThreadUtil.execute(() -> {
            try {
                // 顶层窗口 FLAG_SECURE：安全页只能黑屏，先给明确结论
                IDisplayService displayService = DisplayCapability.displayService();
                if (displayService != null) {
                    CmdResult dump = displayService.runCommandOnDisplay(probeDisplayId, "dumpsys window windows");
                    String output = dump == null || !dump.getResult() ? null : dump.getOutput();
                    if (output != null && WindowDumpParser.isTopWindowSecure(output, probeDisplayId)) {
                        session.markSecureWindow();
                        addLog("虚拟屏：目标窗口设置了 FLAG_SECURE，画面必然黑屏；"
                                + "这是系统安全限制，建议改用主屏 + 无障碍");
                        return;
                    }
                }
                session.startRenderProbe();
                long deadline = System.currentTimeMillis() + 7000;
                while (System.currentTimeMillis() < deadline && !isStopped() && !isFinished()) {
                    if (!session.isRenderProbeActive()) break;
                    try {
                        Thread.sleep(200);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                DisplaySession.RenderProbe result = session.getRenderProbeResult();
                if (result == DisplaySession.RenderProbe.BLACK) {
                    // 锁屏时 Keyguard 会盖住虚拟屏，抓到的只能是锁屏时钟；这不是「拒绝副屏」，
                    // 先给用户明确结论，别让它按失败原因把任务判死。
                    if (isKeyguardLocked()) {
                        addLog("虚拟屏黑屏：设备处于锁屏状态，Keyguard 覆盖了虚拟屏，请解锁后重试");
                        return;
                    }
                    recordDisplayFailure(DisplayFailureReason.BLACK_FRAME, packageName);
                    addLog("虚拟屏黑屏检测：检测到持续黑帧，请核对目标应用窗口与预览");
                } else if (result == DisplaySession.RenderProbe.NO_FRAME) {
                    addLog("虚拟屏黑屏检测：探测期间未取得首帧");
                } else if (result == DisplaySession.RenderProbe.SECURE) {
                    addLog("虚拟屏：FLAG_SECURE 安全页，只能黑屏，无法绕过");
                }
            } catch (Throwable e) {
                AppLog.e("虚拟屏", "黑屏探测失败", e);
            } finally {
                renderProbeScheduled.set(false);
            }
        });
    }

    // 锁屏判断：黑屏探测先排除 Keyguard 覆盖，避免把「锁屏」误判成「拒绝副屏」
    private boolean isKeyguardLocked() {
        try {
            Context context = MainApplication.getInstance();
            KeyguardManager keyguard = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
            return keyguard != null && keyguard.isKeyguardLocked();
        } catch (Throwable e) {
            return false;
        }
    }

    // E1 保活：前台服务/白名单由设置页引导，这里负责「定期活性触摸」与最后的 PARTIAL_WAKE_LOCK
    private void startActivityKeepAlive() {
        stopActivityKeepAlive();
        int mode;
        try {
            var config = requestedScreen.isEmpty() ? null : top.bogey.touch_tool.service.display.ScreenConfig.find(requestedScreen);
            mode = config != null && config.activityKeep >= 0 ? config.activityKeep : SettingSaver.TASK_DISPLAY_ACTIVITY_KEEP.get();
        } catch (Throwable e) {
            return;
        }
        if (mode == 3) acquireDisplayWakeLock();
        if (mode != 2 && mode != 3) return;
        int intervalMinutes = Math.max(1, SettingSaver.TASK_DISPLAY_ACTIVITY_KEEP_INTERVAL.get());
        Thread thread = new Thread(() -> {
            while (!isFinished() && !isStopped() && getDisplayId() != Display.DEFAULT_DISPLAY) {
                try {
                    Thread.sleep(intervalMinutes * 60_000L);
                } catch (InterruptedException e) {
                    return;
                }
                if (isFinished() || isStopped()) return;
                String packageName = displayAppPackage;
                IDisplayService service = DisplayCapability.displayService();
                if (packageName == null || service == null) continue;
                // 定期 startApp 做「活性触摸」：能力已具备，不会点亮主屏
                try {
                    int code = service.startApp(getDisplayId(), packageName);
                    AppLog.d("虚拟屏", "保活活性触摸 " + packageName + " -> " + code);
                } catch (Throwable e) {
                    AppLog.e("虚拟屏", "保活活性触摸失败", e);
                }
            }
        }, "display-keep-alive");
        thread.setDaemon(true);
        keepAliveThread = thread;
        thread.start();
    }

    private void acquireDisplayWakeLock() {
        try {
            PowerManager powerManager = (PowerManager) MainApplication.getInstance()
                    .getSystemService(Context.POWER_SERVICE);
            if (powerManager == null) return;
            // 只申请 PARTIAL_WAKE_LOCK（保持 CPU、不点亮屏）；绝不用会被点亮主屏的全局唤醒
            PowerManager.WakeLock wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, "TouchTool:virtual-display");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
            displayWakeLock = wakeLock;
        } catch (Throwable e) {
            AppLog.e("虚拟屏", "获取虚拟屏保活唤醒锁失败", e);
        }
    }

    private void stopActivityKeepAlive() {
        Thread thread = keepAliveThread;
        keepAliveThread = null;
        if (thread != null) thread.interrupt();
        PowerManager.WakeLock wakeLock = displayWakeLock;
        displayWakeLock = null;
        if (wakeLock != null) {
            try {
                if (wakeLock.isHeld()) wakeLock.release();
            } catch (Throwable ignored) {
            }
        }
    }

    // 任务录制（C4）：全局开关打开且确实在虚拟屏上时才录
    private void startRecorderIfNeeded() {
        if (getDisplayId() == Display.DEFAULT_DISPLAY) return;
        try {
            if (!SettingSaver.TASK_DISPLAY_RECORD.get()) return;
        } catch (Throwable e) {
            return;
        }
        if (recorder != null && recorder.isRunning()) return;
        DisplaySession session = getDisplaySession();
        if (session == null) return;
        DisplayRecorder newRecorder = new DisplayRecorder(runId, session);
        newRecorder.start();
        recorder = newRecorder;
    }

    private void stopRecorder() {
        top.bogey.touch_tool.service.display.DisplayRecorder current = recorder;
        recorder = null;
        if (current != null) {
            try {
                current.stop();
            } catch (Throwable ignored) {
            }
        }
    }

    // 运行中切屏（D2）：把当前虚拟屏上的应用任务挪到主屏。
    // 默认「接管」= 保持前台；park=true 时「停放」= 搬完把用户原来的前台 App 拉回来，
    // 并在拆屏后延迟再补一次，避免销毁显示触发的焦点重算把搬走的任务重新顶到前台。
    public boolean moveAppToMainDisplay() {
        return moveAppToMainDisplay(false);
    }

    public boolean moveAppToMainDisplay(boolean park) {
        return moveAppToMainDisplay(null, park);
    }

    // 留空沿用本次运行的目标；明确指定包名时才查找已结束任务留下的屏。
    public boolean moveAppToMainDisplay(String packageName, boolean park) {
        TaskRunnable rootRunnable = getRoot();
        if (rootRunnable != this) return rootRunnable.moveAppToMainDisplay(packageName, park);
        synchronized (displayLock) {
            IDisplayService service = DisplayCapability.displayService();
            if (service == null || isStopped() || isFinished() || displayEpoch != DisplayBootstrap.epoch()) return false;
            if (packageName != null && !packageName.isEmpty()) {
                return recallAppLocked(service, packageName, park);
            }
            return moveAppToMainDisplayLocked(service, park);
        }
    }

    // 查栈和搬移不占用屏池全局锁。取得控制权后再核对屏号、包名和原任务编号。
    private boolean recallAppLocked(IDisplayService service, String pkg, boolean park) {
        DisplaySessionPool pool = DisplaySessionPool.getInstance();
        Map<Integer, DisplaySessionPool.Target> available = new HashMap<>();
        for (var target : pool.targets()) {
            if (!target.controlled() || target.controller() == displayLeased) {
                available.put(target.session().getDisplayId(), target);
            }
        }
        int user = android.os.Process.myUid() / 100_000;
        var match = available.isEmpty() ? null : TaskDumpParser.findRecallTask(
                readDisplayTasks(service, Display.DEFAULT_DISPLAY), available.keySet(), pkg, user);
        if (match == null) {
            addLog("召回失败：当前屏和已保留的虚拟屏中未找到唯一的 " + pkg + " 任务");
            return false;
        }
        var target = available.get(match.displayId());
        boolean borrowed = !target.controlled();
        var source = borrowed ? pool.acquireRetained(target, displayEpoch) : displayLeased;
        if (source == null) {
            addLog("召回失败：目标虚拟屏已释放或已被其他任务接管");
            return false;
        }
        boolean moved = false;
        try {
            if (borrowed && !match.equals(TaskDumpParser.findRecallTask(
                    readDisplayTasks(service, match.displayId()), available.keySet(), pkg, user))) {
                addLog("召回失败：原应用任务已改变");
                return false;
            }
            if (isStopped() || isFinished() || !source.session.isUsable()
                    || displayEpoch != DisplayBootstrap.epoch()) return false;
            moved = moveToMainLocked(service, match.taskId(), pkg, park, source);
            return moved;
        } finally {
            if (borrowed && !moved) pool.releaseKeeping(source);
        }
    }

    // 持有原租约，直到按任务 id 确认主屏已接收应用。
    private boolean moveAppToMainDisplayLocked(IDisplayService service, boolean park) {
        DisplaySession session = getDisplaySessionLocked();
        if (session == null || !session.isUsable()) return false;
        int current = session.getDisplayId();
        // 「打开应用」返回后目标任务不一定立刻出现在屏上；等最多 2 秒再搬，
        // 否则 topTaskId 取到 -1，卡片会在应用真正出现前就走「未达成」。
        int taskId = waitTopTaskId(service, current, displayAppPackage, 2000);
        if (taskId <= 0) {
            addLog("移到主屏失败：虚拟屏上没有可搬移的任务");
            return false;
        }
        String movedPackage = displayAppPackage;
        if (movedPackage == null || movedPackage.isEmpty()) {
            WindowTaskInfo info = service.topWindowTask(current);
            movedPackage = info == null ? null : info.packageName;
        }
        return moveToMainLocked(service, taskId, movedPackage, park, null);
    }

    // 只移动原任务，不重新启动应用。确认主屏接收后才释放源屏、切换后续动作的运行位置。
    private boolean moveToMainLocked(IDisplayService service, int taskId, String movedPackage, boolean park,
                                     DisplaySessionPool.Leased recalled) {
        String restore = park ? mainTopComponent(service) : null;
        boolean moved = moveAndConfirm(service, taskId, Display.DEFAULT_DISPLAY);
        if (moved) {
            addLog(park ? "已把应用停放到主屏（恢复原应用）" : "已把应用移到主屏（接管）");
            // 切回主屏后本次运行不再自动建屏，否则下一个按屏动作又会把应用挪回虚拟屏
            displayFallback = true;
            if (recalled != null && recalled != displayLeased) {
                DisplaySessionPool.getInstance().destroyControlled(recalled);
            }
            if (displayLeased != null) releaseDisplayLocked(recalled);
            if (recalled != null) displayAppPackage = movedPackage;
            if (park && movedPackage != null && shouldRestore(restore, movedPackage)) {
                restoreMainComponent(service, restore);
                scheduleRestoreMainComponent(service, restore, movedPackage);
            }
        } else {
            addLog("切换到主屏失败：主屏未确认目标任务");
        }
        return moved;
    }

    // 等目标屏出现可搬移的任务（打开应用后任务创建有延迟），超时返回 -1
    private int waitTopTaskId(IDisplayService service, int displayId, String packageName, long timeoutMs) {
        long deadline = SystemClock.uptimeMillis() + Math.max(0, timeoutMs);
        while (true) {
            int taskId = packageName == null || packageName.isEmpty() ? service.topTaskId(displayId)
                    : TaskDumpParser.topTaskIdOfPackage(readDisplayTasks(service, displayId), displayId, packageName);
            if (taskId > 0) return taskId;
            if (SystemClock.uptimeMillis() >= deadline) return -1;
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return -1;
            }
        }
    }

    // Root 与 Shizuku 的搬移返回值只表示请求结果，最终以目标屏任务栈为准。
    private boolean moveAndConfirm(IDisplayService service, int taskId, int targetDisplay) {
        boolean requested = service.moveTaskToDisplay(taskId, targetDisplay);
        long deadline = SystemClock.uptimeMillis() + (requested ? 1500 : 0);
        do {
            if (TaskDumpParser.containsTask(readDisplayTasks(service, targetDisplay), targetDisplay, taskId)) {
                return true;
            }
            if (SystemClock.uptimeMillis() >= deadline || isStopped()) break;
            try {
                Thread.sleep(150);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
        } while (true);
        return false;
    }

    // 读当前任务栈，不用特权通道的栈顶缓存确认搬移结果。
    private static String readDisplayTasks(IDisplayService service, int displayId) {
        CmdResult dump = service.runCommandOnDisplay(displayId, "dumpsys activity activities");
        return dump == null || !dump.getResult() ? null : dump.getOutput();
    }

    // 搬走之前主屏的 topResumedActivity：优先恢复它，而不是按最近任务列表猜
    private String mainTopComponent(IDisplayService service) {
        try {
            CmdResult dump = service.runCommandOnDisplay(Display.DEFAULT_DISPLAY, "dumpsys activity activities");
            String output = dump == null || !dump.getResult() ? null : dump.getOutput();
            return output == null ? null : TaskDumpParser.topResumedComponent(output, Display.DEFAULT_DISPLAY);
        } catch (Throwable e) {
            AppLog.e("虚拟屏", "读取主屏前台组件失败", e);
            return null;
        }
    }

    // 只恢复「用户原来的、非系统桌面/设置」的组件；组件格式来自 dumpsys，仍做一次白名单校验
    private boolean shouldRestore(String component, String movedPackage) {
        if (component == null || component.isEmpty()) return false;
        int split = component.indexOf('/');
        if (split <= 0) return false;
        String pkg = component.substring(0, split);
        if (movedPackage != null && pkg.equals(movedPackage)) return false;
        if ("com.miui.home".equals(pkg) || "com.android.systemui".equals(pkg)
                || "com.android.settings".equals(pkg) || pkg.contains("launcher")) return false;
        return component.matches("[A-Za-z0-9_.$]+/[A-Za-z0-9_.$]+");
    }

    private void restoreMainComponent(IDisplayService service, String component) {
        if (!shouldRestore(component, null)) return;
        // 锁屏时恢复前台没有意义，也可能把用户 App 拉到锁屏后面；等用户解锁后再说
        if (isKeyguardLocked()) return;
        try {
            CmdResult result = service.runCommand("am start -n " + component);
            if (result != null && result.getResult()) {
                addLog("已恢复原前台应用 " + component);
            } else {
                addLog("恢复原前台应用失败 " + component);
            }
        } catch (Throwable e) {
            AppLog.e("虚拟屏", "恢复原前台应用失败", e);
        }
    }

    // 拆屏会触发焦点重算；延迟补一次恢复，覆盖「刚 park 完又被顶回前台」的竞态
    private void scheduleRestoreMainComponent(IDisplayService service, String component, String movedPackage) {
        ThreadUtil.execute(() -> {
            try {
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            String foreground = mainTopComponent(service);
            if (foreground != null && foreground.startsWith(movedPackage + "/")) {
                restoreMainComponent(service, component);
            }
        });
    }

    // 把主屏上的目标应用挪到虚拟屏（D2 切屏 / F1 应用流转）：必要时临时租一块屏
    public boolean moveAppToVirtualDisplay(String packageName) {
        TaskRunnable rootRunnable = getRoot();
        if (rootRunnable != this) return rootRunnable.moveAppToVirtualDisplay(packageName);
        String target = packageName == null || packageName.isEmpty() ? displayAppPackage : packageName;
        if (target == null || target.isEmpty()) {
            addLog("切到虚拟屏失败：没有指定应用包名");
            return false;
        }
        IDisplayService service = DisplayCapability.displayService();
        if (service == null) {
            recordDisplayFailure(DisplayFailureReason.NO_CHANNEL, "需要 Root 或 Shizuku 特权通道");
            return false;
        }
        synchronized (displayLock) {
            try {
                int taskId = TaskDumpParser.topTaskIdOfPackage(
                        readDisplayTasks(service, Display.DEFAULT_DISPLAY), Display.DEFAULT_DISPLAY, target);
                if (taskId <= 0) {
                    addLog("切到虚拟屏失败：主屏找不到 " + target + " 的任务");
                    return false;
                }
                if (!transitionToVirtualDisplay(resolveKeepAlivePolicy(),
                        candidateId -> moveAndConfirm(service, taskId, candidateId))) return false;
                trackDisplayApp(target, taskId);
                addLog("已把 " + target + " 从主屏挪到虚拟屏");
                return true;
            } catch (Throwable e) {
                AppLog.e("虚拟屏", "切到虚拟屏失败", e);
                return false;
            }
        }
    }

    // 把主屏上误启动的目标应用挪回虚拟屏（D1「自动挪回」/D2）：只动目标包，别把桌面挪走
    public boolean moveAppToDisplay() {
        synchronized (displayLock) {
            DisplaySession session = getDisplaySessionLocked();
            if (session == null || !session.isUsable()) return false;
            return moveAppToVirtualDisplay(displayAppPackage);
        }
    }

    // 只在租约生效后绑定本次确认过的系统任务。
    public void trackDisplayApp(String packageName, int taskId) {
        TaskRunnable rootRunnable = getRoot();
        if (rootRunnable != this) {
            rootRunnable.trackDisplayApp(packageName, taskId);
            return;
        }
        displayAppPackage = packageName;
        displayAppTaskId = taskId;
        if (displayId > 0) {
            DisplaySession.onAppWindow(displayId, packageName);
            MainScreenWatch.attach(this, packageName, taskId, displayId);
        }
    }

    public boolean ownsDisplayTask(String name, int taskId, int screen) {
        return !isFinished() && !isStopped() && screen > 0 && displayId == screen
                && taskId == displayAppTaskId && name.equals(displayAppPackage)
                && displayEpoch == DisplayBootstrap.epoch();
    }

    // 已在接管器中读取最新任务栈，此处仅允许原会话提交该任务的搬移。
    public boolean reclaimDisplayTask(IDisplayService service, String name, int taskId, int screen) {
        synchronized (displayLock) {
            DisplaySession session = getDisplaySessionLocked();
            return session != null && session.isUsable() && mainTakeoverPaused && taskId > 0
                    && ownsDisplayTask(name, taskId, screen) && service.moveTaskToDisplay(taskId, screen);
        }
    }

    // 预览悬浮窗取当前虚拟屏的一帧（调用方已持有消费者引用）
    public DisplaySession.FrameSnapshot getPreviewFrame() {
        DisplaySession session = getDisplaySession();
        return session == null ? null : session.awaitFrame(0);
    }

    public void setDisplayAppPackage(String packageName) {
        this.displayAppPackage = packageName;
    }

    public String getDisplayAppPackage() {
        return displayAppPackage;
    }

    public boolean isMainTakeoverPaused() {
        return mainTakeoverPaused;
    }

    public void setMainTakeoverPaused(boolean paused) {
        synchronized (this) {
            if (mainTakeoverPaused == paused || (paused && interrupt)) return;
            mainTakeoverPaused = paused;
            notifyAll();
            if (forcePaused) return;
        }
        notifyPauseChanged(paused);
    }

    // 显示路由 --------------------------------------------------------------------- end

    public void addListener(ITaskListener listener) {
        if (listener == null) return;
        listeners.add(listener);
        // 已经收尾的运行不会再有回调：立即补一次，避免登记方（句柄、角标、分支名额）永远等不到结束
        if (finished.get() && listeners.remove(listener)) {
            try {
                listener.onFinish(this);
            } catch (Throwable e) {
                AppLog.e("线程", "onFinish 回调异常", e);
            }
        }
    }

    public void removeListener(ITaskListener listener) {
        listeners.remove(listener);
    }

    // 监听器可以在运行中挂载，下一批按单步调度。
    public boolean hasListeners() {
        return !listeners.isEmpty();
    }

    public void addExecuteProgress(Action action) {
        progress++;
        // 重复执行只递增已有计数，超过步数上限才生成排序诊断。
        execCounts.computeIfAbsent(action.getId(), key -> new AtomicInteger()).incrementAndGet();
        if (progress > MAX_STEPS) {
            android.util.Log.e("BlueprintPerf", "run " + runId + " 超过步数上限 " + MAX_STEPS
                    + "，疑似执行链成环，强制停止。top=" + topRepeats(5));
            stop();
            return;
        }
        if (!listeners.isEmpty()) {
            for (ITaskListener listener : listeners) listener.onExecute(this, action, progress);
        }

        StartAction startAction = executionStart == null ? getStartAction() : executionStart;
        if (startAction == null || startAction.stop(this)) stop();
        else checkStatus();
    }

    public void addCalculateProgress(Action action) {
        if (!listeners.isEmpty()) {
            for (ITaskListener listener : listeners) listener.onCalculate(this, action);
        }
        checkStatus();
    }

    public void addLog(String log) {
        addLog(new LogInfo(new NormalLog(log)), 0);
    }

    // 入栈即公开起始快照，计算结果和普通消息直接追加，出栈只更新原节点。
    public synchronized void addLog(LogInfo logInfo, int stackOption) {
        if (stackOption == -1) {
            finishLog(logInfo);
            return;
        }
        LogInfo parent = logStack.isEmpty() ? branchLog : logStack.peek();
        TaskRunnable owner = getRoot();
        LogSaver.getInstance().append(owner.task.getId(), logInfo, parent, stackOption == 1);
        if (stackOption == 1) logStack.push(logInfo);
        owner.logged = true;
    }

    // 异常退出、停止任务和离开子任务时也要移除执行中标记。
    private synchronized void finishLog(LogInfo result) {
        if (logStack.isEmpty()) return;
        LogInfo info = logStack.pop();
        if (result != null) info.syncLog(result.getLogObject());
        LogSaver.getInstance().finish(getRoot().task.getId(), info);
    }

    public void addDebugLog(Action action, int stackOption) {
        if (action instanceof InnerStartAction) return;
        if (!debug) return;
        if (!fastDetail()) {
            addLog(new LogInfo(new ActionLog(progress + 1, getTask(), action, stackOption != 0)), stackOption);
            return;
        }
        if (stackOption == -1) {
            finishAction(action);
        } else {
            ActionLog snapshot = new ActionLog(progress + 1, getTask(), action, stackOption != 0);
            addLog(new LogInfo(snapshot, true), stackOption);
        }
    }

    private boolean rustLogSource;

    // 运行入口确认引擎之后标明来源，分支继承所属根任务的开关。
    public void setRustLogSource(boolean rust) {
        rustLogSource = rust;
    }

    private boolean fastDetail() {
        return getRoot().rustLogSource ? LogSaver.FAST_RUST_DETAIL_LOG : LogSaver.FAST_DETAIL_LOG;
    }

    // 结束事件只更新入栈时的值，无需再分配一次节点和 UUID。
    private synchronized void finishAction(Action action) {
        if (logStack.isEmpty()) return;
        LogInfo info = logStack.pop();
        try {
            if (info.getLogObject() instanceof ActionLog log) log.finishValues(getTask(), action);
        } finally {
            LogSaver.getInstance().finish(getRoot().task.getId(), info);
        }
    }

    // 继承本次运行的开关，主流程继续后仍以原卡片为父节点。
    void prepareBranchLog(TaskRunnable parent) {
        if (!(startAction instanceof InnerStartAction inner)) return;
        debug = parent.debug;
        if (!debug || parent.logStack.isEmpty()) return;
        LogInfo owner = parent.logStack.peek();
        if (!(owner.getLogObject() instanceof ActionLog action)) return;
        String tag = inner.getBranchTag();
        if (tag == null) tag = MainApplication.getInstance().getString(R.string.log_async_branch);
        branchLog = new LogInfo(new ActionLog(action, tag));
        LogSaver.getInstance().append(getRoot().task.getId(), branchLog, owner, true);
    }

    // 正常结束、排队取消及提交失败共用收尾逻辑。
    void finishBranchLog() {
        if (branchLog != null) LogSaver.getInstance().finish(getRoot().task.getId(), branchLog);
    }

    public int getProgress() {
        return progress;
    }

    // 是否已被 stop() 停止：与「正常跑完」区分（正常跑完的 interrupt 也是 true，只有 stopSignal 能区分）
    public boolean isStopped() {
        return stopSignal.isDone();
    }

    public void stop() {
        boolean needFinish;
        boolean wasPaused;
        synchronized (this) {
            interrupt = true;
            wasPaused = forcePaused || mainTakeoverPaused || pauseTime >= 0;
            mainTakeoverPaused = false;
            forcePaused = false;
            pauseTime = -1;
            notifyAll();
            Future<?> f = future;
            // cancel 对「排队中」和「已在跑」都返回 true，只有还没开始时 run() 不会执行，
            // 必须在这里补一次收尾，否则 onFinish 永远不来（并行 latch、异步句柄都会残留）；
            // 已在跑的任务走 run() 的 finally，不能提前触发 onFinish
            needFinish = f != null && f.cancel(true) && !started;
            taskContextStack.forEach(taskContext -> taskContext.setInterrupt(true));
        }
        stopSignal.complete(null);
        if (wasPaused) notifyPauseChanged(false);
        if (needFinish) finishOnce();
        // 根运行被停止后给分支一点宽限，仍未收尾的记一条日志，便于定位死循环分支
        if (isRoot()) scheduleStopReport();
    }

    private boolean isRoot() {
        return root == null || root == this;
    }

    private void scheduleStopReport() {
        if (!stopReportScheduled.compareAndSet(false, true)) return;
        ThreadUtil.execute(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            int branches = BranchLimiter.used(getRoot());
            if (branches > 0) {
                AppLog.e("任务", "强制放弃 " + branches + " 个分支（停止 200ms 后仍未收尾）");
            }
        });
    }

    public void stopCurrent() {
        taskContextStack.peek().setInterrupt(true);
    }

    public boolean isInterrupt() {
        return interrupt;
    }

    public boolean isCurrentInterrupt() {
        if (interrupt) return true;
        if (taskContextStack.isEmpty()) return false;
        return taskContextStack.peek().isInterrupt();
    }

    private synchronized void checkStatus() {
        while ((pauseTime >= 0 || isForcePaused()) && !interrupt) {
            try {
                if (isForcePaused()) {
                    wait();
                } else {
                    long currentPauseTime = pauseTime;
                    wait(currentPauseTime);
                    if (pauseTime == currentPauseTime) {
                        pauseTime = -1;
                    }
                }
            } catch (InterruptedException e) {
                AppLog.e(e);
            }
        }
    }

    public void sleep(long time) {
        if (time <= 0) return;
        long remainTime = time;
        long sleepTime = Math.min(remainTime, 100);
        // 直接运行时可能没有可取消的 Future，停止信号仍须在一个等待分片内生效。
        while (!interrupt && sleepTime > 0) {
            try {
                Thread.sleep(sleepTime);
                remainTime = remainTime - 100;
                sleepTime = Math.min(remainTime, 100);
                checkStatus();
            } catch (InterruptedException e) {
                stop();
                break;
            }
        }
    }

    public void await() {
        await(0);
    }

    public synchronized void await(long ms) {
        long currPauseTime = pauseTime;
        pauseTime = ms;

        if (currPauseTime > 0) {
            // 当前正处于短暂停状态，则跳过当前暂停，执行新的暂停
            notifyAll();
        } else if (currPauseTime < 0) {
            // 处于正常状态，则暂停并等待
            checkStatus();
        }
    }

    public synchronized void resume() {
        pauseTime = -1;
        notifyAll();
    }

    // 其他线程告诉当前任务要暂停了
    public void forcePause() {
        synchronized (this) {
            if (forcePaused || interrupt) return;
            forcePaused = true;
            // 等锁的线程可能已通过 while 判断进入 wait，这里补一次唤醒
            notifyAll();
        }
        if (!mainTakeoverPaused) notifyPauseChanged(true);
    }

    // 其他线程告诉当前任务要继续了
    public void forceResume() {
        synchronized (this) {
            if (!forcePaused) return;
            forcePaused = false;
            notifyAll();
        }
        if (!mainTakeoverPaused) notifyPauseChanged(false);
    }

    // 通知监听方暂停状态变化：放在锁外回调，避免监听方再操作别的运行时互相等锁
    private void notifyPauseChanged(boolean paused) {
        for (ITaskListener listener : new ArrayList<>(listeners)) {
            if (listener == null) continue;
            try {
                listener.onPauseChanged(this, paused);
            } catch (Throwable e) {
                AppLog.e("线程", "onPauseChanged 回调异常", e);
            }
        }
    }

    // 完成信号：等待异步分支结束时用，未结束前不返回
    public CompletableFuture<Void> getDone() {
        return done;
    }

    // 停止信号：任务被 stop() 时立即完成，等待方据此提前退出
    public CompletableFuture<Void> getStopSignal() {
        return stopSignal;
    }

    // 「完成或停止」二选一的等待信号：缓存在运行上，等待方不用每次新建依赖节点
    @SuppressWarnings("unchecked")
    public CompletableFuture<Void> getDoneOrStopped() {
        if (doneOrStopped == null) {
            synchronized (this) {
                if (doneOrStopped == null) {
                    doneOrStopped = (CompletableFuture<Void>) (CompletableFuture<?>) CompletableFuture.anyOf(done, stopSignal);
                }
            }
        }
        return doneOrStopped;
    }

    public boolean isForcePaused() {
        return forcePaused || mainTakeoverPaused;
    }

    public boolean isFinished() {
        return finished.get();
    }

    public TaskRunnable getRoot() {
        return root == null ? this : root;
    }

    public void setRoot(TaskRunnable root) {
        this.root = root;
    }

    public boolean isDebug() {
        return debug;
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    public void setFuture(Future<?> future) {
        this.future = future;
        if (future == null || !interrupt) return;
        // 极端时序：提交后还没登记 future 就被 stop()，当时取消不掉；这里补一次取消与收尾
        if (future.cancel(true) && !started) finishOnce();
    }

    private static class TaskContext {
        private final RuntimeBindings bindings = new RuntimeBindings();
        private final Task task;
        private final Action startAction;

        private boolean interrupt = false;

        public TaskContext(Task task, Action startAction) {
            this.task = task;
            this.startAction = startAction;
        }

        public void setInterrupt(boolean interrupt) {
            this.interrupt = interrupt;
        }

        public boolean isInterrupt() {
            return interrupt;
        }

        public Task getTask() {
            return task;
        }

        public Action getStartAction() {
            return startAction;
        }
    }
}
