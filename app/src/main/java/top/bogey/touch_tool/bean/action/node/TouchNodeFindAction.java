package top.bogey.touch_tool.bean.action.node;

import android.graphics.Point;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

import com.google.gson.JsonObject;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.pin.special_pin.ShowAblePin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.gesture.GesturePacing;
import top.bogey.touch_tool.ui.custom.float_view.MarkTargetFloatView;
import top.bogey.touch_tool.utils.DisplayUtil;

public class TouchNodeFindAction extends ExecuteAction {
    private final transient Pin typePin = new NotLinkAblePin(new PinSingleSelect(R.array.touch_node_find_type), R.string.touch_node_find_action_type);
    private final transient Pin textPin = new TextShowablePin(new PinString(), R.string.touch_node_find_action_text);
    private final transient Pin idPin = new IdShowablePin(new PinString(), R.string.touch_node_find_action_id);
    private final transient Pin pointPin = new PointShowablePin(new PinPoint(), R.string.touch_node_find_action_point);
    private final transient Pin longPin = new Pin(new PinBoolean(), R.string.touch_node_find_action_long);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public TouchNodeFindAction() {
        super(ActionType.TOUCH_NODE_FIND);
        addPins(typePin, textPin, idPin, pointPin, longPin, elsePin);
    }

    public TouchNodeFindAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(typePin, textPin, idPin, pointPin, longPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        // 按任务路由取屏：虚拟屏模式下查找/点击副屏控件
        int displayId = runnable.requireDisplay();
        PinSingleSelect type = typePin.getValue();
        PinBoolean longTouch = getPinValue(runnable, longPin);
        Rect screenArea = DisplayUtil.getScreenArea(MainApplication.getInstance(), displayId);

        if (type.getIndex() == 4) {
            // 坐标定位直接在任务屏幕执行按下或长按。
            PinPoint point = getPinValue(runnable, pointPin);
            Point value = point.getValue();
            int pressTime = longTouch.getValue() ? 1000 : 50;
            if (GesturePacing.press(runnable, displayId, value.x, value.y, pressTime)) {
                executeNext(runnable, outPin);
            } else {
                fail(runnable);
            }
            return;
        }

        // 其余方式先定位控件，再对命中节点执行无障碍点击/长按
        NodeInfo target = findTarget(runnable, type.getIndex(), screenArea, displayId);
        if (target != null && target.node != null) {
            // 命中节点可能不可点击，向上找可用父节点，找不到退回自身
            NodeInfo usableParent = target.findUsableParent();
            AccessibilityNodeInfo clickNode = usableParent != null ? usableParent.node : target.node;
            if (clickNode != null) {
                MarkTargetFloatView.showTargetArea(target.area);
                boolean ok = longTouch.getValue() ? clickNode.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) : clickNode.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                if (ok) {
                    executeNext(runnable, outPin);
                    return;
                }
            }
        }
        fail(runnable);
    }

    // 按定位方式在活动窗口内查找第一个命中节点
    private NodeInfo findTarget(TaskRunnable runnable, int type, Rect screenArea, int displayId) {
        NodeInfo active = NodeInfo.getActiveWindow(displayId);
        if (active == null) return null;

        List<NodeInfo> children;
        switch (type) {
            case 0 -> {
                // 文本包含
                PinString text = getPinValue(runnable, textPin);
                String value = text.getValue();
                if (value == null || value.trim().isEmpty()) return null;
                children = active.findChildrenByText(value, screenArea);
            }
            case 1 -> {
                // 文本精确
                PinString text = getPinValue(runnable, textPin);
                String value = text.getValue();
                if (value == null || value.trim().isEmpty()) return null;
                children = active.findChildren(screenArea, true, n -> n.text != null && n.text.equals(value));
            }
            case 2 -> {
                // ViewId
                PinString id = getPinValue(runnable, idPin);
                String value = id.getValue();
                if (value == null || value.isEmpty()) return null;
                children = active.findChildrenById(value, screenArea);
            }
            case 3 -> children = active.findChildren(screenArea, false, n -> n.focused);
            default -> {
                return null;
            }
        }
        return children.isEmpty() ? null : children.get(0);
    }

    // 统一失败出口：记日志并走「否则」分支
    private void fail(TaskRunnable runnable) {
        runnable.addLog(MainApplication.getInstance().getString(R.string.touch_node_find_action_fail));
        executeNext(runnable, elsePin);
    }

    // 供内部针脚类读取当前定位方式
    private int getTypeValue() {
        PinSingleSelect type = typePin.getValue();
        return type.getIndex();
    }

    private static class TextShowablePin extends ShowAblePin {
        public TextShowablePin(PinBase value, int titleId) {
            super(value, titleId);
        }

        @Override
        public boolean showAble(Task context) {
            TouchNodeFindAction action = (TouchNodeFindAction) context.getAction(getOwnerId());
            int type = action.getTypeValue();
            return type == 0 || type == 1;
        }
    }

    private static class IdShowablePin extends ShowAblePin {
        public IdShowablePin(PinBase value, int titleId) {
            super(value, titleId);
        }

        @Override
        public boolean showAble(Task context) {
            TouchNodeFindAction action = (TouchNodeFindAction) context.getAction(getOwnerId());
            return action.getTypeValue() == 2;
        }
    }

    private static class PointShowablePin extends ShowAblePin {
        public PointShowablePin(PinBase value, int titleId) {
            super(value, titleId);
        }

        @Override
        public boolean showAble(Task context) {
            TouchNodeFindAction action = (TouchNodeFindAction) context.getAction(getOwnerId());
            return action.getTypeValue() == 4;
        }
    }
}
