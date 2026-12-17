package top.bogey.touch_tool.bean.action.logic;

import com.google.gson.JsonObject;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinNode;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.tree.EventWaiter;
import top.bogey.touch_tool.utils.tree.NodeFilter;
import top.bogey.touch_tool.utils.tree.NodeFilters;
import top.bogey.touch_tool.utils.tree.NodeSearchUtil;

// 阻塞式等待控件：出现/消失/界面稳定，超时走「未达成」
public class WaitNodeAction extends ExecuteAction {
    private final transient Pin modePin = new NotLinkAblePin(new PinSingleSelect(R.array.node_wait_mode), R.string.wait_node_action_mode);
    private final transient Pin textPin = new Pin(new PinString(), R.string.find_node_filter_text, false, false, true);
    private final transient Pin descPin = new Pin(new PinString(), R.string.find_node_filter_desc, false, false, true);
    private final transient Pin idPin = new Pin(new PinString(), R.string.find_node_filter_id, false, false, true);
    private final transient Pin classPin = new Pin(new PinString(), R.string.find_node_filter_class, false, false, true);
    private final transient Pin flagsPin = new Pin(new PinMultiSelect(new PinInteger()), R.string.find_node_filter_flags, false, false, true);
    private final transient Pin areaPin = new Pin(new PinArea(), R.string.pin_area, false, false, true);
    private final transient Pin timeoutPin = new Pin(new PinInteger(10), R.string.wait_node_action_timeout, false, false, true);
    private final transient Pin intervalPin = new Pin(new PinInteger(300), R.string.wait_node_action_interval, false, false, true);
    private final transient Pin nodePin = new Pin(new PinNode(), R.string.pin_node, true);
    private final transient Pin resultPin = new Pin(new PinBoolean(), R.string.wait_node_action_result, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public WaitNodeAction() {
        super(ActionType.WAIT_NODE);
        addPins(modePin, textPin, descPin, idPin, classPin, flagsPin, areaPin, timeoutPin, intervalPin, nodePin, resultPin, elsePin);
        initFlagSelection();
    }

    public WaitNodeAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(modePin, textPin, descPin, idPin, classPin, flagsPin, areaPin, timeoutPin, intervalPin, nodePin, resultPin, elsePin);
        initFlagSelection();
    }

    private void initFlagSelection() {
        PinMultiSelect multiSelect = flagsPin.getValue(PinMultiSelect.class);
        multiSelect.resetSelectObjects();
        String[] names = MainApplication.getInstance().getResources().getStringArray(R.array.node_filter_flags);
        for (int i = 0; i < names.length; i++) {
            multiSelect.addSelectObject(new PinMultiSelect.MultiSelectObject(names[i], "", i));
        }
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinSingleSelect mode = modePin.getValue();
        PinArea area = getPinValue(runnable, areaPin);

        Set<Integer> flags = new HashSet<>();
        PinList flagList = flagsPin.getValue(PinList.class);
        for (PinObject object : flagList) {
            if (object instanceof PinNumber<?> number) flags.add(number.intValue());
        }

        NodeFilter filter = NodeFilters.and(
                NodeFilters.text(getPinValue(runnable, textPin).toString()),
                NodeFilters.desc(getPinValue(runnable, descPin).toString()),
                NodeFilters.id(getPinValue(runnable, idPin).toString()),
                NodeFilters.clazz(getPinValue(runnable, classPin).toString()),
                NodeFilters.flags(flags),
                NodeFilters.area(area.getValue())
        );

        // 按任务路由取屏：虚拟屏模式下等待的是副屏上的控件
        int displayId = runnable.requireDisplay();
        PinInteger timeout = getPinValue(runnable, timeoutPin);
        PinInteger interval = getPinValue(runnable, intervalPin);
        long timeoutMs = Math.max(timeout.intValue(), 0) * 1000L;
        int waitInterval = Math.max(interval.intValue(), 50);

        // 出现模式命中时把节点带出来；消失/稳定模式不需要
        AtomicReference<NodeInfo> foundHolder = new AtomicReference<>(null);
        // 稳定模式：内容指纹连续两次一致（跨线程采样，用原子引用保存上一次）
        AtomicLong lastFingerprint = new AtomicLong(NodeSearchUtil.fingerprint(displayId));

        BooleanSupplier sample = () -> sample(displayId, mode.getIndex(), filter, foundHolder, lastFingerprint);
        // 事件驱动等待（G8）：无障碍事件到达即采样判定；事件静默按间隔兜底采样；
        // 谓词在 EventWaiter 的独立单线程执行，不在无障碍回调线程跑搜索
        EventWaiter waiter = EventWaiter.subscribe(timeoutMs, waitInterval,
                a11yEvent -> sample.getAsBoolean(), runnable::isCurrentInterrupt, sample);
        boolean result = waiter.await();
        waiter.close();

        // 任务被停止时直接返回：不写结果针脚、不往下走（与旧轮询版行为一致）
        if (runnable.isCurrentInterrupt()) return;

        // 稳定模式没有具体节点，只输出布尔
        NodeInfo found = foundHolder.get();
        if (found != null) nodePin.setValue(new PinNode(found));
        resultPin.getValue(PinBoolean.class).setValue(result);
        executeNext(runnable, result ? outPin : elsePin);
    }

    // 一次采样：按模式判定是否达成；出现模式命中时把节点存进 holder
    private static boolean sample(int displayId, int mode, NodeFilter filter, AtomicReference<NodeInfo> foundHolder, AtomicLong lastFingerprint) {
        if (mode == 2) {
            // 界面稳定：内容指纹连续两次一致
            long current = NodeSearchUtil.fingerprint(displayId);
            long last = lastFingerprint.getAndSet(current);
            return current == last;
        }

        NodeInfo found = NodeSearchUtil.findFirstVerified(displayId, filter, false, 0, 1);
        if (mode == 0 && found != null) {
            foundHolder.set(found);
            return true;
        }
        return mode == 1 && found == null;
    }
}
