package top.bogey.touch_tool.service;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.parent.DynamicPinsAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.task.Task;

/** 每个执行栈帧独占，按首次使用准备，只保存针脚引用，不缓存计算结果。 */
public final class RuntimeBindings {
    public static volatile boolean DYNAMIC_INPUT_CACHE = true;
    public static volatile boolean JAVA_RUNTIME_INDEX = true;

    private record Inputs(int version, List<Pin> pins) {}
    private record Edge(Action target, int version, Pin pin) {}

    private Map<Action, Inputs> inputs;
    private Map<Pin, Edge> edges;

    // 各卡自己的输入定义决定固定针脚、动态区间和结果针脚的边界。
    <T extends Action & DynamicPinsAction> List<Pin> inputs(T action) {
        if (inputs == null) inputs = new IdentityHashMap<>();
        Inputs known = inputs.get(action);
        int version = action.pinVersion();
        if (known == null || known.version != version) {
            known = new Inputs(version, Collections.unmodifiableList(action.getDynamicPins()));
            inputs.put(action, known);
        }
        return known.pins;
    }

    // 单连接命中只验证映射、目标实例和针脚版本。多连接沿用最小有效 ID 选择及执行环诊断。
    Pin resolve(Task task, Pin source) {
        Map<String, String> links = source.getLinks();
        if (links.isEmpty()) return null;
        if (links.size() != 1) return source.getLinkedPin(task);
        if (edges == null) edges = new IdentityHashMap<>();
        Edge edge = edges.get(source);
        if (edge != null && edge.version == edge.target.pinVersion()) {
            String owner = links.get(edge.pin.getId());
            if (owner != null && task.getAction(owner) == edge.target) return edge.pin;
        }
        Pin pin = source.getLinkedPin(task);
        if (pin != null) {
            Action action = task.getAction(pin.getOwnerId());
            if (action != null && action.getPinById(pin.getId()) == pin)
                edges.put(source, new Edge(action, action.pinVersion(), pin));
        } else {
            edges.remove(source);
        }
        return pin;
    }
}
