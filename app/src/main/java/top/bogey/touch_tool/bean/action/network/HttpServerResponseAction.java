package top.bogey.touch_tool.bean.action.network;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;

/**
 * 服务器响应节点：对当前待响应的 HTTP 请求写入状态码、Content-Type 与响应体（2-way 语义）。
 */
public class HttpServerResponseAction extends ExecuteAction {
    private final transient Pin codePin = new Pin(new PinInteger(200), R.string.http_server_response_action_code);
    private final transient Pin contentTypePin = new Pin(new PinString(), R.string.http_server_response_action_content_type);
    private final transient Pin bodyPin = new Pin(new PinString(), R.string.http_server_response_action_body);

    public HttpServerResponseAction() {
        super(ActionType.HTTP_SERVER_RESPONSE);
        addPins(codePin, contentTypePin, bodyPin);
    }

    public HttpServerResponseAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(codePin, contentTypePin, bodyPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        TaskInfoSummary.PendingHttpRequest info = TaskInfoSummary.getInstance().getHttpServerInfo();
        if (info == null) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.http_server_response_action_no_request));
            executeNext(runnable, outPin);
            return;
        }

        PinInteger codeValue = getPinValue(runnable, codePin);
        PinString contentTypeValue = getPinValue(runnable, contentTypePin);
        PinString bodyValue = getPinValue(runnable, bodyPin);

        int code = codeValue.intValue();
        String contentType = contentTypeValue.getValue();
        String body = bodyValue.getValue();
        if (contentType == null || contentType.isEmpty()) contentType = "text/plain; charset=utf-8";
        if (body == null) body = "";

        // 写入响应后唤醒阻塞中的服务器线程
        info.respond(code, contentType, body);
        executeNext(runnable, outPin);
    }
}
