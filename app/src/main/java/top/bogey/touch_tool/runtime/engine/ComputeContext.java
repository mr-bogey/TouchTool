package top.bogey.touch_tool.runtime.engine;

import java.util.ArrayList;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.number.NumberAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.number.NumberDivAction;
import top.bogey.touch_tool.bean.action.number.NumberModAction;
import top.bogey.touch_tool.bean.action.number.NumberMulAction;
import top.bogey.touch_tool.bean.action.number.NumberSubAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.bean.task.VariableChangeBus;
import top.bogey.touch_tool.runtime.nativecore.RustVm;
import top.bogey.touch_tool.service.TaskRunnable;

/** 单层闭合数值循环。仅接受无调试、无监听器的独立任务，复杂分支和持久化由 Java 处理。 */
final class ComputeContext {
    private final TaskRunnable run;
    private final Task task;
    private final ForLoopAction loop;
    private final NotificationText text = new NotificationText();
    private final PinInteger current;
    private Write[] writes;
    private VariableChangeBus.Publisher[] publishers;

    // 只缓存当前工作副本的引用，值始终从本步轨迹或变量读取。多连接保留逐次解析及诊断。
    private record Read(Pin input, Pin output, Action source, Variable variable) {}
    private record Write(int slot, SetVariableAction action, Variable variable, boolean integer,
                         Pin input, Pin output, Action source, Read[] reads) {}

    long steps;
    long ops;
    boolean done;

    private ComputeContext(TaskRunnable run, Task task, ForLoopAction loop) {
        this.run = run;
        this.task = task;
        this.loop = loop;
        this.current = loop.getPins().get(6).getValue(PinInteger.class);
    }

    // 变量动作业务依赖 varId，协议通过针脚 UID 引用变量，编译前必须核实二者一致。
    static ComputeContext inspect(TaskRunnable run, Task task) {
        if (task.getParent() != null || !task.getTasks().isEmpty() || run.isDebug() || run.hasListeners())
            throw new EngineSession.Rejected("循环需要 Java 上下文");
        ForLoopAction loop = null;
        for (Action action : task.getActions()) {
            Class<?> type = action.getClass();
            if (type == ForLoopAction.class) loop = (ForLoopAction) action;
            else if (type == SetVariableAction.class) verify(task, action, ((SetVariableAction) action).getVarId(), 2);
            else if (type == GetVariableAction.class) verify(task, action, ((GetVariableAction) action).getVarId(), 0);
            else if (type != ManualStartAction.class && type != NumberAddAction.class &&
                    type != NumberMulAction.class && type != NumberSubAction.class &&
                    type != NumberDivAction.class && type != NumberModAction.class)
                throw new EngineSession.Rejected("不支持的循环动作 action=" + action.getId());
        }
        if (loop == null) throw new EngineSession.Rejected("无闭合循环");
        return new ComputeContext(run, task, loop);
    }

    private static void verify(Task task, Action action, String id, int slot) {
        if (task.getVariable(id) == null || action.getPinByUid(id) != action.getPins().get(slot))
            throw new EngineSession.Rejected("变量引用不匹配 action=" + action.getId());
    }

    // 每批只取一次轨迹。每一次变量通知都保留，停止后未交付的步骤直接丢弃。
    void commit(DelayContext host, RustVm.Event event, long[] trace) {
        if (trace.length % 4 != 0 || event.steps() != steps + trace.length / 4 ||
                (event.status() != RustVm.END && event.status() != RustVm.YIELD && event.status() != RustVm.STOPPED))
            throw new IllegalStateException("计算轨迹无效");
        ops = event.ops();
        if (writes == null) {
            writes = new Write[task.getActions().size()];
            publishers = new VariableChangeBus.Publisher[task.getVariables().size()];
        }
        for (int i = 0; i < trace.length; i += 4) {
            if (host.interrupted()) return;
            int pc = Math.toIntExact(trace[i]);
            host.current = pc;
            Write write = writes[pc];
            Action action = write == null ? task.getActions().get(pc) : write.action;
            if (action != loop) {
                int next = Math.toIntExact(trace[i + 3]);
                if (current.intValue() != next) current.setValue(next);
            }
            run.addExecuteProgress(action);
            steps++;
            if (action == loop) {
                loop.resetReturnValue(run, loop.getInPin());
                continue;
            }
            int slot = Math.toIntExact(trace[i + 1]);
            if (write == null) write = bind(pc, slot, (SetVariableAction) action);
            if (slot != write.slot) throw new IllegalStateException("变量槽位变化");
            PinObject value = write.integer
                    ? new PinInteger(Math.toIntExact(trace[i + 2]))
                    : new PinDouble(Double.longBitsToDouble(trace[i + 2]));
            if (write.output != null) {
                if (write.reads != null) reflectInputs(write.reads);
                // Java 先发布计算结果和计算进度，再复制给读取方。数值溢出时仅输出保留无穷值。
                if (write.source != loop) write.output.setValue(value);
                run.addCalculateProgress(write.source);
                if (write.source != loop) {
                    try {
                        value = (PinObject) value.copy();
                    } catch (IllegalArgumentException failure) {
                        host.current = task.getActions().indexOf(write.source);
                        host.failurePin = write.output.getId();
                        throw failure;
                    }
                }
                write.input.setValue(value);
            }
            write.variable.setSaveValue(value);
            publishers[slot].send(text.format(value));
        }
        done = event.status() != RustVm.YIELD;
    }

    // 首次交付时才解析该动作的输入。常量和未连线的附加针脚不产生求值事件。
    private Write bind(int pc, int slot, SetVariableAction action) {
        Variable variable = task.getVariables().get(slot);
        if (!action.getVarId().equals(variable.getId())) throw new IllegalStateException("变量槽位无效");
        if (publishers[slot] == null) publishers[slot] = new VariableChangeBus.Publisher(variable.getId());
        Pin input = action.getPins().get(2);
        Pin output = input.isLinked() ? run.resolveLink(input) : null;
        Action source = output == null ? null : task.getAction(output.getOwnerId());
        boolean cacheable = input.getLinks().size() <= 1;
        Read[] reads = null;
        if (source instanceof NumberAction number) {
            ArrayList<Read> operands = new ArrayList<>();
            for (Pin pin : number.getPins()) {
                if (pin.isOut() || !pin.isLinked()) continue;
                if (pin.getLinks().size() > 1) cacheable = false;
                Pin target = run.resolveLink(pin);
                if (target == null) continue;
                Action origin = task.getAction(target.getOwnerId());
                Variable v = origin instanceof GetVariableAction read ? task.getVariable(read.getVarId()) : null;
                operands.add(new Read(pin, target, origin, v));
            }
            reads = operands.toArray(new Read[0]);
        }
        Write write = new Write(slot, action, variable, variable.getValue() instanceof PinInteger,
                input, output, source, reads);
        if (cacheable) writes[pc] = write;
        return write;
    }

    // 在写变量之前同步已求值的输入。只复制本步已读取的局部值，不再次执行公式。
    private void reflectInputs(Read[] reads) {
        for (Read read : reads) {
            if (read.variable != null) read.output.setValue(read.variable.getSaveValue().copy());
            run.addCalculateProgress(read.source);
            read.input.setValue(read.output.getValue().copy());
        }
    }
}
