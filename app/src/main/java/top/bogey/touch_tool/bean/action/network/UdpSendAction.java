package top.bogey.touch_tool.bean.action.network;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleLineString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.ThreadUtil;

public class UdpSendAction extends ExecuteAction {
    private final transient Pin addressPin = new Pin(new PinSingleLineString(), R.string.udp_send_action_address);
    private final transient Pin portPin = new Pin(new PinInteger(), R.string.udp_send_action_port);
    private final transient Pin contentPin = new Pin(new PinString(), R.string.udp_send_action_content);

    public UdpSendAction() {
        super(ActionType.UDP_SEND);
        addPins(addressPin, portPin, contentPin);
    }

    public UdpSendAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(addressPin, portPin, contentPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinString addressValue = getPinValue(runnable, addressPin);
        PinInteger portValue = getPinValue(runnable, portPin);
        PinString contentValue = getPinValue(runnable, contentPin);

        String address = addressValue.getValue();
        int port = portValue.intValue();
        String content = contentValue.getValue();

        if (address == null || address.isEmpty() || content == null || content.isEmpty()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.udp_send_action_error, "地址或内容为空"));
            executeNext(runnable, outPin);
            return;
        }
        if (port < 0 || port > 65535) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.udp_send_action_error, "端口无效"));
            executeNext(runnable, outPin);
            return;
        }

        // 发送放在后台线程，完成后唤醒任务线程继续执行
        AtomicBoolean pause = new AtomicBoolean(true);
        ThreadUtil.execute(() -> {
            DatagramSocket socket = null;
            try {
                socket = new DatagramSocket();
                byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
                DatagramPacket packet = new DatagramPacket(bytes, bytes.length, InetAddress.getByName(address), port);
                socket.send(packet);
                runnable.addLog(MainApplication.getInstance().getString(R.string.udp_send_action_success));
            } catch (IOException e) {
                AppLog.e("UDP", "发送失败", e);
                runnable.addLog(MainApplication.getInstance().getString(R.string.udp_send_action_error, e.getMessage()));
            } finally {
                if (socket != null) socket.close();
                pause.set(false);
                runnable.resume();
            }
        });

        if (pause.get()) runnable.await();
        executeNext(runnable, outPin);
    }
}
