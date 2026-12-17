package top.bogey.touch_tool.runtime.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.runtime.nativecore.RustCompiler;
import top.bogey.touch_tool.runtime.nativecore.RustHandle;

/**
 * TTD1 执行快照。调用方在任务模型稳定时提取，不持有 Task、针脚、页面或外部资源。
 * 它只描述能力范围内的业务数据，动作未覆盖的字段必须在编译前判定为整任务回退。
 */
public final class TaskSnapshot {
    private final byte[] bytes;
    private final int structureEnd;
    private final String[] actions;
    private final String[] pins;
    private final int missingLinks;
    private final int externalCount;

    private TaskSnapshot(Builder source) {
        SnapshotBytes header = new SnapshotBytes(32);
        header.word(0x31445454);
        header.word(source.names.size());
        header.word(source.tasks.size());
        header.word(source.actionIds.size());
        header.word(source.pinIds.size());
        header.word(source.variableCount);
        header.word(source.links.size() / 4);
        header.word(source.types.size() / 12);
        bytes = SnapshotBytes.join(header, source.strings, source.taskTable, source.actionTable,
                source.pinTable, source.variableTable, source.links, source.types, source.parameters);
        structureEnd = bytes.length - source.parameters.size();
        actions = source.actionIds.toArray(new String[0]);
        pins = source.pinIds.toArray(new String[0]);
        missingLinks = source.missing;
        externalCount = source.external.size();
    }

    // 先建立完整树，再按每个动作自己的针脚顺序解析连接，支持前向引用。
    public static TaskSnapshot capture(Task root) {
        Builder source = new Builder(root);
        source.index(root);
        source.resolve();
        return new TaskSnapshot(source);
    }

    // 内部缓存只借用只读载荷，不持有调试索引。公开的 payload 仍返回独立副本。
    static final class Program {
        private final byte[] data;

        private Program(byte[] data) { this.data = data; }

        boolean same(Program other) { return Arrays.equals(data, other.data); }
        int size() { return data.length; }
        RustHandle compile() { return RustCompiler.compile(data); }
    }

    Program program() { return new Program(bytes); }
    public byte[] payload() { return bytes.clone(); }
    public int size() { return bytes.length; }
    public int actionCount() { return actions.length; }
    public int pinCount() { return pins.length; }
    public String actionId(int index) { return actions[index]; }
    public String pinId(int index) { return pins[index]; }
    public int missingLinks() { return missingLinks; }
    public int externalCount() { return externalCount; }

    // 外部引用只交付给当前实例，禁止计划或缓存持有 Java 资源。
    public static ResourceOwner captureWithResources(Task root) {
        Builder source = new Builder(root);
        source.index(root);
        source.resolve();
        PinBase[] refs = new PinBase[source.external.size()];
        source.external.forEach((value, index) -> refs[index] = value);
        return new ResourceOwner(new TaskSnapshot(source), refs);
    }

    public static final class ResourceOwner implements AutoCloseable {
        private final TaskSnapshot snapshot;
        private PinBase[] refs;

        private ResourceOwner(TaskSnapshot snapshot, PinBase[] refs) {
            this.snapshot = snapshot;
            this.refs = refs;
        }

        public TaskSnapshot snapshot() { return snapshot; }

        // 序号只在所属实例内有效。任务关闭后禁止迟到回调取回资源。
        public synchronized PinBase get(int index) {
            if (refs == null) throw new IllegalStateException("任务资源已释放");
            return refs[index];
        }

        @Override public synchronized void close() {
            // 所有权仍属于原任务，不在这里回收图片或节点。
            refs = null;
        }
    }

    // 版本按内容核对，不使用短散列判断是否能复用已编译的计划。
    public boolean sameStructure(TaskSnapshot other) {
        if (other == null || structureEnd != other.structureEnd) return false;
        for (int i = 0; i < structureEnd; i++) if (bytes[i] != other.bytes[i]) return false;
        return true;
    }

    public boolean sameProgram(TaskSnapshot other) {
        return other != null && Arrays.equals(bytes, other.bytes);
    }

    private static final class Builder {
        final Map<String, Integer> names;
        final ArrayList<Task> tasks = new ArrayList<>();
        int variableCount;
        final List<String> actionIds, pinIds;
        final Set<String> taskIds = new HashSet<>(), localIds = new HashSet<>();
        final Map<Pin, Integer> pinIndex;
        final Map<PinBase, Integer> external = new IdentityHashMap<>();
        final SnapshotBytes strings;
        final SnapshotBytes taskTable = new SnapshotBytes(64);
        final SnapshotBytes actionTable;
        final SnapshotBytes pinTable;
        final SnapshotBytes variableTable = new SnapshotBytes(64);
        final SnapshotBytes links;
        final SnapshotBytes types;
        final SnapshotBytes parameters;
        int missing;

        // 长链先按每卡三个针脚、每个 UUID 及长度共 40 字节预留空间。
        // 上限取五万步验收规模。复杂动作和子任务仍由各表独立扩容，最终长度只取实写值。
        Builder(Task root) {
            int actions = Math.min(50_001, root.getActions().size());
            int pins = actions * 3 + 10;
            int ids = (actions + pins) * 2 + 32;
            names = new HashMap<>(ids * 4 / 3 + 1);
            actionIds = new ArrayList<>(actions);
            pinIds = new ArrayList<>(pins);
            pinIndex = new IdentityHashMap<>(pins);
            strings = new SnapshotBytes(ids * 40);
            actionTable = new SnapshotBytes(Math.max(256, actions * 24));
            pinTable = new SnapshotBytes(Math.max(512, pins * 20));
            links = new SnapshotBytes(Math.max(64, actions * 8));
            types = new SnapshotBytes(Math.max(256, pins * 12));
            parameters = new SnapshotBytes(actions * 8 + 128);
        }

