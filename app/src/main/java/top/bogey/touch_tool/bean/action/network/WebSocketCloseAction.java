package top.bogey.touch_tool.bean.action.network;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.runtime.adapter.BusinessAction;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.WebSocketUtil;

// WebSocket 关闭
public class WebSocketCloseAction extends ExecuteAction implements BusinessAction {
    private final transient Pin namePin = new Pin(new PinString("default"), R.string.ws_action_name);
    private final transient Pin codePin = new Pin(new PinInteger(1000), R.string.ws_action_close_code, false, false, true);
    private final transient Pin reasonPin = new Pin(new PinString(), R.string.ws_action_close_reason, false, false, true);

    public WebSocketCloseAction() {
        super(ActionType.WS_CLOSE);
        addPins(namePin, codePin, reasonPin);
    }

    public WebSocketCloseAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(namePin, codePin, reasonPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        executeNext(runnable, perform(runnable));
    }

    // 业务只返回出口，避免原生调度时再次递归执行后继卡片。
    @Override
    public Pin perform(TaskRunnable runnable) {
        PinString name = getPinValue(runnable, namePin);
        PinInteger code = getPinValue(runnable, codePin);
        PinString reason = getPinValue(runnable, reasonPin);

        String key = WebSocketUtil.connectionKey(runnable, name.getValue());
        WebSocketUtil.close(key, code.intValue(), reason.getValue());
        return outPin;
    }
}
