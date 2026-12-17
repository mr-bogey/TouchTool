package top.bogey.touch_tool.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;

// 任务执行注册表（C6）：按 runId 登记运行中的任务（来源、状态、耗时），
// 全部停止入口统一走这里，观察者订阅开始/停止/结束事件（悬浮窗刷新等）
public class TaskExecutionRegistry {
    // 一次任务运行：只存引用与轻量状态，不复制任务数据
    public static class TaskExecution {
        public enum State {RUNNING, STOPPING, FINISHED}

        private final String runId;
        private final String taskId;
        private final String source;
        private final long startTime;
        private final TaskRunnable runnable;
        private volatile State state = State.RUNNING;
        private volatile long endTime = 0;

        public TaskExecution(String runId, String taskId, String source, TaskRunnable runnable) {
            this.runId = runId;
            this.taskId = taskId;
            this.source = source;
            this.startTime = System.currentTimeMillis();
            this.runnable = runnable;
        }

        public String getRunId() {
            return runId;
        }

        public String getTaskId() {
            return taskId;
        }

        public String getSource() {
            return source;
        }

        public long getStartTime() {
            return startTime;
        }

        public TaskRunnable getRunnable() {
            return runnable;
        }

        public State getState() {
            return state;
        }

        public long getEndTime() {
            return endTime;
        }

        // 耗时：结束用 endTime，进行中用当前时间
        public long getElapsedMs() {
            long end = endTime > 0 ? endTime : System.currentTimeMillis();
            return Math.max(end - startTime, 0);
        }
    }

    // 运行中（含停止中）的执行，键 runId
    private static final Map<String, TaskExecution> active = new ConcurrentHashMap<>();
    // 已结束执行的最近日志（runId），调试快照用，上限 20
    private static final ConcurrentLinkedDeque<String> finishedLog = new ConcurrentLinkedDeque<>();
    private static final int FINISHED_LOG_LIMIT = 20;
    private static final Set<ITaskExeObserver> observers = Collections.synchronizedSet(new LinkedHashSet<>());
    // 注册/结束计数，调试用
    private static final AtomicInteger totalStarted = new AtomicInteger(0);
    private static final AtomicInteger totalFinished = new AtomicInteger(0);

    private TaskExecutionRegistry() {
    }

    // 登记一次运行：runId 冲突（理论不存在）时旧项直接结束
    public static void register(TaskRunnable runnable, String source) {
        if (runnable == null) return;
        register(new TaskExecution(runnable.getRunId(), runnable.getStartTask().getId(), source, runnable));
    }

    // 调试/测试入口：直接登记已构造的执行（绕过 TaskRunnable，JVM 单测可用）
    static void register(TaskExecution execution) {
        if (execution == null) return;
        TaskExecution old = active.put(execution.getRunId(), execution);
        if (old != null) notifyFinish(old);
        totalStarted.incrementAndGet();
        notifyStart(execution);
    }

    // 标记停止中：只在 RUNNING 时生效，返回是否发生了状态变化
    public static boolean markStopping(String runId) {
        TaskExecution execution = active.get(runId);
        if (execution == null || execution.state != TaskExecution.State.RUNNING) return false;
        execution.state = TaskExecution.State.STOPPING;
        notifyStop(execution);
        return true;
    }

    // 结束登记：幂等，正常跑完与被停止都走这里；结束后进最近日志
    public static void unregister(String runId) {
        if (runId == null) return;
        TaskExecution execution = active.remove(runId);
        if (execution == null) return;
        execution.state = TaskExecution.State.FINISHED;
        execution.endTime = System.currentTimeMillis();
        finishedLog.addLast(runId);
        while (finishedLog.size() > FINISHED_LOG_LIMIT) finishedLog.removeFirst();
        totalFinished.incrementAndGet();
        notifyFinish(execution);
    }

    public static TaskExecution get(String runId) {
        return runId == null ? null : active.get(runId);
    }

    // 运行中与停止中的执行快照（按开始时间排序）
    public static List<TaskExecution> snapshot() {
        List<TaskExecution> list = new ArrayList<>(active.values());
        list.sort((a, b) -> Long.compare(a.getStartTime(), b.getStartTime()));
        return list;
    }

    public static int activeCount() {
        return active.size();
    }

    // 单任务是否还有活动运行（与 isTaskRunning 一致口径：过滤掉已中断的）
    public static boolean isTaskRunning(String taskId) {
        for (TaskExecution execution : active.values()) {
            TaskRunnable runnable = execution.getRunnable();
            if (runnable == null || runnable.isInterrupt()) continue;
            if (execution.getTaskId().equals(taskId)) return true;
        }
        return false;
    }

    public static void addObserver(ITaskExeObserver observer) {
        if (observer != null) observers.add(observer);
    }

    public static void removeObserver(ITaskExeObserver observer) {
        if (observer != null) observers.remove(observer);
    }

    // 调试快照：活动执行的来源/状态/耗时 + 最近结束的 runId
    public static String debugSnapshot() {
        StringBuilder builder = new StringBuilder();
        builder.append("active=").append(activeCount())
                .append(" started=").append(totalStarted.get())
                .append(" finished=").append(totalFinished.get());
        for (TaskExecution execution : snapshot()) {
            builder.append("\n  ").append(execution.getRunId())
                    .append(" [" ).append(execution.getState()).append("] ")
                    .append(execution.getSource()).append(" ")
                    .append(execution.getElapsedMs()).append("ms");
        }
        builder.append("\nrecent=").append(finishedLog);
        return builder.toString();
    }

    private static void notifyStart(TaskExecution execution) {
        for (ITaskExeObserver observer : safeObservers()) {
            try {
                observer.onStart(execution);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void notifyStop(TaskExecution execution) {
        for (ITaskExeObserver observer : safeObservers()) {
            try {
                observer.onStop(execution);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void notifyFinish(TaskExecution execution) {
        for (ITaskExeObserver observer : safeObservers()) {
            try {
                observer.onFinish(execution);
            } catch (Throwable ignored) {
            }
        }
    }

    private static ITaskExeObserver[] safeObservers() {
        synchronized (observers) {
            return observers.toArray(new ITaskExeObserver[0]);
        }
    }

    // 清空：进程重启/测试用
    public static void clear() {
        active.clear();
        finishedLog.clear();
        observers.clear();
        totalStarted.set(0);
        totalFinished.set(0);
    }
}
