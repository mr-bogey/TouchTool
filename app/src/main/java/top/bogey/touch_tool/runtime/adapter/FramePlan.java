package top.bogey.touch_tool.runtime.adapter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.logic.SequenceExecuteAction;
import top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.task.CustomEndAction;
import top.bogey.touch_tool.bean.action.task.CustomStartAction;
import top.bogey.touch_tool.bean.action.task.ExecuteTaskAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.runtime.engine.EngineSession;
import top.bogey.touch_tool.runtime.nativecore.RustFrames;
import top.bogey.touch_tool.runtime.nativecore.RustHandle;

/** 只收录隔离任务副本内的静态执行出口。运行副本按原 ID 找动作、按 UID 绑定参数及返回针脚。 */
final class FramePlan {
    record Entry(String task, String action, String input, List<String> outputs) {
        int edge(Pin pin) {
            int index = outputs.indexOf(pin.getUid());
            if (index < 0) throw new IllegalStateException("未知执行出口 " + action);
            return index;
        }
    }

    private final List<Entry> entries = new ArrayList<>();

    Entry at(int index) { return entries.get(index); }

    private record Row(Task task, int owner, Action action, Pin pin, int kind, List<Pin> outputs) { }

    // 递归调用、跨存档调用、实时计算调用以及尚未适配的卡片都在任何业务开始前交给 Java。
    static void checkTree(Task root) {
        List<Task> tasks = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        tasks.add(root);
        for (int i = 0; i < tasks.size(); i++) {
            Task task = tasks.get(i);
            if (!ids.add(task.getId())) throw new EngineSession.Rejected("重复任务 ID");
            int depth = 0;
            for (Task p = task; p != null; p = p.getParent())
                if (++depth > 64) throw new EngineSession.Rejected("子任务层级过深");
            tasks.addAll(task.getTasks());
            for (Action action : task.getActions()) {
                if (action instanceof ExecuteTaskAction call) {
                    Task child = task.getTask(call.getTaskId());
                    if (child == null || child.getParent() != task) throw rejected(action);
                }
            }
        }
    }

