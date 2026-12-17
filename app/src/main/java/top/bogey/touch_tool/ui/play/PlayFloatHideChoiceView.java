package top.bogey.touch_tool.ui.play;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.LayoutInflater;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.databinding.FloatPlayHideChoiceBinding;
import top.bogey.touch_tool.databinding.ItemDialogChoiceBinding;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.callback.ResultCallback;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

@SuppressLint("ViewConstructor")
public class PlayFloatHideChoiceView extends FrameLayout implements FloatInterface {

    public PlayFloatHideChoiceView(@NonNull Context context, ResultCallback<Integer> callback) {
        super(context);
        FloatPlayHideChoiceBinding binding = FloatPlayHideChoiceBinding.inflate(LayoutInflater.from(context), this, true);

        binding.closeButton.setOnClickListener(v -> dismiss());

        // 沿用弹窗选择行，末项「手动选择」是打开本面板的入口，不可递归选择。
        String[] strings = getResources().getStringArray(R.array.manual_play_hide_type);
        for (int i = 0; i < strings.length - 1; i++) {
            var button = ItemDialogChoiceBinding.inflate(LayoutInflater.from(context), binding.buttonBox, false).getRoot();
            button.setText(strings[i]);
            button.setTag(i);
            binding.buttonBox.addView(button);
            button.setFocusable(true);

            button.setOnClickListener(v -> {
                callback.onResult((Integer) button.getTag());
                dismiss();
            });
        }
    }

    @Override
    public void show() {
        FloatWindow.with(MainApplication.getInstance().getService())
                .setTag(PlayFloatHideChoiceView.class.getName())
                .setLayout(this)
                .setLocation(EAnchor.CENTER, 0, 0)
                .setSpecial(true)
                .show();
    }

    @Override
    public void dismiss() {
        FloatWindow.dismiss(PlayFloatHideChoiceView.class.getName());
    }
}
