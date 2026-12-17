package top.bogey.touch_tool.runtime.engine;

import java.util.HashMap;
import java.util.List;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.runtime.adapter.ActionAdapters;
import top.bogey.touch_tool.runtime.adapter.AdapterRequest;
import top.bogey.touch_tool.runtime.adapter.BusinessAction;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;

/** 一次运行独有的业务状态。计划只持有常量，监听器和日志拿到的均为该实例自己的对象。 */
final class DelayContext implements DelayDispatch.Host {
    final Task task;
    private final TaskRunnable run;
    private final List<Action> actions;
    private final ManualStartAction entry;
    int current;
    String failurePin;

    DelayContext(TaskRunnable run, Task task, int start) {
        this.run = run;
        this.task = task;
        actions = task.getActions();
        current = start;
        entry = (ManualStartAction) actions.get(start);
    }

    // 必须在入口、针脚顺序、作用域和每个动作均通过预检之后调用。
    static DelayContext prepare(TaskRunnable run, Task source, DelayGraph graph, boolean isolated) {
        if (!isolated) return new DelayContext(run, source.copy(), graph.start);
        Task task = source.newExecutionShell();
        List<Action> actions = source.getActions();
        for (int i = 0; i < actions.size(); i++) {
            Action action = actions.get(i);
            // 手动入口与系统动作含复杂配置，仅按卡复制，图片等对象不跨 JNI。
            task.addAction(action instanceof DelayAction d ? copyDelay(d) : action.copy());
        }
        return new DelayContext(run, task, graph.start);
    }

    // Pin.sync 复用传入的 links，运行副本必须另外复制，否则改线或删线会写回存档。
    private static DelayAction copyDelay(DelayAction source) {
        DelayAction copy = new DelayAction();
        copy.setId(source.getId());
        copy.setUid(source.getUid());
        copy.setDescription(source.getDescription());
        copy.setLocked(source.isLocked());
        copy.setExpandType(source.getExpandType());
        copy.setPos(source.getPos().x, source.getPos().y);
        for (int i = 0; i < 3; i++) {
            Pin pin = copy.getPins().get(i);
            Pin original = source.getPins().get(i);
            pin.sync(original);
            pin.setOwnerId(copy.getId());
            pin.setLinks(new HashMap<>(original.getLinks()));
        }
        return copy;
    }

    // 启动通知及手动入口的副作用只执行一次。此后即使虚拟机失败也不得回退重跑。
    void begin(BooleanResultCallback callback) {
        run.pushCompiledStack(task, entry);
        callback.onResult(true);
        entry.beginExecution(run, null);
        entry.beforeExecuteNext(run, entry.getExecutePin());
    }

    int budget() { return run.isDebug() || run.hasListeners() ? 1 : 512; }
    // 计算输出复制失败时同时标出源卡和输出针脚，不能只报告接收结果的写变量卡。
    String currentLocation() {
        return actions.get(current).getId() + (failurePin == null ? "" : " pin=" + failurePin);
    }

    @Override public boolean interrupted() {
        if (Thread.currentThread().isInterrupted() && !run.isInterrupt()) run.stop();
        return run.isCurrentInterrupt();
    }

    // 业务在原执行线程同步完成，回调只持有本次请求，出口必须属于当前卡片。
    @Override public boolean request(int index, long step) {
        current = index;
        ExecuteAction action = (ExecuteAction) actions.get(index);
        run.addExecuteProgress(action);
        run.addDebugLog(action, 1);
        action.resetReturnValue(run, action.getInPin());
        // 出口针脚由本任务持有，无需单独回收。
        try (AdapterRequest<Pin> request = new AdapterRequest<>(run.getRunId(), step, ignored -> { })) {
            Pin result = ((BusinessAction) action).perform(run);
            request.complete(run.getRunId(), step, result);
            Pin out = request.take();
            boolean other = out != action.getOutPin();
            if (other && (ActionAdapters.find(action) != ActionAdapters.DISPLAY || out != action.getPins().get(5)))
                throw new IllegalStateException("业务出口无效 action=" + action.getId());
            action.beforeExecuteNext(run, out);
            return other;
        }
    }

    // 固定范围每次仍消费一次随机数；等待、日志和进度沿用 Java 既有时点。
    @Override public void execute(int index, int milliseconds) {
        current = index;
        DelayAction action = (DelayAction) actions.get(index);
        run.addExecuteProgress(action);
        run.addDebugLog(action, 1);
        action.resetReturnValue(run, action.getInPin());
        PinValueArea area = action.getDelay().getValue(PinValueArea.class);
        if (area.getRandomValue() != milliseconds)
            throw new IllegalStateException("延时常量发生变化 action=" + action.getId());
        run.sleep(milliseconds);
        action.beforeExecuteNext(run, action.getOutPin());
    }
}
