package top.bogey.touch_tool.bean.action.logic;

import com.google.gson.JsonObject;

import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.DynamicPinsAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.InnerStartAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinAdd;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.special_pin.AlwaysShowPin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.thread.BranchMonitor;

public class ParallelExecuteAction extends ExecuteAction implements DynamicPinsAction {
    private final static Pin morePin = new Pin(new PinExecute(), R.string.pin_execute, true);

    private final transient Pin countPin = new Pin(new PinInteger(1), R.string.parallel_action_count);
    private final transient Pin timeoutPin = new Pin(new PinInteger(5000), R.string.parallel_action_timeout);

    private final transient Pin addPin = new AlwaysShowPin(new PinAdd(morePin), R.string.pin_add_execute, true);
    private final transient Pin resultPin = new Pin(new PinBoolean(), R.string.pin_boolean_result, true);
    private final transient Pin completePin = new Pin(new PinExecute(), R.string.random_action_complete, true);


    public ParallelExecuteAction() {
        super(ActionType.PARALLEL_LOGIC);
        Pin secondPin = new Pin(new PinExecute(), R.string.pin_execute, true, true);
        addPins(countPin, timeoutPin, secondPin, addPin, resultPin, completePin);
    }

    public ParallelExecuteAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(countPin, timeoutPin);
        reAddPins(morePin);
        reAddPins(addPin, resultPin, completePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        executeNext(runnable, perform(runnable, InnerStartAction::new));
    }

