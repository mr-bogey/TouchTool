package top.bogey.touch_tool.bean.action.node;

import android.os.Build;
import android.view.accessibility.AccessibilityNodeInfo;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.CalculateAction;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinNode;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.PinType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelectDropdown;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.AlwaysShowPin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;

public class GetNodeInfoAction extends CalculateAction {
    private final transient Pin nodePin = new Pin(new PinNode(), R.string.pin_node);
    // 输出类型过滤：下拉多选，空表示不筛选；选项由 initShowTypes() 按本卡输出与全部自定义类型生成
    private final transient Pin showTypesPin = new AlwaysShowPin(new PinMultiSelectDropdown(new PinString()), R.string.get_node_info_action_show_types);
    private final transient Pin clazzPin = outputPin(new PinString(), R.string.get_node_info_action_clazz, false);
    private final transient Pin idPin = outputPin(new PinString(), R.string.get_node_info_action_id, false);
    private final transient Pin textPin = outputPin(new PinString(), R.string.pin_string, false);
    private final transient Pin descPin = outputPin(new PinString(), R.string.get_node_info_action_node_desc, false);
    private final transient Pin areaPin = outputPin(new PinArea(), R.string.pin_area, false);
    private final transient Pin usablePin = outputPin(new PinBoolean(), R.string.get_node_info_action_usable, false);
    private final transient Pin visiblePin = outputPin(new PinBoolean(), R.string.get_node_info_action_visible, false);
    private final transient Pin pathPin = outputPin(new PinNodePathString(), R.string.pin_string_node_path, false);
    // 更完整的控件属性，取自 AccessibilityNodeInfo；hide 针脚只在全展开（或已连线）时显示
    private final transient Pin packagePin = outputPin(new PinString(), R.string.get_node_info_action_package, true);
    private final transient Pin longClickablePin = outputPin(new PinBoolean(), R.string.get_node_info_action_long_clickable, true);
    private final transient Pin scrollablePin = outputPin(new PinBoolean(), R.string.get_node_info_action_scrollable, true);
    private final transient Pin focusablePin = outputPin(new PinBoolean(), R.string.get_node_info_action_focusable, true);
    private final transient Pin editablePin = outputPin(new PinBoolean(), R.string.get_node_info_action_editable, true);
    private final transient Pin selectedPin = outputPin(new PinBoolean(), R.string.get_node_info_action_selected, true);
    private final transient Pin checkedPin = outputPin(new PinBoolean(), R.string.get_node_info_action_checked, true);
    private final transient Pin focusedPin = outputPin(new PinBoolean(), R.string.get_node_info_action_focused, true);
    private final transient Pin enabledPin = outputPin(new PinBoolean(), R.string.get_node_info_action_enabled, true);
    private final transient Pin hintPin = outputPin(new PinString(), R.string.get_node_info_action_hint, true);
    private final transient Pin depthPin = outputPin(new PinInteger(), R.string.get_node_info_action_depth, true);
    private final transient Pin actionCountPin = outputPin(new PinInteger(), R.string.get_node_info_action_action_count, true);
    private final transient Pin windowIdPin = outputPin(new PinInteger(), R.string.get_node_info_action_window_id, true);
    private final transient Pin inputTypePin = outputPin(new PinInteger(), R.string.get_node_info_action_input_type, true);
    private final transient Pin indexPin = outputPin(new PinInteger(), R.string.get_node_info_action_index, true);
    private final transient Pin childCountPin = outputPin(new PinInteger(), R.string.get_node_info_action_child_count, true);

    public GetNodeInfoAction() {
        super(ActionType.GET_NODE_INFO);
        addPins(nodePin, showTypesPin, clazzPin, idPin, textPin, descPin, areaPin, usablePin, visiblePin, pathPin,
                packagePin, longClickablePin, scrollablePin, focusablePin, editablePin, selectedPin, checkedPin,
                focusedPin, enabledPin, hintPin, depthPin, actionCountPin, windowIdPin, inputTypePin, indexPin, childCountPin);
        initShowTypes();
    }

