package top.bogey.touch_tool.ui.tool.model_manager;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.LayoutInflater;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.model.OcrModelConfig;
import top.bogey.touch_tool.databinding.DialogOcrParamsBinding;

// OCR 检测参数编辑：三个值都在 (0, 上限] 内才允许保存
@SuppressLint("ViewConstructor")
public class OcrParamsDialog extends FrameLayout {
    private final DialogOcrParamsBinding binding;

    public OcrParamsDialog(@NonNull Context context, OcrModelConfig config) {
        super(context);
        binding = DialogOcrParamsBinding.inflate(LayoutInflater.from(context), this, true);
        binding.detThreshold.setText(String.valueOf(config.getDetThreshold()));
        binding.boxScore.setText(String.valueOf(config.getBoxScore()));
        binding.unclip.setText(String.valueOf(config.getUnclipRatio()));
    }

    // 校验并写回配置；返回值表示是否可以保存
    public boolean applyTo(OcrModelConfig config) {
        Float detThreshold = parse(binding.detThresholdBox, binding.detThreshold, 1f);
        Float boxScore = parse(binding.boxScoreBox, binding.boxScore, 1f);
        Float unclip = parse(binding.unclipBox, binding.unclip, 10f);
        if (detThreshold == null || boxScore == null || unclip == null) return false;

        config.setDetThreshold(detThreshold);
        config.setBoxScore(boxScore);
        config.setUnclipRatio(unclip);
        return true;
    }

    private Float parse(TextInputLayout box, TextInputEditText edit, float max) {
        String text = edit.getText() == null ? "" : edit.getText().toString().trim();
        try {
            float value = Float.parseFloat(text);
            if (value <= 0f || value > max) {
                box.setError(getContext().getString(R.string.ocr_params_invalid, max));
                return null;
            }
            box.setError(null);
            return value;
        } catch (NumberFormatException e) {
            box.setError(getContext().getString(R.string.ocr_params_invalid, max));
            return null;
        }
    }
}
