package top.bogey.touch_tool.bean.action.node;

import com.google.gson.JsonObject;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.DisplayUtil;

public class GetViewTextAction extends ExecuteAction {
    private final transient Pin idPin = new Pin(new PinString(), R.string.get_view_text_action_id);
    private final transient Pin textPin = new Pin(new PinString(), R.string.get_view_text_action_text, true);

    public GetViewTextAction() {
        super(ActionType.GET_VIEW_TEXT);
        addPins(idPin, textPin);
    }

    public GetViewTextAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(idPin, textPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        // 按 ViewId 在活动窗口内找节点，优先取 text，没有则取 content-desc
        PinString id = getPinValue(runnable, idPin);
        String value = id.getValue();
        if (value == null || value.isEmpty()) {
            textPin.getValue(PinString.class).setValue("");
            executeNext(runnable, outPin);
            return;
        }

        NodeInfo active = NodeInfo.getActiveWindow(runnable.requireDisplay());
        if (active == null) {
            textPin.getValue(PinString.class).setValue("");
            executeNext(runnable, outPin);
            return;
        }

        List<NodeInfo> list = active.findChildrenById(value, DisplayUtil.getScreenArea(MainApplication.getInstance()));
        NodeInfo found = list.isEmpty() ? null : list.get(0);
        String text = found == null ? "" : (found.text != null ? found.text : (found.desc != null ? found.desc : ""));
        textPin.getValue(PinString.class).setValue(text);
        executeNext(runnable, outPin);
    }
}
