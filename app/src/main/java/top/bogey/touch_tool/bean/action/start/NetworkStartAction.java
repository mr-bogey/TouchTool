package top.bogey.touch_tool.bean.action.start;

import com.google.gson.JsonObject;

import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.AppUtil;

public class NetworkStartAction extends StartAction {
    private final transient Pin statePin = new Pin(new PinList(new PinString()), R.string.network_start_action_state, true);
    // 空表示不限制；填写后仅在该 WiFi 已连接时触发，用来实现「连接指定 WiFi 后执行」
    private final transient Pin wifiFilterPin = new NotLinkAblePin(new PinString(), R.string.network_start_action_wifi_filter);
    // 上一次成功匹配的 SSID，用来让带过滤的触发器只在「连上目标 WiFi」的那次事件执行
    private transient String lastWifiSsid;

    public NetworkStartAction() {
        super(ActionType.NETWORK_START);
        addPins(statePin, wifiFilterPin);
    }

    public NetworkStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(statePin, wifiFilterPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        PinList states = statePin.getValue();
        List<TaskInfoSummary.NotworkState> networkState = TaskInfoSummary.getInstance().getNetworkState();
        states.clear();
        if (networkState != null) {
            for (TaskInfoSummary.NotworkState state : networkState) {
                states.add(new PinString(state.name()));
            }
        }
        executeNext(runnable, executePin);
    }

    @Override
    public boolean ready() {
        String filter = AppUtil.normalizeSsid(wifiFilterPin.getValue(PinString.class).getValue());
        if (filter.isEmpty()) return true;
        // 指定 WiFi 时必须是 WIFI 网络且当前 SSID 匹配；断开事件里可能还留着旧 SSID，靠网络状态排除
        TaskInfoSummary summary = TaskInfoSummary.getInstance();
        List<TaskInfoSummary.NotworkState> states = summary.getNetworkState();
        if (states == null || !states.contains(TaskInfoSummary.NotworkState.WIFI)) {
            lastWifiSsid = null;
            return false;
        }
        TaskInfoSummary.WifiInfo info = summary.getWifiInfo();
        String current = info == null ? "" : AppUtil.normalizeSsid(info.wifiName());
        if (!filter.equals(current)) {
            // 连到别的 WiFi 时清掉记录，之后切回目标 WiFi 仍能触发
            lastWifiSsid = null;
            return false;
        }
        if (current.equals(lastWifiSsid)) return false;
        lastWifiSsid = current;
        return true;
    }
}
