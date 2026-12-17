package top.bogey.touch_tool.ui.blueprint.picker;

import android.content.Context;
import android.text.Editable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textview.MaterialTextView;

import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.image.ImageMatchPins;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.databinding.FloatPickerImageSettingsBinding;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.callback.ResultCallback;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

// 在原悬浮窗内编辑本次识别的参数，避免另外弹窗挡住屏幕。
final class ImagePreviewSettings {
    private final FloatPickerImageSettingsBinding binding;
    private final Context context;
    private final ResultCallback<ImageMatchPins.Preview> onClose;
    private ImageMatchPins.Preview draft;
    private ImageMatchPins.Mode mode;

    ImagePreviewSettings(FloatPickerImageSettingsBinding binding, ImageMatchPins source,
                         ResultCallback<ImageMatchPins.Preview> onClose) {
        this.binding = binding;
        this.context = binding.getRoot().getContext();
        this.onClose = onClose;
        // 数字输入默认开启水平滚动，居中显示三位数时按控件实际宽度排版。
        binding.thresholdInput.setHorizontallyScrolling(false);
        binding.restoreButton.setOnClickListener(v -> edit(new ImageMatchPins.Preview(source), mode));
        binding.cancelButton.setOnClickListener(v -> close(null));
        binding.applyButton.setOnClickListener(v -> apply());
        binding.decreaseButton.setOnClickListener(v -> step(-1));
        binding.increaseButton.setOnClickListener(v -> step(1));
        binding.thresholdInput.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            apply();
            return true;
        });
        binding.thresholdInput.addTextChangedListener(new TextChangedListener() {
            @Override public void afterTextChanged(Editable text) {
                binding.thresholdError.setVisibility(View.GONE);
            }
        });
    }

    // 重新加载参数时保留用户正在测试的方式。
    void edit(ImageMatchPins.Preview values, ImageMatchPins.Mode mode) {
        this.mode = mode;
        draft = values;
        draft.select(mode);
        binding.modeTitle.setText(mode == ImageMatchPins.Mode.LEGACY ? context.getString(R.string.vision_legacy)
                : context.getResources().getStringArray(R.array.vision_modes)[mode.ordinal()]);
        binding.thresholdInput.setText(String.valueOf(draft.resolve().similarity()));
        refreshOptions();
    }

    // 允许编辑过程中临时留空，提交时再检查取值范围。
    private int threshold() {
        try {
            return Integer.parseInt(binding.thresholdInput.getText().toString());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // 每次调整一个百分点。
    private void step(int delta) {
        int value = threshold();
        if (value < 0) value = draft.resolve().similarity();
        binding.thresholdInput.setText(String.valueOf(Math.max(0, Math.min(100, value + delta))));
        binding.thresholdInput.setSelection(binding.thresholdInput.length());
    }

    // 无效阈值不触发测试，也不修改已应用的设置。
    private void apply() {
        int value = threshold();
        if (value < 0 || value > 100) {
            binding.thresholdError.setVisibility(View.VISIBLE);
            return;
        }
        draft.setThreshold(value);
        close(draft);
    }

    // 先收起键盘，避免把输入法截进下一次测试画面。
    private void close(ImageMatchPins.Preview result) {
        InputMethodManager ime = context.getSystemService(InputMethodManager.class);
        if (ime != null) ime.hideSoftInputFromWindow(binding.thresholdInput.getWindowToken(), 0);
        binding.thresholdInput.clearFocus();
        onClose.onResult(result);
    }

    // 按卡片的针脚条件重建可选项，暂时隐藏的控件保留草稿值。
    private void refreshOptions() {
        binding.optionRows.removeAllViews();
        for (Pin pin : draft.visibleOptions()) {
            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setTag(pin.getTitleId());
            binding.optionRows.addView(row);
            MaterialTextView label = new MaterialTextView(context);
            label.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium);
            label.setText(pin.getTitleId());
            row.addView(label, (int) DisplayUtil.dp2px(context, 68), LinearLayout.LayoutParams.WRAP_CONTENT);
            if (pin.getValue() instanceof PinSingleSelect choice) {
                List<String> names = choice.getOptions();
                if (names.size() > 4) row = nextLine();
                for (int i = 0; i < names.size(); i++) {
                    int index = i;
                    option(row, names.get(i), choice.getIndex() == i).setOnClickListener(v -> {
                        choice.setIndex(index);
                        refreshOptions();
                    });
                }
            } else if (pin.getValue() instanceof PinInteger level) {
                label.setText(R.string.vision_preview_level);
                if (mode == ImageMatchPins.Mode.LEGACY) row = nextLine();
                int zero = mode == ImageMatchPins.Mode.LEGACY ? R.string.vision_preview_by_switch : R.string.vision_preview_auto;
                for (int i = 0; i <= 4; i++) {
                    int index = i;
                    String name = i == 0 ? context.getString(zero) : String.valueOf(i);
                    option(row, name, level.intValue() == i).setOnClickListener(v -> {
                        level.setValue(index);
                        refreshOptions();
                    });
                }
            } else if (pin.getValue() instanceof PinBoolean enabled) {
                MaterialSwitch toggle = new MaterialSwitch(context);
                toggle.setContentDescription(pin.getTitle());
                toggle.setChecked(enabled.getValue());
                toggle.setOnCheckedChangeListener((v, checked) -> enabled.setValue(checked));
                row.addView(toggle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            } else if (pin.getValue() instanceof PinMultiSelect scales) {
                addScales(row, scales);
            }
        }
    }

    // 比例可同时选择多个，留空沿用当前方式的默认搜索范围。
    private void addScales(LinearLayout row, PinMultiSelect scales) {
        MaterialTextView hint = new MaterialTextView(context);
        hint.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelSmall);
        hint.setText(switch (mode) {
            case MULTI -> R.string.vision_preview_multi_default;
            case LEGACY -> R.string.vision_preview_old_default;
            default -> R.string.vision_preview_custom_default;
        });
        row.addView(hint);
        LinearLayout buttons = nextLine();
        for (PinMultiSelect.MultiSelectObject item : scales.getSelectObjects()) {
            PinInteger value = new PinInteger((Integer) item.value());
            MaterialButton button = option(buttons, item.title(), scales.contains(value));
            button.setOnClickListener(v -> {
                if (!scales.remove(value)) scales.add(value);
                button.setChecked(scales.contains(value));
            });
        }
    }

    // 较多选项单独占一行，保证窄屏文字完整。
    private LinearLayout nextLine() {
        LinearLayout buttons = new LinearLayout(context);
        binding.optionRows.addView(buttons);
        return buttons;
    }

    // 使用与范围选择相同的选中样式。
    private MaterialButton option(LinearLayout row, String title, boolean checked) {
        MaterialButton button = (MaterialButton) LayoutInflater.from(context)
                .inflate(R.layout.item_image_preview_option, row, false);
        button.setText(title);
        button.setChecked(checked);
        row.addView(button);
        return button;
    }
}
