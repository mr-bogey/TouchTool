package top.bogey.touch_tool.ui.tool.task_manager;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.text.Editable;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.TagSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.save.variable.VariableSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.databinding.DialogTaskManagerBinding;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.TaskPackageCipher;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

@SuppressLint("ViewConstructor")
public class ImportTaskDialog extends FrameLayout {
    private static void showDialog(Context context, ImportTaskDialog view) {
        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.task_import)
                .setView(view)
                .setPositiveButton(R.string.import_task, (dialog, which) -> view.importTask())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    public static void showDialog(Context context, Uri uri) {
        if (uri == null) return;

        byte[] bytes = AppUtil.readFile(context, uri);
        if (bytes == null) return;

        // 加密任务包：先要口令再解密，口令错或文件被改过都会失败
        if (TaskPackageCipher.isEncrypted(bytes)) {
            AppUtil.showPasswordDialog(context, R.string.task_install_password, password -> {
                if (password == null || password.isEmpty()) return;
                try {
                    byte[] plain = TaskPackageCipher.decrypt(bytes, password);
                    showParsed(context, new String(plain, java.nio.charset.StandardCharsets.UTF_8));
                } catch (Exception e) {
                    Toast.makeText(context, R.string.task_password_error, Toast.LENGTH_SHORT).show();
                }
            });
            return;
        }
        showParsed(context, new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
    }

    private static void showParsed(Context context, String json) {
        TaskRecord taskRecord = null;
        try {
            taskRecord = GsonUtil.getAsObject(json, TaskRecord.class, null);
        } catch (Exception ignored) {
        }
        if (taskRecord == null) return;

        // 先做导入预检：把原始 JSON 与实际解析结果对照，提前告知会丢哪些卡/任务/连线
        TaskImportChecker.Result result = TaskImportChecker.check(json, taskRecord);
        if (result.hasProblems()) {
            showProblemDialog(context, taskRecord, result);
            return;
        }
        ImportTaskDialog view = new ImportTaskDialog(context, taskRecord);
        showDialog(context, view);
    }

    // 预检有问题时先弹提示，用户仍可继续导入（对齐 APK 的 task_import_problem 对话框）
    private static void showProblemDialog(Context context, TaskRecord taskRecord, TaskImportChecker.Result result) {
        StringBuilder message = new StringBuilder();
        for (TaskImportChecker.TaskIssues taskIssues : result.getTasks()) {
            if (message.length() > 0) message.append('\n');
            message.append(context.getString(R.string.task_import_problem_task, taskIssues.title)).append('\n');
            for (TaskImportChecker.Issue issue : taskIssues.issues) {
                message.append("· ").append(formatIssue(context, issue)).append('\n');
                String names = formatNames(issue.names);
                if (!names.isEmpty()) {
                    message.append("  ").append(context.getString(R.string.task_import_problem_names, names)).append('\n');
                }
            }
        }

        new MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.task_import_problem_title, result.getTasks().size()))
                .setMessage(message.toString().trim())
                .setPositiveButton(R.string.import_task, (dialog, which) -> {
                    ImportTaskDialog view = new ImportTaskDialog(context, taskRecord);
                    showDialog(context, view);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private static String formatIssue(Context context, TaskImportChecker.Issue issue) {
        switch (issue.kind) {
            case UNKNOWN_TYPES:
                return context.getString(R.string.task_import_problem_unknown, issue.count);
            case MISSING_ACTIONS:
                return context.getString(R.string.task_import_problem_missing, issue.count);
            case TASK_MISSING:
                return context.getString(R.string.task_import_problem_task_missing);
            case BROKEN_LINKS:
            default:
                return context.getString(R.string.task_import_problem_links, issue.count);
        }
    }

    // 卡名最多列 12 个，超出用省略号，避免大任务把对话框撑爆
    private static String formatNames(List<String> names) {
        if (names == null || names.isEmpty()) return "";
        StringBuilder builder = new StringBuilder();
        int limit = Math.min(names.size(), 12);
        for (int i = 0; i < limit; i++) {
            String name = names.get(i);
            if (name == null || name.isEmpty()) continue;
            if (builder.length() > 0) builder.append('、');
            builder.append(name);
        }
        if (names.size() > limit && builder.length() > 0) builder.append('…');
        return builder.toString();
    }

    private final DialogTaskManagerBinding binding;
    private final ImportTaskDialogAdapter adapter;


    public ImportTaskDialog(@NonNull Context context, TaskRecord taskRecord) {
        super(context);
        binding = DialogTaskManagerBinding.inflate(LayoutInflater.from(context), this, true);
        // 共用布局：加密导出开关只在导出对话框里出现
        binding.encryptExport.setVisibility(View.GONE);

        List<TaskPackage> taskPackages = new ArrayList<>();
        for (Task task : taskRecord.tasks()) {
            TaskPackage taskPackage = new TaskPackage(taskRecord, task);
            taskPackages.add(taskPackage);
        }

        adapter = new ImportTaskDialogAdapter(taskPackages);
        binding.selectionBox.setAdapter(adapter);

        binding.searchEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                String searchString = s.toString();
                if (searchString.isEmpty()) {
                    adapter.refreshTaskPackages(taskPackages);
                } else {
                    List<TaskPackage> searchTasks = new ArrayList<>();
                    for (TaskPackage taskPackage : taskPackages) {
                        if (AppUtil.isStringContains(taskPackage.getTitle(), searchString)) searchTasks.add(taskPackage);
                    }
                    adapter.refreshTaskPackages(searchTasks);
                }
            }
        });

