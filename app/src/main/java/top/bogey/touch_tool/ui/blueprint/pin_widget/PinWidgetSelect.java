package top.bogey.touch_tool.ui.blueprint.pin_widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.Editable;
import android.view.LayoutInflater;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Arrays;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.databinding.PinWidgetSelectBinding;
import top.bogey.touch_tool.databinding.PinWidgetSelectOptionsBinding;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.card.InputConfigActionFloatCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.custom.ChoiceMenu;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

@SuppressLint("ViewConstructor")
public class PinWidgetSelect extends PinWidget<PinSingleSelect> {
    private final PinWidgetSelectBinding binding;

    public PinWidgetSelect(@NonNull Context context, ActionCard card, PinView pinView, PinSingleSelect pinBase, boolean custom) {
        super(context, card, pinView, pinBase, custom);
        binding = PinWidgetSelectBinding.inflate(LayoutInflater.from(context), this, true);
        init();
    }

    @Override
    protected void initBase() {
        binding.spinner.setOnClickListener(v -> {
            // 以打开时的选项为准，保留自定义选项顺序和同名项的下标。
            var options = new ArrayList<>(pinBase.getOptions());
            ChoiceMenu.show(binding.spinner, options, options.indexOf(pinBase.getValue()), position -> {
                pinBase.setValue(options.get(position));
                showSelection();
                pinView.getPin().notifyValueUpdated(card.getTask());
                // 下拉值可能决定其它针脚的显隐（如「传感器类型=翻转」才显示「翻转方向」），
                // 必须让卡片重新按 showAble 求值一遍，否则切了类型那几个针脚依旧是隐藏的
                card.onPinChanged(pinView.getPin());
            }, card instanceof InputConfigActionFloatCard);
        });
        showSelection();
    }

    // 选中值由按钮文字直接读出，只有空值需要额外说明。
    private void showSelection() {
        String text = pinBase.getValue();
        binding.spinner.setText(text);
        binding.spinner.setContentDescription(text == null || text.isEmpty()
                ? getContext().getString(R.string.control_select_option) : null);
    }

    @Override
    protected void initCustom() {
        // 只有编辑自定义选项的场景需要文本输入框。
        PinWidgetSelectOptionsBinding options = PinWidgetSelectOptionsBinding.bind(binding.editOptionsStub.inflate());
        options.editText.setText(pinBase.getOptionsString());
        options.editText.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                if (s == null || s.length() == 0) {
                    pinBase.setOptions(new ArrayList<>());
                    pinBase.setValue(null);
                } else {
                    String value = s.toString();
                    String[] split = value.split("[,，]");
                    pinBase.setOptions(new ArrayList<>(Arrays.asList(split)));
                }
                showSelection();
            }
        });
    }
}
