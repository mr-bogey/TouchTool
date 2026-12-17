package top.bogey.touch_tool.ui.blueprint.pin_widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.LayoutInflater;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.databinding.PinWidgetMultiSelectBinding;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.selecter.multi_select.MultiSelectPopup;

@SuppressLint("ViewConstructor")
public class PinWidgetList extends PinWidget<PinList> {
    private final PinWidgetMultiSelectBinding binding;

    public PinWidgetList(@NonNull Context context, ActionCard card, PinView pinView, PinList pinBase, boolean custom) {
        super(context, card, pinView, pinBase, custom);
        binding = PinWidgetMultiSelectBinding.inflate(LayoutInflater.from(context), this, true);
        init();
    }

    public PinWidgetList(@NonNull Context context, ActionCard card, PinView pinView, PinMultiSelect pinBase, boolean custom) {
        this(context, card, pinView, (PinList) pinBase, custom);
    }

    @Override
    protected void initBase() {
        binding.text.setText(pinBase.toString());
        binding.pickButton.setVisibility(GONE);
        if (pinBase.getSubType() == PinSubType.MULTI_SELECT) {
            binding.text.setTextColor(binding.pickButton.getTextColors());
            binding.pickButton.setVisibility(VISIBLE);
            // 与「多选下拉」统一：贴着针脚弹出勾选浮层，勾选立即生效
            binding.pickButton.setOnClickListener(v -> MultiSelectPopup.show(
                    getContext(), (PinMultiSelect) pinBase, binding.pickButton,
                    () -> { },
                    () -> {
                        binding.text.setText(pinBase.toString());
                        pinView.getPin().notifyValueUpdated(card.getTask());
                    }));
        }
    }

    @Override
    protected void initCustom() {

    }
}