        binding.selectAllButton.setOnClickListener(v -> {
            if (binding.selectAllButton.isChecked()) {
                adapter.selectAll();
            } else {
                adapter.unselectAll();
            }
        });

        // 打开副本模式后，条目下方的提示文案也跟着变
        binding.importCopy.setOnCheckedChangeListener((buttonView, isChecked) -> adapter.setImportCopy(isChecked));

        TaskRecord record = adapter.getTaskRecord(true);
        if (record.tasks() != null && record.variables() != null) {
            binding.selectAllButton.setChecked(record.tasks().size() == taskRecord.tasks().size() && record.variables().size() == taskRecord.variables().size());
        } else {
            binding.selectAllButton.setChecked(false);
        }
    }

    public void importTask() {
        TaskSaver taskSaver = TaskSaver.getInstance();
        VariableSaver variableSaver = VariableSaver.getInstance();

        boolean importCopy = binding.importCopy.isChecked();
        TaskRecord taskRecord = adapter.getTaskRecord(binding.importTag.isChecked());
        if (importCopy) {
            // 本地已有任务的标题，用来给副本错开名字
            Set<String> localTitles = new HashSet<>();
            for (Task task : taskSaver.getTasks()) {
                localTitles.add(task.getTitle());
            }

            taskRecord = taskRecord.duplicate();
            for (Task task : taskRecord.tasks()) {
                task.setTitle(getUniqueTitle(task.getTitle(), localTitles));
            }
        }

        List<Task> missing = new ArrayList<>();
        for (Task task : taskRecord.tasks()) {
            taskSaver.saveTask(task);
            if (task.getDisplayMode() == Task.DISPLAY_MODE_NAMED
                    && top.bogey.touch_tool.service.display.ScreenConfig.find(task.getScreenId()) == null)
                missing.add(task);
        }
        for (Variable variable : taskRecord.variables()) {
            // 副本模式不覆盖本地已有的全局变量
            if (importCopy && variableSaver.getVar(variable.getId()) != null) continue;
            variableSaver.saveVar(variable);
        }

        // 外部屏号不能在本机按名称猜测，保留原绑定直到用户明确重选。
        if (!missing.isEmpty()) {
            new MaterialAlertDialogBuilder(getContext()).setTitle("导入任务的虚拟屏不存在")
                    .setItems(missing.stream().map(t -> t.getTitle() + " · " + t.getScreenName()).toArray(String[]::new),
                            (d, i) -> top.bogey.touch_tool.ui.display.ScreenPicker.show(getContext(), missing.get(i), false))
                    .setNegativeButton("稍后设置", null).show();
        }
        if (!binding.importTag.isChecked()) return;
        TagSaver tagSaver = TagSaver.getInstance();
        List<String> tags = tagSaver.getTags();
        for (String tag : adapter.getImportTags()) {
            if (!tags.contains(tag)) {
                tags.add(tag);
            }
        }
        tagSaver.setTags(tags);
    }

    // 标题与本地已有任务冲突时，依次尝试 “x_复制”、“x_复制_2”
    private String getUniqueTitle(String title, Set<String> titles) {
        if (title == null) title = "";
        if (!titles.contains(title)) return title;

        String copyTitle = getContext().getString(R.string.copy_title, title);
        String result = copyTitle;
        int index = 2;
        while (titles.contains(result)) {
            result = copyTitle + "_" + index;
            index++;
        }
        return result;
    }
}
