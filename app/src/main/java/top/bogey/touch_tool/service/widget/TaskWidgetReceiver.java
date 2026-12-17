package top.bogey.touch_tool.service.widget;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.utils.AppLog;

/**
 * 任务小部件触发广播：点小部件按钮运行快捷任务（与任务磁贴共享任务配置）。
 */
public class TaskWidgetReceiver extends BroadcastReceiver {
    public final static String ACTION_RUN_TASK = "top.bogey.touch_tool.ACTION_WIDGET_RUN_TASK";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!ACTION_RUN_TASK.equals(intent.getAction())) return;

        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null || !service.isEnabled()) return;

        String taskId = SettingSaver.TASK_QUICK_TASK_ID.get();
        Task task = taskId == null || taskId.isEmpty() ? null : TaskSaver.getInstance().getTask(taskId);
        if (task == null) return;

        // 任务内首个启用手动执行，没有则首个启用开始动作
        StartAction startAction = null;
        for (Action action : task.getActions(StartAction.class)) {
            StartAction start = (StartAction) action;
            if (!start.isEnable()) continue;
            if (start instanceof ManualStartAction) {
                startAction = start;
                break;
            }
            if (startAction == null) startAction = start;
        }
        if (startAction == null) {
            AppLog.d("小部件", "任务没有可运行的开始动作：" + task.getTitle());
            return;
        }
        service.runTask(task, startAction);
    }
}
