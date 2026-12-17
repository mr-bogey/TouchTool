package top.bogey.touch_tool.bean.action.start;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;

public class HttpServerStartAction extends StartAction {
    private final transient Pin portPin = new NotLinkAblePin(new PinInteger(), R.string.http_server_start_action_port);
    private final transient Pin prefixPin = new NotLinkAblePin(new PinString(), R.string.http_server_start_action_prefix);
    private final transient Pin tokenPin = new NotLinkAblePin(new PinString(), R.string.http_server_start_action_token);
    private final transient Pin methodPin = new Pin(new PinString(), R.string.http_server_start_action_method, true);
    private final transient Pin pathPin = new Pin(new PinString(), R.string.http_server_start_action_path, true);
    private final transient Pin headerPin = new Pin(new PinMap(new PinString(), new PinString()), R.string.http_server_start_action_header, true);
    private final transient Pin bodyPin = new Pin(new PinString(), R.string.http_server_start_action_body, true);

    public HttpServerStartAction() {
        super(ActionType.HTTP_SERVER_START);
        addPins(portPin, prefixPin, tokenPin, methodPin, pathPin, headerPin, bodyPin);
    }

    public HttpServerStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(portPin, prefixPin, tokenPin, methodPin, pathPin, headerPin, bodyPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        TaskInfoSummary.PendingHttpRequest info = TaskInfoSummary.getInstance().getHttpServerInfo();
        if (info == null) return;

        methodPin.getValue(PinString.class).setValue(info.method);
        pathPin.getValue(PinString.class).setValue(info.path);

        PinMap headerMap = headerPin.getValue(PinMap.class);
        headerMap.clear();
        info.headers.forEach((k, v) -> headerMap.put(new PinString(k), new PinString(v)));

        bodyPin.getValue(PinString.class).setValue(info.body);

        executeNext(runnable, executePin);
    }

    @Override
    public boolean ready() {
        TaskInfoSummary.PendingHttpRequest info = TaskInfoSummary.getInstance().getHttpServerInfo();
        if (info == null) return false;

        int port = getPort();
        // 端口大于 0 时要求一致
        if (port > 0 && port != info.port) return false;

        String prefix = getPrefix();
        // 路径前缀非空时要求路径以该前缀开头
        if (prefix != null && !prefix.isEmpty() && !info.path.startsWith(prefix)) return false;

        String token = getToken();
        // 鉴权 token 非空时校验请求头 Token
        if (token != null && !token.isEmpty()) {
            String headerToken = info.headers.get("Token");
            if (!token.equals(headerToken)) return false;
        }

        return true;
    }

    public int getPort() {
        return portPin.getValue(PinInteger.class).intValue();
    }

    public String getPrefix() {
        return prefixPin.getValue(PinString.class).getValue();
    }

    public String getToken() {
        return tokenPin.getValue(PinString.class).getValue();
    }
}
