package top.bogey.touch_tool.bean.action.node;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinNode;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.tree.NodeSearchUtil;
import top.bogey.touch_tool.utils.tree.ScrollerUtil;

// 容器滚动：按次数滚，或滚到内容不再变化
public class ScrollContainerAction extends ExecuteAction {
    // 「滚动到底」的循环上限，防止无限滚动
    private final static int MAX_SCROLL_TO_END = 30;

    private final transient Pin containerPin = new Pin(new PinNode(), R.string.scroll_action_container, false, false, true);
    private final transient Pin directionPin = new Pin(new PinSingleSelect(R.array.scroll_direction), R.string.scroll_action_direction);
    private final transient Pin countPin = new Pin(new PinInteger(0), R.string.scroll_action_count);
    private final transient Pin intervalPin = new Pin(new PinInteger(400), R.string.scroll_action_interval, false, false, true);
    private final transient Pin resultPin = new Pin(new PinBoolean(), R.string.scroll_action_result, true);

    public ScrollContainerAction() {
        super(ActionType.SCROLL_CONTAINER);
        addPins(containerPin, directionPin, countPin, intervalPin, resultPin);
    }

    public ScrollContainerAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(containerPin, directionPin, countPin, intervalPin, resultPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        // 按任务路由取屏：滚动与内容指纹都读目标屏
        int displayId = runnable.requireDisplay();
        PinSingleSelect direction = getPinValue(runnable, directionPin);
        PinInteger count = getPinValue(runnable, countPin);
        PinInteger interval = getPinValue(runnable, intervalPin);

        // 容器留空时自动找可滚动节点，找不到就整屏手势
        NodeInfo container;
        if (containerPin.isLinked()) {
            PinNode node = getPinValue(runnable, containerPin);
            container = node.getNodeInfo();
        } else {
            container = ScrollerUtil.findScrollableWindow(displayId);
        }

        boolean forward = direction.getIndex() == 0;
        int waitInterval = Math.max(interval.intValue(), 50);
        boolean scrolled = false;

        if (count.intValue() <= 0) {
            // 滚到底：连续两次内容指纹一致即认为到底
            long last = NodeSearchUtil.fingerprint(displayId);
            for (int i = 0; i < MAX_SCROLL_TO_END; i++) {
                if (runnable.isCurrentInterrupt()) return;
                if (!ScrollerUtil.scrollOnce(container, forward, true, displayId)) break;
                scrolled = true;
                runnable.sleep(waitInterval);
                long current = NodeSearchUtil.fingerprint(displayId);
                if (current == last) break;
                last = current;
            }
        } else {
            for (int i = 0; i < count.intValue(); i++) {
                if (runnable.isCurrentInterrupt()) return;
                if (!ScrollerUtil.scrollOnce(container, forward, true, displayId)) {
                    runnable.addLog(MainApplication.getInstance().getString(R.string.scroll_action_failed));
                    break;
                }
                scrolled = true;
                runnable.sleep(waitInterval);
            }
        }

        resultPin.getValue(PinBoolean.class).setValue(scrolled);
        executeNext(runnable, outPin);
    }
}
