package top.bogey.touch_tool.ui.blueprint.pin;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.google.android.material.button.MaterialButton;

import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.databinding.PinLeftCustomBinding;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import android.view.View;
import top.bogey.touch_tool.ui.blueprint.widget.BlueprintIconButton;

@SuppressLint("ViewConstructor")
public class PinLeftCustomView extends PinCustomView {
    private final PinLeftCustomBinding binding;

    public PinLeftCustomView(@NonNull Context context, ActionCard card, Pin pin) {
        super(context, card, pin);
        binding = PinLeftCustomBinding.inflate(LayoutInflater.from(context), this, true);
        init();
    }

    @Override
    public MaterialButton getKeyTypeView() {
        return binding.keySlot;
    }

    @Override
    public MaterialButton getValueTypeView() {
        return binding.valueSlot;
    }

    @Override
    public MaterialButton getTypeView() {
        return binding.typeSpinner;
    }

    @Override
    public EditText getTitleEdit() {
        return binding.title;
    }

    @Override
    public BlueprintIconButton getVisibleButton() {
        return binding.visibleButton;
    }

    @Override
    public View getRemoveButton() {
        return binding.removeButton;
    }

    @Override
    public ViewGroup getSlotBox() {
        return binding.pinSlotBox;
    }

    @Override
    public TextView getTitleView() {
        return null;
    }

    @Override
    public ViewGroup getWidgetBox() {
        return binding.pinBox;
    }

    @Override
    public BlueprintIconButton getCopyAndPasteButton() {
        return null;
    }

    @Override
    public void refreshPin() {
        super.refreshPin();
        binding.pinBox.setVisibility(pin.isLinked() ? GONE : VISIBLE);
    }
}
