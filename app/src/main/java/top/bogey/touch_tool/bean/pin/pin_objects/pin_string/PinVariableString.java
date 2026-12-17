package top.bogey.touch_tool.bean.pin.pin_objects.pin_string;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;

public class PinVariableString extends PinString {

    public PinVariableString() {
        super(PinSubType.VARIABLE_ID);
    }

    public PinVariableString(PinSubType subType) {
        super(subType);
    }

    public PinVariableString(JsonObject jsonObject) {
        super(jsonObject);
    }
}
