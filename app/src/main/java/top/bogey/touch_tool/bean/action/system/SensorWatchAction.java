package top.bogey.touch_tool.bean.action.system;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.sensor.SensorWaitManager;

// 传感器监听：等一次符合条件的采样，超时走「未达成」；结束时注销监听
public class SensorWatchAction extends ExecuteAction {
    private final transient Pin typePin = new NotLinkAblePin(new PinSingleSelect(R.array.sensor_watch_type), R.string.sensor_watch_action_type);
    private final transient Pin thresholdPin = new Pin(new PinFloat(), R.string.sensor_watch_action_threshold, false, false, true);
    private final transient Pin ratePin = new Pin(new PinSingleSelect(R.array.sensor_watch_rate, 2), R.string.sensor_watch_action_rate, false, false, true);
    private final transient Pin timeoutPin = new Pin(new PinInteger(30), R.string.sensor_watch_action_timeout, false, false, true);
    private final transient Pin valuesPin = new Pin(new PinList(new PinFloat()), R.string.sensor_watch_action_values, true);
    private final transient Pin accuracyPin = new Pin(new PinInteger(), R.string.sensor_watch_action_accuracy, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public SensorWatchAction() {
        super(ActionType.SENSOR_WATCH);
        addPins(typePin, thresholdPin, ratePin, timeoutPin, valuesPin, accuracyPin, elsePin);
    }

    public SensorWatchAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(typePin, thresholdPin, ratePin, timeoutPin, valuesPin, accuracyPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinSingleSelect type = typePin.getValue(PinSingleSelect.class);
        PinFloat threshold = getPinValue(runnable, thresholdPin);
        PinSingleSelect rate = ratePin.getValue(PinSingleSelect.class);
        PinInteger timeout = getPinValue(runnable, timeoutPin);

        valuesPin.getValue(PinList.class).clear();
        accuracyPin.getValue(PinInteger.class).setValue(0);

        // 同一张卡片的等待键带上本次运行标识：并行运行的同一任务互不干扰
        String key = System.identityHashCode(runnable) + ":" + getId();
        SensorWaitManager.Waiter waiter = SensorWaitManager.register(key, type.getIndex(), rate.getIndex(), threshold.getValue());

        boolean arrived = false;
        try {
            long timeoutMs = Math.max(timeout.intValue(), 0) * 1000L;
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (!waiter.isArrived()) {
                if (runnable.isCurrentInterrupt()) return;
                if (waiter.getError() != null) {
                    runnable.addLog(MainApplication.getInstance().getString(R.string.sensor_watch_action_error, waiter.getError()));
                    break;
                }
                if (System.currentTimeMillis() >= deadline) break;
                runnable.sleep(50);
            }
            arrived = waiter.isArrived();

            if (arrived) {
                for (float value : waiter.getValues()) {
                    valuesPin.getValue(PinList.class).add(new PinFloat(value));
                }
                accuracyPin.getValue(PinInteger.class).setValue(waiter.getAccuracy());
            }
        } finally {
            SensorWaitManager.unregister(key);
        }

        executeNext(runnable, arrived ? outPin : elsePin);
    }
}
