package top.bogey.touch_tool.bean.action.node;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.FindExecuteAction;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinNode;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinNodeFilterList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathTextString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.pin.special_pin.ShowAblePin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.tree.NodeFilter;
import top.bogey.touch_tool.utils.tree.NodeFilters;
import top.bogey.touch_tool.utils.tree.NodeSearchUtil;
import top.bogey.touch_tool.utils.tree.ScrollerUtil;
import top.bogey.touch_tool.ui.custom.float_view.MarkTargetFloatView;

public class FindNodeAction extends FindExecuteAction {
    // 组合条件模式的下标：类型数组最后一项
    public final static int TYPE_COMBO = 11;
    // 组合条件里可勾选的状态标志，标题见 R.array.node_filter_flags
    private final static int[] FLAG_VALUES = {0, 1, 2, 3, 4, 5, 6, 7, 8};

    private final transient Pin typePin = new NotLinkAblePin(new PinSingleSelect(R.array.find_node_type), R.string.find_node_action_type);
    private final transient Pin pathPin = new PathShowablePin(new PinNodePathString(), R.string.find_node_action_path);
    private final transient Pin fullPathPin = new PathShowablePin(new PinBoolean(true), R.string.find_node_action_full_path);
    private final transient Pin textPin = new TextShowablePin(new PinString(), R.string.pin_string);
    private final transient Pin idPin = new IdShowablePin(new PinString(), R.string.find_node_action_id);
    private final transient Pin classPin = new ClassShowablePin(new PinString(), R.string.find_node_action_class);
    private final transient Pin descPin = new DescShowablePin(new PinString(), R.string.find_node_action_node_desc);
    private final transient Pin areaPin = new NotAllPathShowablePin(new PinArea(), R.string.pin_area);
    private final transient Pin pathTextPin = new PathTextShowablePin(new PinNodePathTextString(), R.string.find_node_action_regex_path);
    private final transient Pin pointPin = new PointShowablePin(new PinPoint(), R.string.pin_point);
    private final transient Pin nodePin = new Pin(new PinNode(), R.string.pin_node, true);
    private final transient Pin nodesPin = new NotPathShowablePin(new PinList(new PinNode()), true);

    // 组合条件（B4）：正则条件 + 状态 + 深度/子控件数 + 搜索顺序
    private final transient Pin filterTextPin = new ComboShowablePin(new PinString(), R.string.find_node_filter_text, false, false, true);
    private final transient Pin filterDescPin = new ComboShowablePin(new PinString(), R.string.find_node_filter_desc, false, false, true);
    private final transient Pin filterIdPin = new ComboShowablePin(new PinString(), R.string.find_node_filter_id, false, false, true);
    private final transient Pin filterClassPin = new ComboShowablePin(new PinString(), R.string.find_node_filter_class, false, false, true);
    private final transient Pin filterFlagsPin = new ComboShowablePin(new PinMultiSelect(new PinInteger()), R.string.find_node_filter_flags, false, false, true);
    private final transient Pin filterDepthMinPin = new ComboShowablePin(new PinInteger(-1), R.string.find_node_filter_depth_min, false, false, true);
    private final transient Pin filterDepthMaxPin = new ComboShowablePin(new PinInteger(-1), R.string.find_node_filter_depth_max, false, false, true);
    private final transient Pin filterChildCountPin = new ComboShowablePin(new PinInteger(0), R.string.find_node_filter_child_count, false, false, true);
    private final transient Pin searchOrderPin = new ComboShowablePin(new PinSingleSelect(R.array.node_search_order), R.string.find_node_filter_order, false, false, true);
    private final transient Pin maxCountPin = new ComboShowablePin(new PinInteger(NodeSearchUtil.DEFAULT_LIMIT), R.string.find_node_filter_limit, false, false, true);
    // 附加条件列表（G7）：每行一个「类型=参数」，与固定针脚 AND 合并
    private final transient Pin filterListPin = new ComboShowablePin(new PinNodeFilterList(), R.string.find_node_filter_list, false, false, true);
    // 先滚动查找（B7）：找不到时按方向滚动容器，每滚一次再搜一遍
    private final transient Pin scrollFindPin = new ComboShowablePin(new PinBoolean(false), R.string.find_node_scroll_find, false, false, true);
    private final transient Pin scrollDirectionPin = new ComboShowablePin(new PinSingleSelect(R.array.scroll_direction), R.string.find_node_scroll_direction, false, false, true);
    private final transient Pin scrollTimesPin = new ComboShowablePin(new PinInteger(10), R.string.find_node_scroll_times, false, false, true);

