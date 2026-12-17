package top.bogey.touch_tool.bean.action.network;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.WebSocketUtil;

// WebSocket 接收：从收件箱取一条消息，超时走「未达成」
public class WebSocketReceiveAction extends ExecuteAction {
    private final transient Pin namePin = new Pin(new PinString("default"), R.string.ws_action_name);
    private final transient Pin timeoutPin = new Pin(new PinInteger(30), R.string.ws_action_timeout, false, false, true);
    private final transient Pin textPin = new Pin(new PinString(), R.string.ws_action_message, true);
    private final transient Pin binaryPin = new Pin(new PinBoolean(), R.string.ws_action_binary_result, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public WebSocketReceiveAction() {
        super(ActionType.WS_RECEIVE);
        addPins(namePin, timeoutPin, textPin, binaryPin, elsePin);
    }

    public WebSocketReceiveAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(namePin, timeoutPin, textPin, binaryPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinString name = getPinValue(runnable, namePin);
        PinInteger timeout = getPinValue(runnable, timeoutPin);

        textPin.getValue(PinString.class).setValue("");
        binaryPin.getValue(PinBoolean.class).setValue(false);

        String key = WebSocketUtil.connectionKey(runnable, name.getValue());
        WebSocketUtil.Connection connection = WebSocketUtil.get(key);
        if (connection == null) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.ws_action_error, "连接不存在，请先连接：" + name.getValue()));
            executeNext(runnable, elsePin);
            return;
        }

        long timeoutMs = Math.max(timeout.intValue(), 0) * 1000L;
        long deadline = System.currentTimeMillis() + timeoutMs;

        // 收件箱轮询：任务被停止时 sleep 会抛中断标记，靠 isCurrentInterrupt 退出
        WebSocketUtil.Message message = connection.poll();
        while (message == null) {
            if (runnable.isCurrentInterrupt()) return;
            if (connection.getError() != null) {
                runnable.addLog(MainApplication.getInstance().getString(R.string.ws_action_error, connection.getError()));
                break;
            }
            if (System.currentTimeMillis() >= deadline) break;
            runnable.sleep(50);
            message = connection.poll();
        }

        if (message == null) {
            executeNext(runnable, elsePin);
            return;
        }

        textPin.getValue(PinString.class).setValue(message.binary ? WebSocketUtil.toBase64(message.bytes) : message.text);
        binaryPin.getValue(PinBoolean.class).setValue(message.binary);
        executeNext(runnable, outPin);
    }
}
