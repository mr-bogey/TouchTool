package top.bogey.touch_tool.bean.action.start;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinVariableString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;

public class VariableChangeStartAction extends StartAction {
    // ALL_VARIABLE_ID：可选到「任意变量」；值为空表示监听任意变量变化
    private final transient Pin varPin = new NotLinkAblePin(new PinVariableString(PinSubType.ALL_VARIABLE_ID), R.string.variable_change_start_action_var);
    private final transient Pin valuePin = new Pin(new PinString(), R.string.variable_change_start_action_value, true);

    public VariableChangeStartAction() {
        super(ActionType.VARIABLE_CHANGE_START);
        addPins(varPin, valuePin);
    }

    public VariableChangeStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(varPin, valuePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        TaskInfoSummary.VariableChangeInfo info = TaskInfoSummary.getInstance().getVariableChangeInfo();
        if (info == null) return;

        valuePin.getValue(PinString.class).setValue(info.value());

        executeNext(runnable, executePin);
    }

    @Override
    public boolean ready() {
        TaskInfoSummary.VariableChangeInfo info = TaskInfoSummary.getInstance().getVariableChangeInfo();
        if (info == null) return false;

        String varId = getVarId();
        // 未选变量时监听任意变量变化
        if (varId == null || varId.isEmpty()) return true;
        return varId.equals(info.varId());
    }

    public String getVarId() {
        return varPin.getValue(PinString.class).getValue();
    }
}
