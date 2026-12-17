package top.bogey.touch_tool.bean.action.network;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.WebSocketUtil;

// WebSocket 发送：文本直接发，二进制把文本按 Base64 解码后发
public class WebSocketSendAction extends ExecuteAction {
    private final transient Pin namePin = new Pin(new PinString("default"), R.string.ws_action_name);
    private final transient Pin textPin = new Pin(new PinString(), R.string.ws_action_text);
    private final transient Pin binaryPin = new Pin(new PinBoolean(false), R.string.ws_action_binary, false, false, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public WebSocketSendAction() {
        super(ActionType.WS_SEND);
        addPins(namePin, textPin, binaryPin, elsePin);
    }

    public WebSocketSendAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(namePin, textPin, binaryPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinString name = getPinValue(runnable, namePin);
        PinString text = getPinValue(runnable, textPin);
        PinBoolean binary = getPinValue(runnable, binaryPin);

        String key = WebSocketUtil.connectionKey(runnable, name.getValue());
        boolean result = binary.getValue()
                ? WebSocketUtil.sendBytes(key, WebSocketUtil.fromBase64(text.getValue()))
                : WebSocketUtil.sendText(key, text.getValue());

        if (result) {
            executeNext(runnable, outPin);
        } else {
            runnable.addLog(MainApplication.getInstance().getString(R.string.ws_action_error, "连接未就绪，消息未发出：" + name.getValue()));
            executeNext(runnable, elsePin);
        }
    }
}