    public GetNodeInfoAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(nodePin, showTypesPin, clazzPin, idPin, textPin, descPin, areaPin, usablePin, visiblePin, pathPin,
                packagePin, longClickablePin, scrollablePin, focusablePin, editablePin, selectedPin, checkedPin,
                focusedPin, enabledPin, hintPin, depthPin, actionCountPin, windowIdPin, inputTypePin, indexPin, childCountPin);
        initShowTypes();
    }

    @Override
    public void calculate(TaskRunnable runnable, Pin pin) {
        PinNode node = getPinValue(runnable, nodePin);
        if (node == null) return;
        NodeInfo nodeInfo = node.getNodeInfo();
        if (nodeInfo == null) return;
        clazzPin.getValue(PinString.class).setValue(nodeInfo.clazz);
        idPin.getValue(PinString.class).setValue(nodeInfo.id);
        textPin.getValue(PinString.class).setValue(nodeInfo.text);
        descPin.getValue(PinString.class).setValue(nodeInfo.desc);
        areaPin.getValue(PinArea.class).setValue(nodeInfo.area);
        usablePin.getValue(PinBoolean.class).setValue(nodeInfo.usable);
        visiblePin.getValue(PinBoolean.class).setValue(nodeInfo.visible);
        pathPin.getValue(PinNodePathString.class).setValue(nodeInfo);

        AccessibilityNodeInfo info = nodeInfo.node;
        packagePin.getValue(PinString.class).setValue(info == null || info.getPackageName() == null ? "" : info.getPackageName().toString());
        longClickablePin.getValue(PinBoolean.class).setValue(info != null && info.isLongClickable());
        scrollablePin.getValue(PinBoolean.class).setValue(info != null && info.isScrollable());
        focusablePin.getValue(PinBoolean.class).setValue(info != null && info.isFocusable());
        editablePin.getValue(PinBoolean.class).setValue(info != null && info.isEditable());
        selectedPin.getValue(PinBoolean.class).setValue(info != null && info.isSelected());
        checkedPin.getValue(PinBoolean.class).setValue(info != null && info.isChecked());
        focusedPin.getValue(PinBoolean.class).setValue(info != null && info.isFocused());
        enabledPin.getValue(PinBoolean.class).setValue(info != null && info.isEnabled());
        // 提示文本需要 API 26
        hintPin.getValue(PinString.class).setValue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && info != null && info.getHintText() != null
                ? info.getHintText().toString() : "");
        depthPin.getValue(PinInteger.class).setValue(getNodeDepth(nodeInfo));
        if (info == null) {
            actionCountPin.getValue(PinInteger.class).setValue(0);
            windowIdPin.getValue(PinInteger.class).setValue(0);
            inputTypePin.getValue(PinInteger.class).setValue(0);
        } else {
            List<AccessibilityNodeInfo.AccessibilityAction> actions = info.getActionList();
            actionCountPin.getValue(PinInteger.class).setValue(actions == null ? 0 : actions.size());
            windowIdPin.getValue(PinInteger.class).setValue(info.getWindowId());
            inputTypePin.getValue(PinInteger.class).setValue(info.getInputType());
        }
        indexPin.getValue(PinInteger.class).setValue(nodeInfo.index);
        childCountPin.getValue(PinInteger.class).setValue(nodeInfo.getChildCount());
    }

    // 层级深度：沿父节点链计数
    private int getNodeDepth(NodeInfo nodeInfo) {
        int depth = 0;
        NodeInfo parent = nodeInfo.getParent();
        while (parent != null) {
            depth++;
            parent = parent.getParent();
        }
        return depth;
    }

    @Override
    public void onValueUpdated(Task task, Pin origin, PinBase value) {
        if (origin == showTypesPin) updateOutputHideState();
        super.onValueUpdated(task, origin, value);
    }

    @Override
    public void onValueReplaced(Task task, Pin origin, PinBase value) {
        if (origin == showTypesPin) updateOutputHideState();
        super.onValueReplaced(task, origin, value);
    }

    // 只列本卡有输出的针脚类型；没有输出的类型直接不出现
    private void initShowTypes() {
        PinMultiSelectDropdown select = showTypesPin.getValue(PinMultiSelectDropdown.class);
        if (select == null) return;
        select.resetSelectObjects();

        Map<String, PinInfo> pinInfos = new LinkedHashMap<>();
        PinInfo.getCustomPinInfoMap().values().forEach(list -> list.forEach(info -> {
            if (!info.getTitle().isEmpty() && countOutputs(info) > 0) pinInfos.putIfAbsent(showTypeKey(info), info);
        }));
        for (Pin pin : getPins()) {
            if (!pin.isOut()) continue;
            PinInfo pinInfo = PinInfo.getPinInfo(pin.getValue());
            if (pinInfo != null && countOutputs(pinInfo) > 0) pinInfos.putIfAbsent(showTypeKey(pinInfo), pinInfo);
        }

        List<PinInfo> infos = new ArrayList<>(pinInfos.values());
        // 按类型/子类型枚举顺序排列，选项顺序即卡片上的回显顺序
        infos.sort(Comparator
                .comparingInt((PinInfo info) -> info.getType().ordinal())
                .thenComparingInt(info -> info.getSubType().ordinal()));
        Set<String> visibleKeys = new HashSet<>();
        for (PinInfo info : infos) {
            String key = showTypeKey(info);
            visibleKeys.add(key);
            select.addSelectObject(new PinMultiSelect.MultiSelectObject(info.getTitle(), "", key));
        }
        // 清掉本卡没有输出的历史选中值，避免过滤状态与可见选项对不上
        for (int i = select.size() - 1; i >= 0; i--) {
            PinObject value = select.get(i);
            if (value instanceof PinString string && !visibleKeys.contains(string.getValue())) {
                select.remove(i);
            }
        }
        updateOutputHideState();
    }

    private int countOutputs(PinInfo pinInfo) {
        String key = showTypeKey(pinInfo);
        int count = 0;
        for (Pin pin : getPins()) {
            if (!pin.isOut()) continue;
            if (key.equals(showTypeKey(pin.getValue()))) count++;
        }
        return count;
    }

    // 选择了某个类型时，该类型的扩展属性不再按半展开隐藏，直接全部显示
    private void updateOutputHideState() {
        PinMultiSelectDropdown select = showTypesPin.getValue(PinMultiSelectDropdown.class);
        boolean filtering = select != null && !select.isEmpty();
        for (Pin pin : getPins()) {
            if (pin instanceof NodeInfoOutputPin outputPin) {
                boolean selected = filtering && isShowType(outputPin.getValue());
                outputPin.setHide(selected ? false : outputPin.getBaseHide());
            }
        }
    }

    private boolean isShowType(PinBase value) {
        PinMultiSelectDropdown select = showTypesPin.getValue(PinMultiSelectDropdown.class);
        if (select == null || select.isEmpty()) return true;
        List<String> selected = new ArrayList<>();
        for (PinObject object : select) {
            if (object instanceof PinString string && string.getValue() != null) selected.add(string.getValue());
        }
        return isShowType(selected, value);
    }

    public static boolean isShowType(Collection<String> selected, PinBase value) {
        if (selected == null || selected.isEmpty()) return true;
        String key = showTypeKey(value);
        return key == null || selected.contains(key);
    }

    public static String showTypeKey(PinInfo pinInfo) {
        return pinInfo == null ? null : showTypeKey(pinInfo.getType(), pinInfo.getSubType());
    }

    public static String showTypeKey(PinBase value) {
        return showTypeKey(PinInfo.getPinInfo(value));
    }

    public static String showTypeKey(PinType type, PinSubType subType) {
        return type.name() + "|" + subType.name();
    }

    private static Pin outputPin(PinBase value, int titleId, boolean hide) {
        return new NodeInfoOutputPin(value, titleId, hide);
    }

    // 输出针脚按「是否选中该类型」决定显隐；已连线的一定显示，避免藏在卡片里的连线端点消失
    private static class NodeInfoOutputPin extends Pin {
        private final transient boolean baseHide;

        public NodeInfoOutputPin(PinBase value, int titleId, boolean hide) {
            super(value, titleId, true, false, hide);
            baseHide = hide;
        }

        public boolean getBaseHide() {
            return baseHide;
        }

        @Override
        public boolean showAble(Task context) {
            if (isLinked()) return true;
            if (context == null) return true;
            Action action = context.getAction(getOwnerId());
            if (action instanceof GetNodeInfoAction getNodeInfoAction) {
                return getNodeInfoAction.isShowType(getValue());
            }
            return true;
        }
    }
}
