package top.bogey.touch_tool.runtime.adapter;

import java.util.ArrayDeque;
import java.util.Map;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.logic.SequenceExecuteAction;
import top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.InnerStartAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.action.task.CustomEndAction;
import top.bogey.touch_tool.bean.action.task.CustomStartAction;
import top.bogey.touch_tool.bean.action.task.ExecuteTaskAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.runtime.nativecore.RustCapabilities;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.runtime.nativecore.RustError;
import top.bogey.touch_tool.runtime.nativecore.RustFrames;
import top.bogey.touch_tool.runtime.nativecore.RustHandle;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;

/** Java 保存参数、工作副本和日志层级，Rust 保留 PC、父帧、出口表及每个分支的请求编号。 */
public final class TaskFrames implements AutoCloseable {
    public static final class Branch {
        private final FramePlan graph;
        private final RustHandle parent;
        private final long ticket;
        private final int edge;

        private Branch(FramePlan graph, RustHandle parent, long ticket, int edge) {
            this.graph = graph;
            this.parent = parent;
            this.ticket = ticket;
            this.edge = edge;
        }
    }

    private final FramePlan graph;
    private final Task root;
    private final TaskRunnable run;
    private final StartAction start;
    private final ArrayDeque<ExecuteTaskAction> callers = new ArrayDeque<>();
    private RustHandle handle;
    private boolean entered;
    private long steps, ops;
    private int from, to, step;

    private TaskFrames(FramePlan graph, Task root, TaskRunnable run, StartAction start) {
        this.graph = graph;
        this.root = root;
        this.run = run;
        this.start = start;
    }

    // 仅带所属并行请求的分支共享调用者工作副本。排队被取消时不会创建子句柄。
    public static TaskFrames prepare(Task task, TaskRunnable run, StartAction entry) {
        if (entry instanceof InnerStartAction inner && inner.getBranch() != null) {
            Branch branch = inner.getBranch();
            TaskFrames frames = new TaskFrames(branch.graph, task, run, inner);
            try {
                frames.handle = RustFrames.fork(branch.parent, branch.ticket, branch.edge);
            } catch (RustError failure) {
                // 过期或重复领取均只能停止该分支，不能换用 Java 再跑一遍。
                if (failure.code() != RustError.STALE) throw failure;
            }
            return frames;
        }
        if (!(entry instanceof ManualStartAction) || run.getRoot() != run || task.getParent() != null
                || run.getProgress() != 0 || !RustCore.capabilities().supports(RustCapabilities.FRAMES | RustCapabilities.CONTROL)) return null;
        int loops = 0;
        boolean needsFrames = false;
        for (Action action : task.getActions()) {
            if (action instanceof ExecuteTaskAction || action instanceof ParallelExecuteAction
                    || action instanceof SequenceExecuteAction || action instanceof IfConditionAction
                    || action instanceof ForLoopAction loop && (++loops > 1 || loop.getPins().get(2).isLinked()
                    || loop.getPins().get(7).isLinked())) {
                needsFrames = true;
                break;
            }
        }
        if (!needsFrames) return null;
        FramePlan.checkTree(task);
        Task copy;
        if (task.getTasks().isEmpty()) {
            copy = task.newExecutionShell();
            task.getVariables().forEach(v -> copy.addVariable(v.copy()));
            task.getActions().forEach(action -> copy.addAction(action.copy()));
        } else {
            copy = task.copy();
        }
        ManualStartAction start = (ManualStartAction) copy.getAction(entry.getId());
        FramePlan graph = new FramePlan();
        TaskFrames frames = new TaskFrames(graph, copy, run, start);
        frames.handle = graph.compile(copy, start);
        return frames;
    }

    public long steps() { return steps; }
    public long ops() { return ops; }

    public void execute(BooleanResultCallback callback) {
        if (entered) throw new IllegalStateException("执行器已启动");
        entered = true;
        if (handle == null) {
            run.stop();
            return;
        }
        run.pushCompiledStack(root, start);
        callback.onResult(true);
        if (start instanceof ManualStartAction manual) {
            manual.beginExecution(run, null);
            manual.beforeExecuteNext(run, manual.getExecutePin());
        }
        int edge = 0;
        long ticket = 0;
        int pc = -1;
        try {
            while (!run.isCurrentInterrupt()) {
                RustFrames.Event event = RustFrames.control(handle, ticket, edge, from, to, step);
                ticket = event.ticket();
                pc = event.pc() < 0 ? event.caller() : event.pc();
                steps = event.steps();
                ops++;
                if (event.depth() != callers.size() + 1) throw new IllegalStateException("任务帧层级不符");
                if (event.kind() == RustFrames.DONE) return;
                edge = event.kind() == RustFrames.LEAVE ? leave(event, null, null) : perform(event);
            }
        } catch (RustError | LinkageError error) {
            // 只记录最后一次已领取的入口，不打印任务正文、针脚内容或用户参数。
            FramePlan.Entry node = pc < 0 ? null : graph.at(pc);
            String position = node == null ? "task=" + root.getId() + " action=" + start.getId()
                    : "task=" + node.task() + " action=" + node.action() + " pin=" + node.input();
            throw new IllegalStateException("module=touch-runtime/frames " + position
                    + " ticket=" + ticket + " steps=" + steps
                    + (error instanceof RustError rust ? " code=" + rust.code() : ""), error);
        } finally {
            while (!callers.isEmpty()) {
                callers.pop();
                run.popStack();
            }
        }
    }

