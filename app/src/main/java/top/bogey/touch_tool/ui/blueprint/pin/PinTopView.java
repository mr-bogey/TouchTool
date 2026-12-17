package top.bogey.touch_tool.ui.blueprint.pin;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.databinding.PinTopBinding;
import top.bogey.touch_tool.ui.blueprint.BlueprintLayoutCache;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import android.view.View;
import top.bogey.touch_tool.ui.blueprint.widget.BlueprintIconButton;

@SuppressLint("ViewConstructor")
public class PinTopView extends PinView {
    private final PinTopBinding binding;

    public PinTopView(@NonNull Context context, ActionCard card, Pin pin) {
        super(context, card, pin, false);

        binding = PinTopBinding.bind(BlueprintLayoutCache.attachPart(this, R.layout.pin_top));
        init();
    }

    @Override
    public ViewGroup getSlotBox() {
        return binding.pinSlotBox;
    }

    @Override
    public TextView getTitleView() {
        return binding.title;
    }

    @Override
    public View getDragButton() {
        return binding.dragButton;
    }

    @Override
    public View getRemoveButton() {
        return binding.removeButton;
    }

    @Override
    public ViewGroup getWidgetBox() {
        return binding.pinBox;
    }

    @Override
    public BlueprintIconButton getCopyAndPasteButton() {
        return null;
    }
}
