package top.bogey.touch_tool.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.mcp.McpToolRegistry;

// Tasker/Locale 插件入口：接收 FIRE_SETTING 广播，按 Bundle 里的任务 id 启动任务。
// 常量按 Locale 插件协议固定，没有引入插件 SDK，避免多一份 vendored 依赖。
public class TaskerPluginReceiver extends BroadcastReceiver {
    public final static String ACTION_FIRE = "com.twofortyfouram.locale.intent.action.FIRE_SETTING";
    public final static String ACTION_QUERY = "com.twofortyfouram.locale.intent.action.QUERY_CONDITION";

    public final static String EXTRA_BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE";
    public final static String EXTRA_STRING_BLURB = "com.twofortyfouram.locale.intent.extra.STRING_BLURB";

    // 插件自己的参数键：任务 id
    public final static String KEY_TASK_ID = "top.bogey.touch_tool.tasker.TASK_ID";

    // 条件类插件的返回码（本插件只提供动作，不提供条件）
    private final static int RESULT_CONDITION_UNSATISFIED = 17;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;

        String action = intent.getAction();
        if (ACTION_QUERY.equals(action)) {
            if (isOrderedBroadcast()) setResultCode(RESULT_CONDITION_UNSATISFIED);
            return;
        }
        if (!ACTION_FIRE.equals(action)) return;

        Bundle bundle = intent.getBundleExtra(EXTRA_BUNDLE);
        String taskId = bundle == null ? null : bundle.getString(KEY_TASK_ID);
        if (taskId == null || taskId.isEmpty()) {
            AppLog.e("Tasker", "触发广播里没有任务 id");
            return;
        }

        Task task = TaskSaver.getInstance().getTask(taskId);
        ManualStartAction startAction = McpToolRegistry.findStartAction(task);
        if (task == null || startAction == null) {
            AppLog.e("Tasker", "任务不存在或没有手动执行入口：" + taskId);
            return;
        }

        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null || !service.isEnabled()) {
            AppLog.e("Tasker", "无障碍服务不可用，任务未启动：" + task.getTitle());
            return;
        }

        // runTask 要在主线程入口调用
        new Handler(Looper.getMainLooper()).post(() -> service.runTask(task, startAction));
    }

    // 插件在 Tasker 里的摘要文案
    public static String blurb(Context context, Task task) {
        String title = task == null ? null : task.getTitle();
        if (title == null || title.isEmpty()) return context.getString(R.string.tasker_plugin_no_task);
        return title;
    }
}
