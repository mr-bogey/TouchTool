package top.bogey.touch_tool.runtime.engine;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.runtime.adapter.ActionAdapters;

/** 首批顺序计划的 Java 侧业务映射。只保存下标和常量，不持有运行副本。 */
final class DelayGraph {
    final int start;
    private final int[] next;
    private final int[] delay;

    private final int[] requests;
    private final int[] alternate;

    private DelayGraph(int start, int[] next, int[] delay, int[] requests, int[] alternate) {
        this.requests = requests;
        this.alternate = alternate;
        this.start = start;
        this.next = next;
        this.delay = delay;
    }

    // 入口只覆盖手动根任务。所有动作（含不可达动作）都要先检查，禁止执行到中途才选择旧路径。
    static DelayGraph inspect(Task task, String entryId) {
        if (task.getClass() != Task.class || task.getParent() != null || !task.getTasks().isEmpty()
                || !task.getVariables().isEmpty()) throw new EngineSession.Rejected("需要 Java 任务作用域 " + task.getId());
        List<Action> actions = task.getActions();
        int n = actions.size(), start = -1;
        int[] requests = null, alternate = null;
        int first = 0;
        int[] delay = new int[n];
        int[] next = new int[n];
        Map<Pin, Integer> inputs = new IdentityHashMap<>(n);
        for (int i = 0; i < n; i++) {
            Action action = actions.get(i);
            if (task.getAction(action.getId()) != action) throw unsupported("动作索引无效", action, null);
            List<Pin> pins = action.getPins();
            if (action.getClass() == ManualStartAction.class && action.getId().equals(entryId)) {
                Pin output = ((ManualStartAction) action).getExecutePin();
                if (start != -1 || pins.size() != 13 || pins.get(4) != output || !output.isOut()
                        || PinStorage.classify(output.getValue()) != PinStorage.EXECUTE)
                    throw unsupported("手动入口无效", action, output);
                for (Pin pin : pins) {
                    if (pin != output && pin.isLinked()) throw unsupported("入口有数据依赖", action, pin);
                }
                start = i;
            } else if (action.getClass() == DelayAction.class) {
                DelayAction d = (DelayAction) action;
                Pin in = d.getInPin(), out = d.getOutPin(), value = d.getDelay();
                if (pins.size() != 3 || pins.get(0) != in || pins.get(1) != out || pins.get(2) != value
                        || in.isOut() || !out.isOut() || value.isOut()
                        || PinStorage.classify(in.getValue()) != PinStorage.EXECUTE
                        || PinStorage.classify(out.getValue()) != PinStorage.EXECUTE)
                    throw unsupported("延时针脚结构无效", action, in);
                if (value.isLinked() || PinStorage.classify(value.getValue()) != PinStorage.RANGE)
                    throw unsupported("延时依赖运行值", action, value);
                long range = value.getValue(PinValueArea.class).packedEndpoints();
                if ((int) range != (int) (range >> 32)) throw unsupported("随机延时", action, value);
                delay[i] = (int) range;
                inputs.put(in, i);
            } else {
                ActionAdapters adapter = ActionAdapters.find(action);
                if (adapter == null || !(action instanceof ExecuteAction operation))
                    throw unsupported("需要 Java 业务", action, null);
                Pin bad = adapter.invalidPin(operation);
                if (bad != null) throw unsupported("系统动作针脚需 Java", action, bad);
                if (operation.getInPin().isOut() || !operation.getOutPin().isOut()
                        || PinStorage.classify(operation.getInPin().getValue()) != PinStorage.EXECUTE
                        || PinStorage.classify(operation.getOutPin().getValue()) != PinStorage.EXECUTE)
                    throw unsupported("系统动作执行口异常", action, operation.getInPin());
                if (requests == null) {
                    requests = new int[n];
                    alternate = new int[n];
                }
                requests[i] = first + 1;
                inputs.put(operation.getInPin(), i);
            }
            first += pins.size();
            for (Pin pin : pins) {
                if (!action.getId().equals(pin.getOwnerId()) || pin.isDynamic())
                    throw unsupported("针脚归属或顺序无效", action, pin);
            }
        }
        if (start < 0) throw new EngineSession.Rejected("未找到手动入口 " + entryId);
        for (int i = 0; i < n; i++) {
            Action action = actions.get(i);
            Pin out = i == start ? ((ManualStartAction) action).getExecutePin() : ((ExecuteAction) action).getOutPin();
            next[i] = destination(task, action, out, inputs);
            if (requests != null && requests[i] > 0 && ActionAdapters.find(action) == ActionAdapters.DISPLAY)
                alternate[i] = destination(task, action, action.getPins().get(5), inputs);
        }
        return new DelayGraph(start, next, delay, requests, alternate);
    }

    private static int destination(Task task, Action action, Pin out, Map<Pin, Integer> inputs) {
        Pin target = firstTarget(task, out);
        if (target == null) return -1;
        Integer index = inputs.get(target);
        if (index == null) throw unsupported("出口未连至执行输入", action, out);
        return index;
    }

    // 只读预检不写日志，避免无效任务回到 Java 后重复产生多连接告警。
    private static Pin firstTarget(Task task, Pin pin) {
        Pin first = null;
        for (Map.Entry<String, String> link : pin.getLinks().entrySet()) {
            Action action = task.getAction(link.getValue());
            Pin candidate = action == null ? null : action.getPinById(link.getKey());
            if (candidate != null && (first == null || candidate.getId().compareTo(first.getId()) < 0))
                first = candidate;
        }
        return first;
    }

    // 保留业务标识供调试定位，禁止把针脚值带进错误信息。
    private static IllegalArgumentException unsupported(String reason, Action action, Pin pin) {
        return new EngineSession.Rejected(reason + " action=" + action.getId() + " " + action.getType()
                + (pin == null ? "" : " pin=" + pin.getId()));
    }

    boolean adapters() { return requests != null; }

    DelayDispatch bind(DelayDispatch.Host host) {
        return new DelayDispatch(next, delay, start, host, requests, alternate);
    }

    long retainedBytes() { return 128L + (adapters() ? 16L : 8L) * next.length; }
}
