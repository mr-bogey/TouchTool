package top.bogey.touch_tool.bean.action.image;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.CalculateAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinColor;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.ColorDistanceUtil;

public class ColorEqualAction extends CalculateAction {
    private final transient Pin firstPin = new Pin(new PinColor(), R.string.find_colors_action_template);
    private final transient Pin secondPin = new Pin(new PinColor(), R.string.find_colors_action_template);
    private final transient Pin offsetPin = new Pin(new PinInteger(5), R.string.color_equal_action_offset);
    // 距离算法：默认「通道差值」与旧版逐通道比较等价，其它算法共用同一阈值语义
    private final transient Pin distancePin = new Pin(new PinSingleSelect(R.array.color_distance_type), R.string.color_equal_action_distance, false, false, true);
    private final transient Pin resultPin = new Pin(new PinBoolean(), R.string.pin_boolean_result, true);

    public ColorEqualAction() {
        super(ActionType.COLOR_EQUAL);
        addPins(firstPin, secondPin, offsetPin, distancePin, resultPin);
    }

    public ColorEqualAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(firstPin, secondPin, offsetPin, distancePin, resultPin);
    }

    @Override
    public void calculate(TaskRunnable runnable, Pin pin) {
        PinColor first = getPinValue(runnable, firstPin);
        PinColor second = getPinValue(runnable, secondPin);
        PinNumber<?> offset = getPinValue(runnable, offsetPin);
        PinSingleSelect distanceType = distancePin.getValue(PinSingleSelect.class);

        int firstColor = first.getValue().getColor();
        int secondColor = second.getValue().getColor();
        boolean result = ColorDistanceUtil.matches(distanceType.getIndex(), firstColor, secondColor, offset.intValue());
        resultPin.getValue(PinBoolean.class).setValue(result);
    }
}
