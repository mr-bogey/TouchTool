package top.bogey.touch_tool.bean.pin.pin_objects.pin_list;

import androidx.annotation.NonNull;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;

public class PinMultiSelect extends PinList {
    private transient final List<MultiSelectObject> selectObjects = new ArrayList<>();

    public PinMultiSelect(PinObject pinObject) {
        super(PinSubType.MULTI_SELECT, pinObject);
    }

    protected PinMultiSelect(PinSubType subType, PinObject pinObject) {
        super(subType, pinObject);
    }

    public PinMultiSelect(JsonObject jsonObject) {
        super(jsonObject);
    }

    // 历史和剪贴板需要保持精确类型与临时选项，恢复后仍可用原多选控件编辑。
    @Override
    public PinMultiSelect copy() {
        PinMultiSelect copy = new PinMultiSelect(getValueType());
        for (PinObject value : this) copy.add((PinObject) value.copy());
        copy.selectObjects.addAll(selectObjects);
        return copy;
    }

    public void addSelectObject(MultiSelectObject object) {
        selectObjects.add(object);
    }

    public List<MultiSelectObject> getSelectObjects() {
        return selectObjects;
    }

    public void resetSelectObjects() {
        selectObjects.clear();
    }

    @NonNull
    @Override
    public String toString() {
        StringBuilder builder = new StringBuilder();
        for (PinObject object : this) {
            Object value = null;
            if (object instanceof PinString pinString) {
                value = pinString.getValue();
            } else if (object instanceof PinNumber<?> pinNumber) {
                value = pinNumber.getValue();
            }
            for (PinMultiSelect.MultiSelectObject selectObject : selectObjects) {
                if (selectObject.value().equals(value)) {
                    builder.append(selectObject.title()).append("\n");
                }
            }
        }
        return builder.toString().trim();
    }

    public record MultiSelectObject(String title, String description, Object value) {
    }
}