        private int name(String value) {
            Integer existing = names.get(value);
            if (existing != null) return existing;
            int index = names.size();
            strings.name(value);
            names.put(value, index);
            return index;
        }

        // 父任务一定在子任务之前，循环和重复挂载都拒绝。
        private void task(Task task, int parent) {
            if (!taskIds.add(task.getId())) throw new EngineSession.Rejected("重复任务 " + task.getId());
            tasks.add(task);
            taskTable.word(name(task.getId()));
            taskTable.word(name(task.getUid()));
            taskTable.word(parent);
            taskTable.word(task.getFlag());
        }

        private void index(Task root) {
            task(root, -1);
            for (int owner = 0; owner < tasks.size(); owner++) {
                Task task = tasks.get(owner);
                for (Task child : task.getTasks()) task(child, owner);
                for (Action action : task.getActions()) {
                    if (task.getAction(action.getId()) != action)
                        throw new EngineSession.Rejected("动作标识无效 " + action.getId());
                    actionIds.add(action.getId());
                    actionTable.word(name(action.getId()));
                    actionTable.word(name(action.getUid()));
                    actionTable.word(owner);
                    actionTable.word(name(action.getType().name()));
                    actionTable.word(action.getFlag());
                    actionTable.word(action.getPins().size());
                    localIds.clear();
                    for (Pin pin : action.getPins()) {
                        if (!localIds.add(pin.getId()) || pinIndex.put(pin, pinIds.size()) != null)
                            throw new EngineSession.Rejected("重复针脚 " + action.getId() + "/" + pin.getId());
                        pinIds.add(pin.getId());
                    }
                }
                localIds.clear();
                for (Variable v : task.getVariables()) {
                    if (!localIds.add(v.getId())) throw new EngineSession.Rejected("重复变量 " + v.getId());
                    variableCount++;
                }
            }
        }

        private void resolve() {
            int current = 0;
            for (Task task : tasks) {
                for (Action action : task.getActions()) {
                    for (Pin p : action.getPins()) {
                        if (pinIndex.get(p) != current)
                            throw new EngineSession.Rejected("快照期间针脚顺序改变 " + p.getId());
                        pinTable.word(name(p.getId()));
                        pinTable.word(name(p.getUid()));
                        pinTable.word((p.isOut() ? 1 : 0) | (p.isVertical() ? 2 : 0) | (p.isDynamic() ? 4 : 0));
                        int start = links.size();
                        writeLinks(task, p);
                        pinTable.word((links.size() - start) / 4);
                        pinTable.word(current++);
                        value(p.getValue());
                    }
                }
            }
            if (current != pinIds.size()) throw new EngineSession.Rejected("快照期间针脚数量改变");
            // 变量定义按任务分组，常量值接在全部针脚之后。
            int taskIndex = 0;
            for (Task task : tasks) {
                for (Variable v : task.getVariables()) {
                    variableTable.word(name(v.getId()));
                    variableTable.word(name(v.getUid()));
                    variableTable.word(taskIndex);
                    variableTable.word(current++);
                    variableTable.word(current++);
                    value(v.getValue());
                    value(v.getSaveValue());
                }
                taskIndex++;
            }
        }

        // 与 Pin.getLinkedPin 相同，跳过失效动作和针脚，取字典序最小的有效针脚。
        private void writeLinks(Task task, Pin pin) {
            Map<String, String> targets = pin.getLinks();
            if (targets.isEmpty()) return;
            if (targets.size() == 1) {
                Map.Entry<String, String> entry = targets.entrySet().iterator().next();
                link(task, entry.getKey(), entry.getValue());
                return;
            }
            String[] ids = targets.keySet().toArray(new String[0]);
            Arrays.sort(ids);
            for (String id : ids) link(task, id, targets.get(id));
        }

        private void link(Task task, String id, String owner) {
            Action action = task.getAction(owner);
            Pin target = action == null ? null : action.getPinById(id);
            Integer slot = target == null ? null : pinIndex.get(target);
            if (slot == null) missing++;
            else links.word(slot);
        }

        // 元数据与值分段，参数变化不污染结构版本。浮点保留负零和 NaN 载荷。
        private void value(PinBase v) {
            PinStorage storage = PinStorage.classify(v);
            types.word(name(v == null ? "NONE" : v.getType().name()));
            types.word(name(v == null ? "NORMAL" : v.getSubType().name()));
            types.word(storage.tag);
            switch (storage) {
                case NULL, EXECUTE -> { }
                case BOOL -> parameters.word(((PinBoolean) v).getValue() ? 1 : 0);
                case I32 -> parameters.word(((PinNumber<?>) v).intValue());
                case I64 -> parameters.wide(((PinNumber<?>) v).longValue());
                case F32 -> parameters.word(Float.floatToRawIntBits(((PinNumber<?>) v).floatValue()));
                case F64 -> parameters.wide(Double.doubleToRawLongBits(((PinNumber<?>) v).doubleValue()));
                case RANGE -> parameters.wide(((PinValueArea) v).packedEndpoints());
                case TEXT -> parameters.text(((PinString) v).getValue());
                case JAVA -> {
                    Integer index = external.get(v);
                    if (index == null) {
                        index = external.size();
                        external.put(v, index);
                    }
                    parameters.word(index);
                }
            }
        }
    }
}
