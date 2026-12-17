package top.bogey.touch_tool.ui.custom.dialog;

import android.content.Context;
import android.text.Editable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.save.TagSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.DialogCreateTaskBinding;
import top.bogey.touch_tool.databinding.ViewTagListItemBinding;
import top.bogey.touch_tool.ui.recorder.RecorderFloatView;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.TagNameUtil;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;

public class EditTaskDialog extends MaterialAlertDialogBuilder {
    private final DialogCreateTaskBinding binding;
    private final List<String> selectedTags = new ArrayList<>();
    private BooleanResultCallback callback;

    public EditTaskDialog(@NonNull Context context, Task task) {
        super(context);

        binding = DialogCreateTaskBinding.inflate(LayoutInflater.from(context), null, false);
        setView(binding.getRoot());

        binding.titleEdit.setText(task.getTitle());
        binding.desEdit.setText(task.getDescription());

        binding.recordButton.setOnClickListener(v -> new RecorderFloatView(getContext(), result -> {
            if (result == null) return;
            for (Action action : result.getActions()) {
                task.addAction(action);
            }
        }).show());
        binding.recordButton.setVisibility(task.getActions().isEmpty() ? View.VISIBLE : View.GONE);

        binding.addTagBtn.setOnClickListener(v -> AppUtil.showEditDialog(context, R.string.task_tag_add, "", result -> {
            if (result == null) return;
            String tag = result.trim();
            if (!TagNameUtil.check(context, tag)) return;
            // 重名不再新增芯片，直接把已有标签勾上
            if (!TagSaver.getInstance().addTag(tag)) {
                checkExistChip(tag);
                return;
            }
            createChip(tag);
        }));

        List<String> tags = TagSaver.getInstance().getTags();

        List<String> currTags = task.getTags();
        if (currTags != null) {
            for (String tag : currTags) {
                if (tags.contains(tag)) selectedTags.add(tag);
            }
        }

        for (String tag : tags) {
            createChip(tag);
        }

        setPositiveButton(R.string.enter, (dialog, which) -> {
            dialog.dismiss();
            if (getTitle().isEmpty()) {
                callback.onResult(false);
                return;
            }
            task.setTitle(getTitle());
            task.setDescription(getDescription());
            task.setTags(selectedTags);
            callback.onResult(true);
        });

        setNegativeButton(R.string.cancel, (dialog, which) -> {
            dialog.dismiss();
            callback.onResult(false);
        });
    }

    @Override
    public AlertDialog show() {
        AlertDialog dialog = super.show();
        binding.titleEdit.postDelayed(() -> {
            binding.titleEdit.requestFocus();
            binding.titleEdit.selectAll();
            InputMethodManager imm = (InputMethodManager) dialog.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            imm.showSoftInput(binding.titleEdit, 0);
        }, 100);
        return dialog;
    }

    public void setCallback(BooleanResultCallback callback) {
        this.callback = callback;
    }

    private String getTitle() {
        Editable text = binding.titleEdit.getText();
        if (text != null && text.length() > 0) return text.toString();
        return "";
    }

    private String getDescription() {
        Editable text = binding.desEdit.getText();
        if (text != null && text.length() > 0) return text.toString();
        return "";
    }

    // 重名时勾选已有芯片，避免出现两个同名标签
    private void checkExistChip(String tag) {
        for (int i = 0; i < binding.tagBox.getChildCount(); i++) {
            View child = binding.tagBox.getChildAt(i);
            if (child instanceof Chip chip && tag.contentEquals(chip.getText())) {
                chip.setChecked(true);
                selectedTags.add(tag);
                return;
            }
        }
        Toast.makeText(getContext(), R.string.tag_exists, Toast.LENGTH_SHORT).show();
    }

    private void createChip(String tag) {
        ViewTagListItemBinding itemBinding = ViewTagListItemBinding.inflate(LayoutInflater.from(getContext()), binding.tagBox, true);
        Chip chip = itemBinding.getRoot();

        chip.setText(tag);
        chip.setChecked(selectedTags.contains(tag));

        chip.setOnClickListener(v -> {
            if (!selectedTags.remove(tag)) {
                selectedTags.add(tag);
            }
        });
    }
}
