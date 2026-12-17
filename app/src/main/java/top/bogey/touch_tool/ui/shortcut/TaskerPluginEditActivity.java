package top.bogey.touch_tool.ui.shortcut;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.annotation.Nullable;

import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.ActivityTaskerPluginEditBinding;
import top.bogey.touch_tool.service.TaskerPluginReceiver;

// Tasker/Locale 插件配置页：选一个手动任务，把任务 id 写进插件 Bundle
public class TaskerPluginEditActivity extends AppCompatActivity {
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        EdgeToEdge.enable(this);
        setResult(RESULT_CANCELED);
        var binding = ActivityTaskerPluginEditBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (view, insets) -> {
            var bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        TaskPickerDialog.bind(binding.manualList, task -> {
            setResult(RESULT_OK, buildResult(task));
            finish();
        });
    }

    // 回传 Tasker 需要的 Bundle 与摘要文案
    private Intent buildResult(Task task) {
        Bundle bundle = new Bundle();
        bundle.putString(TaskerPluginReceiver.KEY_TASK_ID, task.getId());

        // Locale 旧版按组件名过滤插件，写入后部分版本仍依赖 Intent 的 component
        Intent intent = new Intent();
        intent.setComponent(new ComponentName(this, TaskerPluginReceiver.class));
        intent.putExtra(TaskerPluginReceiver.EXTRA_BUNDLE, bundle);
        intent.putExtra(TaskerPluginReceiver.EXTRA_STRING_BLURB, TaskPickerDialog.titleOf(task));
        return intent;
    }
}
