package top.bogey.touch_tool.bean.action.system;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Arrays;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.sensor.InvertDetector;

/**
 * 倒立状态：读取当前姿态并写入输出针脚。
 * 姿态由 MonitorService 节流更新（约 100 毫秒一次，纯赋值不触发任务），
 * 所以「延时 2 秒后仍倒立才息屏」这类蓝图读到的是延时之后的真实姿态，而不是触发瞬间的旧值。
 */
public class InvertStateAction extends ExecuteAction {
    private final transient Pin anglePin = new NotLinkAblePin(new PinSingleSelect(R.array.invert_angle, InvertDetector.DEFAULT_ANGLE_INDEX), R.string.invert_state_action_angle);
    private final transient Pin invertPin = new Pin(new PinBoolean(), R.string.invert_state_action_invert, true);
    // 放在 invertPin 之后、degreePin（不同类型的浮点）之前：老任务恢复时新针脚取默认值，不会抢占既有布尔针脚的值
    private final transient Pin fromScreenPin = new Pin(new PinBoolean(), R.string.invert_state_action_from_screen, true);
    private final transient Pin degreePin = new Pin(new PinFloat(), R.string.invert_state_action_degree, true);

    public InvertStateAction() {
        super(ActionType.INVERT_STATE);
        addPins(anglePin, invertPin, fromScreenPin, degreePin);
    }

    public InvertStateAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(anglePin, invertPin, fromScreenPin, degreePin);
        // 老任务存档里带的是旧档位文案（选项随针脚一起序列化），按原下标换成当前文案
        refreshAngleOptions();
    }

    private void refreshAngleOptions() {
        PinSingleSelect select = anglePin.getValue(PinSingleSelect.class);
        int index = select.getIndex();
        select.setOptions(new ArrayList<>(Arrays.asList(MainApplication.getInstance().getResources().getStringArray(R.array.invert_angle))));
        select.setIndex(index);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        TaskInfoSummary summary = TaskInfoSummary.getInstance();
        TaskInfoSummary.InvertInfo info = summary.getInvertInfo();
        // 没收到过姿态（服务未启用 / 无重力传感器）时按「不是倒立」处理，偏离角给正立值
        invertPin.getValue(PinBoolean.class).setValue(info != null && info.inBand(getTriggerDegree()));
        // 最近一次触发是否来自亮屏快判：true 多为口袋/通知误亮屏，false 为亮屏期间持续倒立确认
        fromScreenPin.getValue(PinBoolean.class).setValue(summary.isInvertFromScreenOn());
        degreePin.getValue(PinFloat.class).setValue(info == null ? 180f : info.deviationDegrees());
        executeNext(runnable, outPin);
    }

    private int getTriggerDegree() {
        int index = Math.clamp(anglePin.getValue(PinSingleSelect.class).getIndex(), 0, InvertDetector.ANGLE_DEGREES.length - 1);
        return InvertDetector.ANGLE_DEGREES[index];
    }
}
