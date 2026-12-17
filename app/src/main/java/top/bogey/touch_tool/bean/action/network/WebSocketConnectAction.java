package top.bogey.touch_tool.bean.action.network;

import com.google.gson.JsonObject;

import java.util.HashMap;
import java.util.Map;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleLineString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.WebSocketUtil;
import top.bogey.touch_tool.utils.event.EventBus;
import top.bogey.touch_tool.utils.event.EventEmitter;

// WebSocket 连接：同名连接在该次任务运行内共用，任务结束时自动释放
public class WebSocketConnectAction extends ExecuteAction {
    private final transient Pin namePin = new Pin(new PinString("default"), R.string.ws_action_name);
    private final transient Pin urlPin = new Pin(new PinSingleLineString(), R.string.ws_action_url);
    private final transient Pin headerPin = new Pin(new PinMap(new PinString(), new PinString()), R.string.ws_action_header, false, false, true);
    private final transient Pin timeoutPin = new Pin(new PinInteger(10), R.string.ws_action_timeout, false, false, true);
    private final transient Pin retryPin = new Pin(new PinInteger(0), R.string.ws_action_retry, false, false, true);
    private final transient Pin successPin = new Pin(new PinBoolean(), R.string.ws_action_success, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public WebSocketConnectAction() {
        super(ActionType.WS_CONNECT);
        addPins(namePin, urlPin, headerPin, timeoutPin, retryPin, successPin, elsePin);
    }

    public WebSocketConnectAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(namePin, urlPin, headerPin, timeoutPin, retryPin, successPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinString name = getPinValue(runnable, namePin);
        PinSingleLineString url = getPinValue(runnable, urlPin);
        PinInteger timeout = getPinValue(runnable, timeoutPin);
        PinInteger retry = getPinValue(runnable, retryPin);

        Map<String, String> headers = new HashMap<>();
        PinMap headerMap = getPinValue(runnable, headerPin);
        for (Map.Entry<PinObject, PinObject> entry : headerMap.entrySet()) {
            headers.put(entry.getKey().toString(), entry.getValue().toString());
        }

        successPin.getValue(PinBoolean.class).setValue(false);

        String address = url.getValue();
        if (address == null || address.isEmpty()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.ws_action_error, "地址为空"));
            executeNext(runnable, elsePin);
            return;
        }

        String key = WebSocketUtil.connectionKey(runnable, name.getValue());
        // 任务结束（含被停止）时释放本次运行的全部连接：订阅总线按 runId 过滤（G4），不再往 runnable 挂手工监听
        String runPrefix = WebSocketUtil.runPrefix(runnable);
        String runId = runnable.getRunId();
        // 监听器在自己的回调里摘除自己，用数组持有引用避开 lambda 自引用未初始化
        EventEmitter.Listener[] holder = new EventEmitter.Listener[1];
        holder[0] = (event, args) -> {
            if (args.length >= 2 && runId.equals(args[1])) {
                WebSocketUtil.closeByPrefix(runPrefix);
                EventBus.get().off(EventBus.EVENT_TASK_FINISHED, holder[0]);
            }
        };
        EventBus.get().on(EventBus.EVENT_TASK_FINISHED, holder[0]);

        int maxRetry = Math.max(retry.intValue(), 0);
        long timeoutMs = Math.max(timeout.intValue(), 1) * 1000L;
        WebSocketUtil.Connection connection = null;
        for (int i = 0; i <= maxRetry; i++) {
            if (runnable.isCurrentInterrupt()) return;
            connection = WebSocketUtil.open(key, address, headers);

            long deadline = System.currentTimeMillis() + timeoutMs;
            while (!connection.isOpen() && connection.getError() == null
                    && !runnable.isCurrentInterrupt() && System.currentTimeMillis() < deadline) {
                runnable.sleep(50);
            }
            if (connection.isOpen()) break;
            runnable.addLog(MainApplication.getInstance().getString(R.string.ws_action_error,
                    connection.getError() == null ? "连接超时" : connection.getError()));
        }

        if (connection != null && connection.isOpen()) {
            successPin.getValue(PinBoolean.class).setValue(true);
            executeNext(runnable, outPin);
        } else {
            WebSocketUtil.closeSilently(key);
            executeNext(runnable, elsePin);
        }
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        String url = urlPin.getValue(PinSingleLineString.class).getValue();
        if (url != null && !url.isEmpty() && !url.startsWith("ws://") && !url.startsWith("wss://")) {
            result.addResult(ActionCheckResult.ResultType.ERROR, R.string.ws_action_url_invalid);
        }
    }
}
