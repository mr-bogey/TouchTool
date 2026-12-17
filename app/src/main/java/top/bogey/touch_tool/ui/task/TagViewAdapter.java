package top.bogey.touch_tool.ui.task;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.TagSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.ViewTagManageItemBinding;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.TagNameUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.ui.IDragAbleRecycleViewAdapter;

public class TagViewAdapter extends RecyclerView.Adapter<TagViewAdapter.ViewHolder> implements IDragAbleRecycleViewAdapter {

    private final TaskView taskView;
    private final List<Task> selectedTasks;
    private final Set<String> selectedTags = new HashSet<>();
    private final List<String> tags = new ArrayList<>();

    // 复用后台准备好的任务，只有所有任务都带的标签才勾选。
    public TagViewAdapter(TaskView taskView, List<Task> tasks) {
        this.taskView = taskView;
        selectedTasks = tasks;
        tags.addAll(TagSaver.getInstance().getTags());
        if (!tasks.isEmpty()) selectedTags.addAll(tasks.get(0).getTags());
        for (int i = 1; i < tasks.size() && !selectedTags.isEmpty(); i++) {
            selectedTags.retainAll(tasks.get(i).getTags());
        }
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(ViewTagManageItemBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.refresh(tags.get(position));
    }

    @Override
    public int getItemCount() {
        return tags.size();
    }

    public void addTag(String tag) {
        tags.add(tag);
        notifyItemInserted(tags.size() - 1);
    }

    @Override
    public void swap(int from, int to) {
        tags.add(to, tags.remove(from));
        notifyItemMoved(from, to);
        TagSaver.getInstance().setTags(tags);
        taskView.resetTags();
    }

    public class ViewHolder extends RecyclerView.ViewHolder {
        private final ViewTagManageItemBinding binding;
        private final Context context;

        public ViewHolder(@NonNull ViewTagManageItemBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            context = binding.getRoot().getContext();

            binding.tagChip.setCheckable(taskView.selecting);

            // 芯片本体：非选择模式跳到分类，选择模式给选中任务打标签/去标签
            binding.tagChip.setOnClickListener(v -> {
                int index = getBindingAdapterPosition();
                if (index < 0 || index >= tags.size()) return;
                String tag = tags.get(index);
                if (taskView.selecting) {
                    if (selectedTags.remove(tag)) {
                        for (Task task : selectedTasks) {
                            task.removeTag(tag);
                            task.save();
                        }
                    } else {
                        selectedTags.add(tag);
                        for (Task task : selectedTasks) {
                            task.addTag(tag);
                            task.save();
                        }
                    }
                    notifyItemChanged(index);
                } else {
                    taskView.gotoTargetTag(tag);
                }
            });

            // 两个独立入口：重命名、删除（删除沿用原有确认流程）
            binding.renameButton.setOnClickListener(v -> {
                int index = getBindingAdapterPosition();
                if (index < 0 || index >= tags.size()) return;
                renameTag(tags.get(index));
            });
            binding.deleteButton.setOnClickListener(v -> {
                int index = getBindingAdapterPosition();
                if (index < 0 || index >= tags.size()) return;
                deleteTag(tags.get(index));
            });
        }

        // 重命名：先校验名字，撞上已有标签时先确认合并再执行
        private void renameTag(String oldTag) {
            AppUtil.showEditDialog(context, R.string.tag_rename, oldTag, result -> {
                if (result == null) return;
                String newTag = result.trim();
                if (newTag.equals(oldTag)) return;
                if (newTag.equals(context.getString(R.string.tag_empty))) {
                    Toast.makeText(context, R.string.tag_reserved, Toast.LENGTH_SHORT).show();
                    return;
                }
                if (!TagNameUtil.check(context, newTag)) return;

                int index = tags.indexOf(oldTag);
                if (index < 0) return;
                if (tags.contains(newTag)) {
                    // 合并会改动多个任务，先让用户确认
                    AppUtil.showDialog(context, context.getString(R.string.tag_merge_tips, newTag), merged -> {
                        if (merged) applyRename(oldTag, newTag, index, true);
                    });
                } else {
                    applyRename(oldTag, newTag, index, false);
                }
            });
        }

        // 改名落库：TagSaver 负责列表、排序键与任务/变量里的标签，这里只更新芯片
        private void applyRename(String oldTag, String newTag, int index, boolean merged) {
            TagSaver.getInstance().renameTag(oldTag, newTag);
            if (merged) {
                if (tags.remove(oldTag)) notifyItemRemoved(index);
            } else {
                tags.set(index, newTag);
                notifyItemChanged(index);
            }
            if (selectedTags.remove(oldTag)) selectedTags.add(newTag);
            taskView.resetTags();
        }

        // 删除前算影响面：任务数要含子任务与任务内变量，遍历放后台线程
        private void deleteTag(String tag) {
            ThreadUtil.execute(() -> {
                int count = 0;
                for (Task task : TaskSaver.getInstance().getTasks()) {
                    if (task.getUsedTags().contains(tag)) count++;
                }
                int finalCount = count;
                AppUtil.runOnUiThread(() -> AppUtil.showDialog(context,
                        finalCount > 0 ? context.getString(R.string.tag_remove_tips, finalCount) : context.getString(R.string.tag_remove),
                        result -> {
                            if (!result) return;
                            int index = tags.indexOf(tag);
                            TagSaver.getInstance().removeTag(tag);
                            if (index >= 0 && tags.remove(tag)) notifyItemRemoved(index);
                            taskView.resetTags();
                            Toast.makeText(context, context.getString(R.string.tag_deleted, tag), Toast.LENGTH_SHORT).show();
                        }));
            });
        }

        public void refresh(String tag) {
            binding.tagChip.setText(tag);
            // 同屏多个按钮，描述里带名字，TalkBack 才能区分
            binding.renameButton.setContentDescription(context.getString(R.string.tag_rename_desc, tag));
            binding.deleteButton.setContentDescription(context.getString(R.string.tag_delete_desc, tag));
            if (taskView.selecting) {
                binding.tagChip.setChecked(selectedTags.contains(tag));
            } else {
                binding.tagChip.setChecked(false);
            }
        }
    }
}
