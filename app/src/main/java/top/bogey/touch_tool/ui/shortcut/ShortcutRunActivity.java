package top.bogey.touch_tool.ui.shortcut;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import androidx.annotation.Nullable;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.utils.mcp.McpToolRegistry;

// 桌面快捷方式的执行入口：立即启动任务并退出，不显示界面
public class ShortcutRunActivity extends Activity {
    public final static String EXTRA_TASK_ID = "EXTRA_TASK_ID";

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        runFromIntent(getIntent());
        finish();
    }

    private void runFromIntent(Intent intent) {
        String taskId = intent == null ? null : intent.getStringExtra(EXTRA_TASK_ID);
        if (taskId == null || taskId.isEmpty()) return;

        Task task = TaskSaver.getInstance().getTask(taskId);
        ManualStartAction startAction = McpToolRegistry.findStartAction(task);
        if (task == null || startAction == null) {
            Toast.makeText(this, R.string.shortcut_task_missing, Toast.LENGTH_SHORT).show();
            return;
        }

        MainAccessibilityService service = MainApplication.getInstance().getService();
        // 授予过系统无障碍权限但总开关没开的，先按「首次授权」自动补开再判断
        MainAccessibilityService.syncEnableState();
        if (service == null || !service.isEnabled()) {
            Toast.makeText(this, R.string.shortcut_service_missing, Toast.LENGTH_SHORT).show();
            return;
        }

        // 快捷方式从桌面进入，这里已在主线程，可以直接跑任务
        service.runTask(task, startAction);
    }
}