    // 只处理调用层本身，数据求值继续由现有 Java 针脚与变量作用域处理。
    RustHandle compile(Task root, ManualStartAction entry) {
        List<Row> rows = new ArrayList<>();
        List<Task> tasks = new ArrayList<>();
        tasks.add(root);
        for (int i = 0; i < tasks.size(); i++) {
            Task task = tasks.get(i);
            tasks.addAll(task.getTasks());
            for (Action action : task.getActions()) {
                if (task.getAction(action.getId()) != action) throw rejected(action);
                if (action == entry) continue;
                if (action instanceof ExecuteTaskAction call) {
                    Task child = task.getTask(call.getTaskId());
                    List<Action> begins = child.getActions(CustomStartAction.class);
                    if (begins.size() != 1 || call.isRealTimeMode(task)) throw rejected(action);
                    call.sync(task, child);
                    for (Pin pin : call.getDynamicPins()) {
                        if (!pin.isVertical() || pin.isOut()) continue;
                        Pin enter = begins.get(0).getPinByUid(pin.getUid());
                        if (enter == null || !enter.isVertical() || !enter.isOut()) throw rejected(action);
                        List<Pin> outputs = new ArrayList<>();
                        outputs.add(enter);
                        for (Pin p : call.getDynamicPins()) if (p.isVertical() && p.isOut()) outputs.add(p);
                        if (outputs.size() < 2) throw rejected(action);
                        rows.add(new Row(task, i, action, pin, RustFrames.CALL, outputs));
                    }
                } else if (i > 0 && action instanceof CustomStartAction start) {
                    for (Pin pin : start.getDynamicPins()) if (pin.isVertical() && pin.isOut())
                        rows.add(new Row(task, i, action, pin, RustFrames.ENTER, Collections.singletonList(pin)));
                } else if (i > 0 && action instanceof CustomEndAction end && !end.isRealTimeMode()) {
                    for (Pin pin : end.getDynamicPins()) if (pin.isVertical() && !pin.isOut())
                        rows.add(new Row(task, i, action, pin, RustFrames.RETURN, Collections.emptyList()));
                } else if (action instanceof SequenceExecuteAction sequence) {
                    List<Pin> pins = sequence.getPins();
                    List<Pin> outputs = sequence.getDynamicPins();
                    outputs.add(pins.get(pins.size() - 1));
                    rows.add(new Row(task, i, action, pins.get(0), RustFrames.SEQUENCE, outputs));
                } else if (action instanceof ForLoopAction loop) {
                    List<Pin> pins = loop.getPins();
                    if (pins.size() != 8 || !loop.getOutPin().isLinked()) throw rejected(action);
                    List<Pin> outputs = new ArrayList<>();
                    outputs.add(loop.getOutPin());
                    outputs.add(pins.get(7));
                    rows.add(new Row(task, i, action, loop.getInPin(), RustFrames.LOOP, outputs));
                    rows.add(new Row(task, i, action, pins.get(2), RustFrames.BREAK, Collections.singletonList(loop.getInPin())));
                } else if (action instanceof IfConditionAction condition) {
                    List<Pin> pins = condition.getPins();
                    if (pins.size() != 4) throw rejected(action);
                    List<Pin> outputs = new ArrayList<>();
                    outputs.add(condition.getOutPin());
                    outputs.add(pins.get(3));
                    rows.add(new Row(task, i, action, condition.getInPin(), RustFrames.CONDITION, outputs));
                } else if (action instanceof ParallelExecuteAction parallel) {
                    List<Pin> pins = parallel.getPins();
                    List<Pin> outputs = new ArrayList<>();
                    outputs.add(pins.get(pins.size() - 1));
                    outputs.addAll(parallel.getDynamicPins());
                    rows.add(new Row(task, i, action, parallel.getInPin(), RustFrames.PARALLEL, outputs));
                } else if (action instanceof ExecuteAction execute) {
                    ActionAdapters adapter = ActionAdapters.find(action);
                    if (!(action instanceof DelayAction || action instanceof SetVariableAction
                            || adapter != null && adapter.invalidPin(execute) == null)) throw rejected(action);
                    List<Pin> outputs = new ArrayList<>();
                    for (Pin pin : action.getPins()) if (pin.isOut() && pin.isVertical()) outputs.add(pin);
                    rows.add(new Row(task, i, action, execute.getInPin(), RustFrames.ACTION, outputs));
                } else if (!(action instanceof GetVariableAction)) {
                    // 按需求值仍由 Java 负责，随机与时间不能在编译时预读。
                    switch (action.getType()) {
                        case BOOLEAN_AND, BOOLEAN_NOT, NUMBER_GREATER, NUMBER_RANDOM, GET_CURRENT_TIME,
                             NUMBER_ADD, NUMBER_SUB, NUMBER_MUL, NUMBER_DIV, NUMBER_MOD, NUMBER_TO_INT -> { }
                        default -> throw rejected(action);
                    }
                }
            }
        }

        Map<Pin, Integer> indices = new IdentityHashMap<>();
        int words = 0;
        for (Row row : rows) {
            if (indices.put(row.pin, indices.size()) != null) throw rejected(row.action);
            words = Math.addExact(words, 3 + row.outputs.size());
        }
        long[] table = new long[words];
        int pos = 0;
        for (Row row : rows) {
            table[pos++] = row.owner;
            table[pos++] = row.kind;
            table[pos++] = row.outputs.size();
            List<String> uids = new ArrayList<>();
            for (Pin output : row.outputs) {
                if (row.kind == RustFrames.BREAK) {
                    table[pos++] = indices.get(output);
                    continue;
                }
                if (!output.isOut() || !output.isVertical() || uids.contains(output.getUid())) throw rejected(row.action);
                boolean enter = row.kind == RustFrames.CALL && uids.isEmpty();
                uids.add(output.getUid());
                table[pos++] = enter ? indices.get(output) : next(row.task, output, indices);
            }
            entries.add(new Entry(row.task.getId(), row.action.getId(), row.pin.getId(), uids));
        }
        return RustFrames.open(table, next(root, entry.getExecutePin(), indices));
    }

    private static int next(Task task, Pin output, Map<Pin, Integer> indices) {
        Pin target = output.getLinkedPin(task);
        if (target == null) return -1;
        Integer index = indices.get(target);
        if (target.isOut() || index == null) throw new EngineSession.Rejected("执行入口无效 " + target.getId());
        return index;
    }

    private static IllegalArgumentException rejected(Action action) {
        return new EngineSession.Rejected("需要 Java 任务帧 " + action.getId() + " " + action.getType());
    }
}
