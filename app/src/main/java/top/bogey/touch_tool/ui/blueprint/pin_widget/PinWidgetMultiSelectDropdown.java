package top.bogey.touch_tool.ui.blueprint.pin_widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.LayoutInflater;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelectDropdown;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.databinding.PinWidgetMultiSelectDropdownBinding;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.selecter.multi_select.MultiSelectPopup;

@SuppressLint("ViewConstructor")
public class PinWidgetMultiSelectDropdown extends PinWidget<PinMultiSelectDropdown> {
    private final PinWidgetMultiSelectDropdownBinding binding;

    public PinWidgetMultiSelectDropdown(@NonNull Context context, ActionCard card, PinView pinView,
                                        PinMultiSelectDropdown pinBase, boolean custom) {
        super(context, card, pinView, pinBase, custom);
        binding = PinWidgetMultiSelectDropdownBinding.inflate(LayoutInflater.from(context), this, true);
        init();
    }

    @Override
    protected void initBase() {
        // 贴着针脚弹出勾选浮层；和普通多选共用同一套交互
        binding.field.setOnClickListener(v -> showPopup());
        refreshFieldText();
    }

    @Override
    protected void initCustom() {
    }

    @Override
    public void refreshValue() {
        refreshFieldText();
    }

    private void refreshFieldText() {
        List<PinMultiSelect.MultiSelectObject> selected = getSelectedObjects();
        if (selected.isEmpty()) {
            binding.field.setText(R.string.multi_select_all);
            return;
        }
        StringBuilder builder = new StringBuilder();
        for (PinMultiSelect.MultiSelectObject object : selected) {
            if (builder.length() > 0) builder.append('、');
            builder.append(object.title());
        }
        binding.field.setText(builder);
    }

    private List<PinMultiSelect.MultiSelectObject> getSelectedObjects() {
        List<PinMultiSelect.MultiSelectObject> result = new ArrayList<>();
        for (PinMultiSelect.MultiSelectObject object : pinBase.getSelectObjects()) {
            for (PinObject value : pinBase) {
                if (sameValue(object.value(), value)) {
                    result.add(object);
                    break;
                }
            }
        }
        return result;
    }

    private static boolean sameValue(Object selectValue, PinObject value) {
        if (value instanceof PinString pinString) return selectValue.equals(pinString.getValue());
        if (value instanceof PinNumber<?> pinNumber) return selectValue.equals(pinNumber.getValue());
        return false;
    }

    private void showPopup() {
        MultiSelectPopup.show(getContext(), pinBase, binding.field,
                () -> { },
                () -> {
                    refreshFieldText();
                    pinView.getPin().notifyValueUpdated(card.getTask());
                });
    }
}
