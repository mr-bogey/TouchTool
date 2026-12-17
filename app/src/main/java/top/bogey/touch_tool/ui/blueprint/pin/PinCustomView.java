package top.bogey.touch_tool.ui.blueprint.pin;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.Editable;
import android.view.View;
import android.widget.EditText;

import androidx.annotation.NonNull;

import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinType;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.custom.ChoiceMenu;
import top.bogey.touch_tool.utils.listener.TextChangedListener;
import top.bogey.touch_tool.ui.blueprint.widget.BlueprintIconButton;

@SuppressLint("ViewConstructor")
public abstract class PinCustomView extends PinView {
    private final static Map<PinType, List<PinInfo>> PIN_INFO_MAP = PinInfo.getCustomPinInfoMap();
    private final static int[] ICON_ARRAY = new int[]{R.drawable.icon_variables, R.drawable.icon_data_array, R.drawable.icon_map};

    private Variable variable;
    protected final Map<PinType, List<PinInfo>> pinInfoMap;

    public PinCustomView(@NonNull Context context, ActionCard card, Pin pin) {
        super(context, card, pin, true);
        pinInfoMap = new LinkedHashMap<>(PIN_INFO_MAP);
        if (pin.getValue() instanceof PinObject pinObject) {
            variable = new Variable((PinObject) pinObject.copy());
        } else {
            variable = null;
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    protected void init() {
        super.init();
        MaterialButton keyTypeView = getKeyTypeView();
        if (keyTypeView != null) {
            keyTypeView.setOnClickListener(v -> {
                List<PinInfo> pinInfoList = new ArrayList<>();
                List<String> labels = new ArrayList<>();
                pinInfoMap.forEach((pinType, infoList) -> infoList.forEach(info -> {
                    labels.add(info.getTitle());
                    pinInfoList.add(info);
                }));
                ChoiceMenu.show(keyTypeView, labels, position -> {
                    PinInfo pinInfo = pinInfoList.get(position);
                    keyTypeView.setText(pinInfo.getTitle());
                    variable.setKeyPinInfo(pinInfo);
                    pin.setValue(card.getTask(), variable.getValue().copy());
                });
            });
        }

        MaterialButton valueTypeView = getValueTypeView();
        if (valueTypeView != null) {
            valueTypeView.setOnClickListener(v -> {
                List<PinInfo> pinInfoList = new ArrayList<>();
                List<String> labels = new ArrayList<>();
                pinInfoMap.forEach((pinType, infoList) -> infoList.forEach(info -> {
                    labels.add(info.getTitle());
                    pinInfoList.add(info);
                }));
                ChoiceMenu.show(valueTypeView, labels, position -> {
                    PinInfo pinInfo = pinInfoList.get(position);
                    valueTypeView.setText(pinInfo.getTitle());
                    variable.setValuePinInfo(pinInfo);
                    pin.setValue(card.getTask(), variable.getValue().copy());
                });
            });
        }

        MaterialButton typeView = getTypeView();
        if (typeView != null) {
            typeView.setOnClickListener(v -> {
                String[] array = getContext().getResources().getStringArray(R.array.pin_simple_type);
                ChoiceMenu.show(typeView, java.util.Arrays.asList(array), variable.getType().ordinal(), position -> {
                    typeView.setIconResource(ICON_ARRAY[position]);
                    typeView.setContentDescription(getContext().getString(R.string.control_type_value, array[position]));
                    variable.setType(Variable.VariableType.values()[position]);
                    pin.setValue(card.getTask(), variable.getValue().copy());
                    refreshPin();
                });
            });
        }

        EditText editText = getTitleEdit();
        editText.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                if (s.toString().equals(pin.getTitle())) return;
                pin.setTitle(s.toString());
            }
        });

        BlueprintIconButton visibleButton = getVisibleButton();
        visibleButton.setOnClickListener(v -> {
            pin.setHide(!pin.isHide());
            visibleButton.setIconResource(pin.isHide() ? R.drawable.icon_visibility_off : R.drawable.icon_visibility);
            visibleButton.setContentDescription(getContext().getString(pin.isHide() ? R.string.control_pin_show : R.string.control_pin_hide));
        });
    }

    @Override
    public void refreshPin() {
        if (pin.getValue() instanceof PinObject pinObject) {
            variable = new Variable((PinObject) pinObject.copy());
        }

        EditText editText = getTitleEdit();
        if (!editText.hasFocus()) {
            editText.setText(pin.getTitle());
        }

        MaterialButton keyTypeView = getKeyTypeView();
        if (keyTypeView != null) {
            PinInfo keyPinInfo = variable.getKeyPinInfo();
            if (keyPinInfo != null) keyTypeView.setText(keyPinInfo.getTitle());
        }

        MaterialButton typeView = getTypeView();
        if (typeView != null) {
            typeView.setIconResource(ICON_ARRAY[variable.getType().ordinal()]);
            typeView.setContentDescription(getContext().getString(R.string.control_type_value, getResources().getStringArray(R.array.pin_simple_type)[variable.getType().ordinal()]));
        }

        MaterialButton valueTypeView = getValueTypeView();
        if (valueTypeView != null) {
            valueTypeView.setVisibility(variable.getType() == Variable.VariableType.MAP ? View.VISIBLE : View.GONE);
            PinInfo valuePinInfo = variable.getValuePinInfo();
            if (valuePinInfo != null) valueTypeView.setText(valuePinInfo.getTitle());
        }

        BlueprintIconButton visibleButton = getVisibleButton();
        visibleButton.setIconResource(pin.isHide() ? R.drawable.icon_visibility_off : R.drawable.icon_visibility);
        visibleButton.setContentDescription(getContext().getString(pin.isHide() ? R.string.control_pin_show : R.string.control_pin_hide));

        super.refreshPin();
    }

    public abstract MaterialButton getKeyTypeView();

    public abstract MaterialButton getValueTypeView();

    public abstract MaterialButton getTypeView();

    public abstract EditText getTitleEdit();

    public abstract BlueprintIconButton getVisibleButton();
}