    // 领取一次动作后不回放。父调用的日志和参数等待子任务选定返回出口后再完成。
    private int perform(RustFrames.Event event) {
        FramePlan.Entry node = graph.at(event.pc());
        Task task = run.getTask();
        if (!task.getId().equals(node.task())) throw new IllegalStateException("任务作用域不符");
        Action action = task.getAction(node.action());
        Pin pin = action.getPinById(node.input());
        if (event.kind() == RustFrames.ENTER) {
            CustomStartAction child = (CustomStartAction) action;
            child.beforeExecuteNext(run, child.enter(run, pin));
            return 0;
        }
        // 继续和完成事件不增加业务步。循环的最后一次值留在输出针脚上。
        if (event.kind() == RustFrames.REPEAT) {
            action.getPins().get(6).getValue(PinInteger.class).setValue(event.current());
            return 0;
        }
        if (event.kind() == RustFrames.COMPLETE) {
            action.beforeExecuteNext(run, action.getPins().get(action.getPins().size() - 1));
            return 0;
        }
        run.addExecuteProgress(action);
        run.addDebugLog(action, 1);
        action.resetReturnValue(run, pin);
        switch (event.kind()) {
            case RustFrames.SEQUENCE -> { return 0; }
            case RustFrames.BREAK -> {
                run.addDebugLog(action, -1);
                return 0;
            }
            case RustFrames.LOOP -> {
                PinNumber<?> first = action.getPinValue(run, action.getPins().get(3));
                PinNumber<?> last = action.getPinValue(run, action.getPins().get(4));
                PinNumber<?> stride = action.getPinValue(run, action.getPins().get(5));
                from = first.intValue();
                to = last.intValue();
                step = stride.intValue();
                return 0;
            }
            case RustFrames.CONDITION -> {
                PinBoolean condition = action.getPinValue(run, action.getPins().get(2));
                boolean yes = condition.getValue();
                action.beforeExecuteNext(run, action.getPins().get(yes ? 1 : 3));
                return yes ? 1 : 0;
            }
        }
        if (event.kind() == RustFrames.CALL) {
            ExecuteTaskAction call = (ExecuteTaskAction) action;
            Task template = task.getTask(call.getTaskId());
            Map<String, PinObject> params = call.arguments(run, template);
            Task child = template.copy();
            CustomStartAction begin = (CustomStartAction) child.getActions(CustomStartAction.class).get(0);
            begin.setParams(params);
            run.pushStack(child, begin);
            callers.push(call);
            return 0;
        }
        if (event.kind() == RustFrames.RETURN) {
            return leave(event, pin, ((CustomEndAction) action).results(run));
        }

        Pin output;
        if (event.kind() == RustFrames.PARALLEL) {
            ParallelExecuteAction parallel = (ParallelExecuteAction) action;
            output = parallel.perform(run, (branch, name) -> new InnerStartAction(branch, name,
                    new Branch(graph, handle, event.ticket(), node.edge(branch))));
        } else if (action instanceof DelayAction delay) {
            PinValueArea duration = delay.getPinValue(run, delay.getDelay());
            run.sleep(duration.getRandomValue());
            output = delay.getOutPin();
        } else if (action instanceof SetVariableAction set) {
            set.assign(run);
            output = set.getOutPin();
        } else {
            output = ((BusinessAction) action).perform(run);
        }
        action.beforeExecuteNext(run, output);
        return node.edge(output);
    }

    // 按返回 UID 回到正确出口，缺省结束使用第一个执行出口。不同步修改存档。
    private int leave(RustFrames.Event event, Pin exit, Map<String, PinObject> values) {
        ExecuteTaskAction caller = callers.pop();
        run.popStack();
        caller.setParams(values);
        Pin output = exit == null ? caller.getFirstOutExecutePin() : caller.getPinByUid(exit.getUid());
        caller.beforeExecuteNext(run, output);
        return graph.at(event.caller()).edge(output);
    }

    @Override public void close() {
        if (handle == null) return;
        try {
            RustFrames.cancel(handle);
        } finally {
            handle.close();
            handle = null;
        }
    }
}