    public FindNodeAction() {
        super(ActionType.FIND_NODE);
        reAddPins(typePin, pathPin, fullPathPin, textPin, idPin, classPin, descPin, areaPin, pathTextPin, pointPin, nodePin, nodesPin,
                filterTextPin, filterDescPin, filterIdPin, filterClassPin, filterFlagsPin, filterDepthMinPin, filterDepthMaxPin,
                filterChildCountPin, searchOrderPin, maxCountPin, scrollFindPin, scrollDirectionPin, scrollTimesPin, filterListPin);
        initFlagSelection();
    }

    public FindNodeAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(typePin, pathPin, fullPathPin, textPin, idPin, classPin, descPin, areaPin, pathTextPin, pointPin, nodePin, nodesPin,
                filterTextPin, filterDescPin, filterIdPin, filterClassPin, filterFlagsPin, filterDepthMinPin, filterDepthMaxPin,
                filterChildCountPin, searchOrderPin, maxCountPin, scrollFindPin, scrollDirectionPin, scrollTimesPin);
        // 仅迁移附加条件位置的旧字典列表，保留原针脚的 ID、连线和显示状态。
        if (!tmpPins.isEmpty() && tmpPins.get(0).isSameClass(PinList.class)) {
            Pin saved = tmpPins.get(0);
            PinList list = saved.getValue();
            if (list.getValueType() instanceof PinMap) saved.setValue(PinNodeFilterList.fromLegacy(list));
        }
        reAddPin(filterListPin);
        initFlagSelection();
    }

    // 状态标志多选项：标题取数组，值就是 NodeFilters 里的标志序号
    private void initFlagSelection() {
        PinMultiSelect multiSelect = filterFlagsPin.getValue(PinMultiSelect.class);
        multiSelect.resetSelectObjects();
        String[] names = MainApplication.getInstance().getResources().getStringArray(R.array.node_filter_flags);
        for (int i = 0; i < FLAG_VALUES.length && i < names.length; i++) {
            multiSelect.addSelectObject(new PinMultiSelect.MultiSelectObject(names[i], "", FLAG_VALUES[i]));
        }
    }

    @Override
    public boolean find(TaskRunnable runnable) {
        // 按任务路由取屏：虚拟屏模式下读的是副屏节点
        int displayId = runnable.requireDisplay();
        PinSingleSelect type = typePin.getValue();
        PinList nodes = nodesPin.getValue();
        // 超时重试会多次进入，先清空避免结果累加
        nodes.clear();

        if (type.getIndex() == TYPE_COMBO) return findCombo(runnable, nodes);

        switch (type.getIndex()) {
            case 0 -> {
                PinObject pathString = getPinValue(runnable, pathPin);
                PinNodePathString path = new PinNodePathString(pathString.toString());
                PinBoolean fullPath = getPinValue(runnable, fullPathPin);
                NodeInfo nodeInfo = path.findNode(NodeInfo.getWindows(displayId), fullPath.getValue());
                if (nodeInfo == null) return false;
                return accept(nodeInfo, nodes);
            }
            case 1, 2 -> {
                PinArea area = getPinValue(runnable, areaPin);
                NodeInfo nodeInfo = NodeInfo.getActiveWindow(displayId);
                if (nodeInfo == null) return false;

                List<NodeInfo> children;
                if (type.getIndex() == 1) {
                    PinObject text = getPinValue(runnable, textPin);
                    String value = text.toString();
                    if (value.isEmpty()) return false;
                    children = nodeInfo.findChildrenByText(value, area.getValue());
                } else {
                    PinObject id = getPinValue(runnable, idPin);
                    String value = id.toString();
                    if (value.isEmpty()) return false;
                    children = nodeInfo.findChildrenById(value, area.getValue());
                }
                return accept(children, nodes);
            }
            case 3 -> {
                PinObject pathString = getPinValue(runnable, pathTextPin);
                PinNodePathTextString path = new PinNodePathTextString(pathString.toString());
                return accept(path.findNodes(NodeInfo.getWindows(displayId)), nodes);
            }
            case 4 -> {
                PinArea area = getPinValue(runnable, areaPin);
                PinObject className = getPinValue(runnable, classPin);
                NodeInfo nodeInfo = NodeInfo.getActiveWindow(displayId);
                if (nodeInfo == null) return false;
                return accept(nodeInfo.findChildrenByClass(className.toString(), area.getValue()), nodes);
            }
            case 5 -> {
                PinArea area = getPinValue(runnable, areaPin);
                PinObject desc = getPinValue(runnable, descPin);
                NodeInfo nodeInfo = NodeInfo.getActiveWindow(displayId);
                if (nodeInfo == null) return false;
                return accept(nodeInfo.findChildrenByDesc(desc.toString(), area.getValue()), nodes);
            }
            case 6 -> {
                PinPoint point = getPinValue(runnable, pointPin);
                NodeInfo nodeInfo = NodeInfo.getActiveWindow(displayId);
                if (nodeInfo == null) return false;
                NodeInfo child = nodeInfo.findUsableChild(point.getValue().x, point.getValue().y);
                if (child == null) return false;
                return accept(child, nodes);
            }
            case 7 -> {
                PinArea area = getPinValue(runnable, areaPin);
                NodeInfo nodeInfo = NodeInfo.getActiveWindow(displayId);
                if (nodeInfo == null) return false;
                return accept(nodeInfo.findChildren(area.getValue(), true), nodes);
            }
            case 8, 9, 10 -> {
                NodeInfo nodeInfo = NodeInfo.getActiveWindow(displayId);
                if (nodeInfo == null) return false;
                List<NodeInfo> children = nodeInfo.findChildren(DisplayUtil.getScreenArea(MainApplication.getInstance()), false);
                if (children == null || children.isEmpty()) return false;
                List<NodeInfo> filtered = new ArrayList<>();
                for (NodeInfo child : children) {
                    if (child.node == null) continue;
                    if (type.getIndex() == 9 && !child.node.isClickable()) continue;
                    if (type.getIndex() == 10 && !child.node.isEditable()) continue;
                    filtered.add(child);
                }
                return accept(filtered, nodes);
            }
        }
        return false;
    }

    // 组合条件搜索：正则/状态/深度/子控件数 AND 组合，可先滚动再找；命中后做失效校验
    private boolean findCombo(TaskRunnable runnable, PinList nodes) {
        int displayId = runnable.requireDisplay();
        String textPattern = getPinValue(runnable, filterTextPin).toString();
        String descPattern = getPinValue(runnable, filterDescPin).toString();
        String idPattern = getPinValue(runnable, filterIdPin).toString();
        String classPattern = getPinValue(runnable, filterClassPin).toString();
        PinArea area = getPinValue(runnable, areaPin);
        PinInteger depthMin = getPinValue(runnable, filterDepthMinPin);
        PinInteger depthMax = getPinValue(runnable, filterDepthMaxPin);
        PinInteger childCount = getPinValue(runnable, filterChildCountPin);
        PinSingleSelect order = searchOrderPin.getValue(PinSingleSelect.class);
        PinInteger maxCount = getPinValue(runnable, maxCountPin);

        Set<Integer> flags = new HashSet<>();
        for (PinObject object : (PinList) filterFlagsPin.getValue(PinMultiSelect.class)) {
            if (object instanceof PinNumber<?> number) flags.add(number.intValue());
        }

        // 附加条件列表：连线进来的值可能是普通 PinList，类型不符时整体忽略
        PinNodeFilterList filterList = getPinValue(runnable, filterListPin) instanceof PinNodeFilterList nodeFilterList ? nodeFilterList : null;

        NodeFilter filter = NodeFilters.and(
                NodeFilters.text(textPattern),
                NodeFilters.desc(descPattern),
                NodeFilters.id(idPattern),
                NodeFilters.clazz(classPattern),
                NodeFilters.area(area.getValue()),
                NodeFilters.fromList(filterList),
                NodeFilters.flags(flags),
                NodeFilters.depth(depthMin.intValue(), depthMax.intValue()),
                NodeFilters.minChildCount(childCount.intValue())
        );

        boolean breadthFirst = order.getIndex() == 1;
        int limit = Math.max(maxCount.intValue(), 1);
        List<NodeInfo> found = searchWithFastPath(idPattern, filter, breadthFirst, limit, displayId);

        PinBoolean scrollFind = getPinValue(runnable, scrollFindPin);
        if (found.isEmpty() && scrollFind.getValue()) {
            PinSingleSelect direction = scrollDirectionPin.getValue(PinSingleSelect.class);
            PinInteger times = getPinValue(runnable, scrollTimesPin);
            // 滚动方向：0 向下（内容上移）、1 向上
            boolean forward = direction.getIndex() == 0;
            NodeInfo container = ScrollerUtil.findScrollableWindow(displayId);
            int maxTimes = Math.max(times.intValue(), 1);
            for (int i = 0; i < maxTimes; i++) {
                if (runnable.isCurrentInterrupt()) return false;
                if (!ScrollerUtil.scrollOnce(container, forward, true, displayId)) break;
                runnable.sleep(400);
                found = searchWithFastPath(idPattern, filter, breadthFirst, limit, displayId);
                if (!found.isEmpty()) break;
            }
        }

        // 命中校验：首个结果失效说明控件已被移除，重搜一次
        if (!found.isEmpty() && found.get(0).isStale()) {
            found = searchWithFastPath(idPattern, filter, breadthFirst, limit, displayId);
        }
        return accept(found, nodes);
    }

    // 精确 id 先走 viewId 快路径，命中不了再全树搜索
    private List<NodeInfo> searchWithFastPath(String idPattern, NodeFilter filter, boolean breadthFirst, int limit, int displayId) {
        List<NodeInfo> found = new ArrayList<>();
        if (idPattern != null && !idPattern.isEmpty()) {
            found = NodeSearchUtil.searchByViewId(displayId, idPattern, filter, limit);
        }
        if (found.isEmpty()) {
            found = NodeSearchUtil.searchWindows(displayId, filter, breadthFirst, 0, limit);
        }
        return found;
    }

    // 滚动查找的容器：可滚动窗口优先，找不到就返回 null 靠整屏手势
    // 统一收尾：单个命中写到 nodePin，全部命中写到 nodesPin，并在屏幕上标出区域
    private boolean accept(NodeInfo nodeInfo, PinList nodes) {
        if (nodeInfo == null) return false;
        nodes.add(new PinNode(nodeInfo));
        nodePin.setValue(nodes.get(0));
        MarkTargetFloatView.showTargetArea(nodeInfo.area);
        return true;
    }

    private boolean accept(List<NodeInfo> children, PinList nodes) {
        if (children == null || children.isEmpty()) return false;
        for (NodeInfo child : children) {
            nodes.add(new PinNode(child));
            MarkTargetFloatView.showTargetArea(child.area);
        }
        nodePin.setValue(nodes.get(0));
        return true;
    }

    private int getTypeValue() {
        PinSingleSelect type = typePin.getValue();
        return type.getIndex();
    }

    public void setTypeValue(int index) {
        PinSingleSelect type = typePin.getValue();
        type.setIndex(index);
    }

    public Pin getPathPin() {
        return pathPin;
    }

    public Pin getTextPin() {
        return textPin;
    }

    public Pin getNodePin() {
        return nodePin;
    }

    private static class PathShowablePin extends ShowAblePin {
        public PathShowablePin(PinBase value, int titleId) {
            super(value, titleId);
        }

        @Override
        public boolean showAble(Task context) {
            FindNodeAction action = (FindNodeAction) context.getAction(getOwnerId());
            return action.getTypeValue() == 0;
        }
    }

    private static class PathTextShowablePin extends ShowAblePin {
        public PathTextShowablePin(PinBase value, int titleId) {
            super(value, titleId);
        }

        @Override
        public boolean showAble(Task context) {
            FindNodeAction action = (FindNodeAction) context.getAction(getOwnerId());
            return action.getTypeValue() == 3;
        }
    }

    private static class NotAllPathShowablePin extends ShowAblePin {
        public NotAllPathShowablePin(PinBase value, int titleId) {
            super(value, titleId);
        }

        @Override
        public boolean showAble(Task context) {
            FindNodeAction action = (FindNodeAction) context.getAction(getOwnerId());
            return action.getTypeValue() != 0 && action.getTypeValue() != 3;
        }
    }

    private static class NotPathShowablePin extends ShowAblePin {
        public NotPathShowablePin(PinBase value, boolean out) {
            super(value, out);
        }

        @Override
        public boolean showAble(Task context) {
            FindNodeAction action = (FindNodeAction) context.getAction(getOwnerId());
            int type = action.getTypeValue();
            return type != 0 && type != 6;
        }
    }

    // 组合条件专用针脚：只在组合模式下显示
    private static class ComboShowablePin extends ShowAblePin {
        public ComboShowablePin(PinBase value, int titleId, boolean out, boolean dynamic, boolean hide) {
            super(value, titleId, out, dynamic, hide);
        }

        @Override
        public boolean showAble(Task context) {
            FindNodeAction action = (FindNodeAction) context.getAction(getOwnerId());
            return action != null && action.getTypeValue() == TYPE_COMBO;
        }
    }

    private static class TextShowablePin extends ShowAblePin {
        public TextShowablePin(PinBase value, int titleId) {
            super(value, titleId);
        }

        @Override
        public boolean showAble(Task context) {
            FindNodeAction action = (FindNodeAction) context.getAction(getOwnerId());
            return action.getTypeValue() == 1;
        }
    }

    private static class IdShowablePin extends ShowAblePin {
        public IdShowablePin(PinBase value, int titleId) {
            super(value, titleId);
        }

        @Override
        public boolean showAble(Task context) {
            FindNodeAction action = (FindNodeAction) context.getAction(getOwnerId());
            return action.getTypeValue() == 2;
        }
    }

    private static class ClassShowablePin extends ShowAblePin {
        public ClassShowablePin(PinBase value, int titleId) {
            super(value, titleId);
        }

        @Override
        public boolean showAble(Task context) {
            FindNodeAction action = (FindNodeAction) context.getAction(getOwnerId());
            return action.getTypeValue() == 4;
        }
    }

    private static class DescShowablePin extends ShowAblePin {
        public DescShowablePin(PinBase value, int titleId) {
            super(value, titleId);
        }

        @Override
        public boolean showAble(Task context) {
            FindNodeAction action = (FindNodeAction) context.getAction(getOwnerId());
            return action.getTypeValue() == 5;
        }
    }

    private static class PointShowablePin extends ShowAblePin {
        public PointShowablePin(PinBase value, int titleId) {
            super(value, titleId);
        }

        @Override
        public boolean showAble(Task context) {
            FindNodeAction action = (FindNodeAction) context.getAction(getOwnerId());
            return action.getTypeValue() == 6;
        }
    }
}