    // 复用线程池、等待、超时和日志收尾。分支入口可携带所属控制帧的票据。
    public Pin perform(TaskRunnable runnable, BiFunction<Pin, String, InnerStartAction> entry) {
        PinNumber<?> count = getPinValue(runnable, countPin);
        PinNumber<?> timeout = getPinValue(runnable, timeoutPin);

        MainAccessibilityService service = MainApplication.getInstance().getService();

        List<Pin> validPins = new ArrayList<>();
        for (Pin dynamicPin : runnable.inputPins(this)) {
            if (!dynamicPin.isLinked()) continue;
            validPins.add(dynamicPin);
        }

        int total = validPins.size();
        // 完成数按 1 起步：0 或负数按 1 处理
        int need = Math.max(1, count.intValue());
        CountDownLatch latch = new CountDownLatch(total);
        // 分支结束时会在自己的线程里遍历这个列表，而主线程可能还在往里加，必须用并发容器
        List<TaskRunnable> runnableList = new CopyOnWriteArrayList<>();
        AtomicInteger doneCount = new AtomicInteger();
        AtomicInteger rejectedCount = new AtomicInteger();
        AtomicBoolean completed = new AtomicBoolean(false);

        Task currTask = runnable.getTask();
        // 超时从提交起算，提交本身花的时间（线程池满时会排队）单独记下来，便于判断「超时被排队吃掉」
        long startTime = SystemClock.uptimeMillis();
        long timeoutMs = timeout.intValue();

        int branchIndex = 0;
        for (Pin dynamicPin : validPins) {
            String name = MainApplication.getInstance().getString(R.string.log_branch_number, ++branchIndex);
            // 先记运行态再 runTask：分支可能瞬间就跑完，晚记会把「已结束」又加回来
            BranchMonitor.addRunning(getId());
            TaskRunnable taskRunnable = service == null ? null : service.runTask(currTask, entry.apply(dynamicPin, name), new ITaskListener() {
                @Override
                public void onExecute(TaskRunnable run, Action action, int progress) {
                    if (runnable.isCurrentInterrupt()) run.stop();
                }

                @Override
                public void onFinish(TaskRunnable run) {
                    BranchMonitor.removeRunning(getId());
                    // 停止也会触发 onFinish。只有在期限内正常结束的分支才能达成完成数。
                    boolean inTime = timeoutMs <= 0 || SystemClock.uptimeMillis() - startTime < timeoutMs;
                    if (!run.isStopped() && inTime) doneCount.incrementAndGet();
                    latch.countDown();
                    // 达成完成数后停止其余分支，日志由分支运行独立收尾。
                    if (doneCount.get() >= need && completed.compareAndSet(false, true)) {
                        stopBranches(runnableList);
                    }
                }
            }, runnable);
            if (taskRunnable == null) {
                // 未启动也要推进计数，否则每次运行都要等满超时；也不能把 null 塞进列表
                BranchMonitor.removeRunning(getId());
                rejectedCount.incrementAndGet();
                latch.countDown();
            } else {
                runnableList.add(taskRunnable);
            }
        }
        if (rejectedCount.get() > 0) {
            AppLog.e("并行执行", "分支未启动 " + rejectedCount.get() + " 个（线程池已满或服务不可用）");
        }
        long submitCost = SystemClock.uptimeMillis() - startTime;
        // 提交期间就达成完成数时，早停只覆盖了当时已经在列表里的分支；循环结束后补一次，
        // 否则后提交的分支会继续跑，主流程要等满超时（超时设为 0 时一直等）
        boolean earlyStopped = doneCount.get() >= need;
        if (earlyStopped) stopBranches(runnableList);

        boolean timedOut = false;
        boolean interrupted = false;
        try {
            if (timeoutMs <= 0) {
                // 超时 <= 0 表示一直等；分支停止是协作式的，卡在不响应中断的动作里只能靠停止任务收场
                latch.await();
            } else {
                // 超时从提交起算，提交本身花掉的时间要从等待窗口里扣掉
                long remain = timeoutMs - (SystemClock.uptimeMillis() - startTime);
                timedOut = !latch.await(Math.max(0, remain), TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) {
            interrupted = true;
            AppLog.e(e);
            Thread.currentThread().interrupt();
        }

        // 超时、提前完成或任务被停止时，仍在跑的分支必须收掉，
        // 否则任务结束后它们还在点屏、写日志，日志树里还会迟到冒出新条目
        int stoppedCount = stopBranches(runnableList);
        if (stoppedCount > 0) {
            // 分支里的 sleep 是 100ms 切片，给一点宽限让它自己收尾，日志节点才能挂到并行节点下
            try {
                latch.await(200, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            AppLog.e("并行执行", "停止仍在运行的分支 " + stoppedCount + " 个");
        }

        // 只有完成数达成才算成功；超时和任务停止都算未达成
        boolean stopped = interrupted || runnable.isCurrentInterrupt();
        resultPin.getValue(PinBoolean.class).setValue(!stopped && !timedOut && doneCount.get() >= need);

        String outcome;
        if (stopped) outcome = "任务停止";
        else if (timedOut) outcome = "超时";
        else if (doneCount.get() >= need) outcome = "达成完成数";
        else outcome = "分支全部结束";
        AppLog.d("并行执行", "分支 启动 " + runnableList.size() + "/" + total
                + "，完成 " + doneCount.get()
                + "，未启动 " + rejectedCount.get()
                + "，停止 " + stoppedCount
                + "，结果 " + outcome
                + "，提交 " + submitCost + "ms，总用时 " + (SystemClock.uptimeMillis() - startTime) + "ms");
        return completePin;
    }

    // 停掉还没结束的分支，返回实际停止的数量
    private int stopBranches(List<TaskRunnable> runnableList) {
        int count = 0;
        for (TaskRunnable taskRunnable : runnableList) {
            if (taskRunnable == null || taskRunnable.isInterrupt()) continue;
            taskRunnable.stop();
            count++;
        }
        return count;
    }

    @Override
    public List<Pin> getDynamicPins() {
        List<Pin> pins = new ArrayList<>();
        pins.add(outPin);
        boolean start = false;
        for (Pin pin : getPins()) {
            if (pin == addPin) start = false;
            if (start) pins.add(pin);
            if (pin == timeoutPin) start = true;
        }
        return pins;
    }
}
