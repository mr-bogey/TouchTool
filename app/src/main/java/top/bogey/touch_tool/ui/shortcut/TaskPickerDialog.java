package top.bogey.touch_tool.ui.shortcut;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.ItemTaskerTaskBinding;
import top.bogey.touch_tool.databinding.ViewManualTaskListBinding;
import top.bogey.touch_tool.utils.mcp.McpToolRegistry;

// 任务选择对话框：桌面快捷方式与 Tasker 插件配置共用同一套「手动任务」列表
public class TaskPickerDialog {
    private TaskPickerDialog() {
    }

    public interface Callback {
        void onTaskSelected(Task task);
    }

    public static void show(Context context, String title, Callback callback) {
        var builder = new MaterialAlertDialogBuilder(context);
        var binding = ViewManualTaskListBinding.inflate(LayoutInflater.from(builder.getContext()));
        var dialog = builder.setTitle(title)
                .setView(binding.getRoot())
                .setNegativeButton(R.string.cancel, null)
                .create();
        bind(binding, task -> {
            dialog.dismiss();
            callback.onTaskSelected(task);
        });
        dialog.show();
    }

    // 两个入口按同一份快照绑定，点击直接返回对应任务，允许同名。
    static void bind(ViewManualTaskListBinding binding, Callback callback) {
        List<Task> tasks = selectableTasks();
        binding.empty.setVisibility(tasks.isEmpty() ? View.VISIBLE : View.GONE);
        binding.tasks.setVisibility(tasks.isEmpty() ? View.GONE : View.VISIBLE);
        binding.tasks.setAdapter(new RecyclerView.Adapter<TaskHolder>() {
            @NonNull @Override public TaskHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                return new TaskHolder(ItemTaskerTaskBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
            }

            @Override public void onBindViewHolder(@NonNull TaskHolder holder, int position) {
                Task task = tasks.get(position);
                holder.row.title.setText(titleOf(task));
                holder.itemView.setOnClickListener(v -> callback.onTaskSelected(task));
            }

            @Override public int getItemCount() { return tasks.size(); }
        });
    }

    private static final class TaskHolder extends RecyclerView.ViewHolder {
        final ItemTaskerTaskBinding row;

        TaskHolder(ItemTaskerTaskBinding row) {
            super(row.getRoot());
            this.row = row;
        }
    }

    // 无标题任务在列表和插件摘要中都用任务 ID。
    static String titleOf(Task task) {
        String title = task.getTitle();
        return title == null || title.isEmpty() ? task.getId() : title;
    }

    // 只列有手动执行入口的任务
    public static List<Task> selectableTasks() {
        List<Task> tasks = new ArrayList<>();
        for (Task task : TaskSaver.getInstance().getTasks(ManualStartAction.class)) {
            if (task == null) continue;
            if (McpToolRegistry.findStartAction(task) == null) continue;
            tasks.add(task);
        }
        return tasks;
    }
}
