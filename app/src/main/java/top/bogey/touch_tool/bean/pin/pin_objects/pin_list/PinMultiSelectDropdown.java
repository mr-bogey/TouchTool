package top.bogey.touch_tool.bean.pin.pin_objects.pin_list;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;

// 下拉多选：值仍是 PinMultiSelect 的选项值列表，只把编辑方式换成下拉面板
public class PinMultiSelectDropdown extends PinMultiSelect {

    public PinMultiSelectDropdown() {
        super(PinSubType.MULTI_SELECT_DROPDOWN, new PinString());
    }

    public PinMultiSelectDropdown(PinObject pinObject) {
        super(PinSubType.MULTI_SELECT_DROPDOWN, pinObject);
    }

    public PinMultiSelectDropdown(JsonObject jsonObject) {
        super(jsonObject);
    }

    @Override
    public PinMultiSelectDropdown copy() {
        PinMultiSelectDropdown copy = new PinMultiSelectDropdown(getValueType());
        for (PinObject value : this) {
            copy.add((PinObject) value.copy());
        }
        copy.getSelectObjects().addAll(getSelectObjects());
        return copy;
    }
}
