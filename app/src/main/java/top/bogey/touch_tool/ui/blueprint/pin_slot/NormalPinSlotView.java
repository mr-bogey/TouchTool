package top.bogey.touch_tool.ui.blueprint.pin_slot;

import android.annotation.SuppressLint;
import android.content.Context;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.databinding.PinSlotNormalBinding;
import top.bogey.touch_tool.ui.blueprint.BlueprintLayoutCache;
import top.bogey.touch_tool.utils.DisplayUtil;

@SuppressLint("ViewConstructor")
public class NormalPinSlotView extends PinSlotView {
    private final PinSlotNormalBinding binding;

    public NormalPinSlotView(@NonNull Context context, Pin pin) {
        super(context, pin);
        binding = PinSlotNormalBinding.bind(BlueprintLayoutCache.attachPart(this, R.layout.pin_slot_normal));
        binding.getRoot().setStrokeColor(getPinColor());
    }

    @Override
    public void setLinked(boolean linked) {
        binding.getRoot().setCardBackgroundColor(linked ? getPinColor() : DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorSurfaceVariant));
        binding.getRoot().setStrokeColor(getPinColor());
    }
}
