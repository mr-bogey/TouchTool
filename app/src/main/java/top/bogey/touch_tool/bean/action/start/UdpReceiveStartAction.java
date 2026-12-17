package top.bogey.touch_tool.bean.action.start;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;

public class UdpReceiveStartAction extends StartAction {
    private final transient Pin portPin = new NotLinkAblePin(new PinInteger(), R.string.udp_receive_start_action_port);
    private final transient Pin prefixPin = new NotLinkAblePin(new PinString(), R.string.udp_receive_start_action_prefix);
    private final transient Pin addressPin = new Pin(new PinString(), R.string.udp_receive_start_action_address, true);
    private final transient Pin contentPin = new Pin(new PinString(), R.string.udp_receive_start_action_content, true);

    public UdpReceiveStartAction() {
        super(ActionType.UDP_RECEIVE_START);
        addPins(portPin, prefixPin, addressPin, contentPin);
    }

    public UdpReceiveStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(portPin, prefixPin, addressPin, contentPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        TaskInfoSummary.UdpInfo info = TaskInfoSummary.getInstance().getUdpInfo();
        if (info == null) return;

        addressPin.getValue(PinString.class).setValue(info.address());
        contentPin.getValue(PinString.class).setValue(info.content());

        executeNext(runnable, executePin);
    }

    @Override
    public boolean ready() {
        TaskInfoSummary.UdpInfo info = TaskInfoSummary.getInstance().getUdpInfo();
        if (info == null) return false;

        int port = getPort();
        // 端口小于等于 0 视为任意端口，否则要求端口一致
        if (port > 0 && port != info.port()) return false;

        String prefix = getPrefix();
        // 前缀非空时要求内容以该前缀开头
        if (prefix != null && !prefix.isEmpty() && !info.content().startsWith(prefix)) return false;

        return true;
    }

    public int getPort() {
        return portPin.getValue(PinInteger.class).intValue();
    }

    public String getPrefix() {
        return prefixPin.getValue(PinString.class).getValue();
    }
}
