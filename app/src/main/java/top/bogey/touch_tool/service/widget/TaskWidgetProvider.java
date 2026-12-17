package top.bogey.touch_tool.service.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;

/**
 * 任务小部件：传统 AppWidgetProvider + RemoteViews（不用 Glance/Compose）。
 * 按钮点击发包限定广播 → TaskWidgetReceiver 运行快捷任务；标题显示已配置任务名。
 */
public class TaskWidgetProvider extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        super.onUpdate(context, appWidgetManager, appWidgetIds);
        for (int appWidgetId : appWidgetIds) {
            appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context));
        }
    }

    private RemoteViews buildRemoteViews(Context context) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_task);

        String taskId = SettingSaver.TASK_QUICK_TASK_ID.get();
        Task task = taskId == null || taskId.isEmpty() ? null : TaskSaver.getInstance().getTask(taskId);
        String title = task == null ? context.getString(R.string.task_widget_default) : task.getTitle();
        views.setTextViewText(R.id.taskText, title);
        views.setContentDescription(R.id.widgetRoot, title);

        // 包限定广播（AGENTS.md 约定），由清单注册的 TaskWidgetReceiver 接收
        Intent intent = new Intent(context, TaskWidgetReceiver.class);
        intent.setAction(TaskWidgetReceiver.ACTION_RUN_TASK);
        intent.setPackage(context.getPackageName());
        PendingIntent pendingIntent = PendingIntent.getBroadcast(context, 100, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        // 整块可点，扩大桌面上的触控区域；文字内容仍由 taskText 承担
        views.setOnClickPendingIntent(R.id.widgetRoot, pendingIntent);

        return views;
    }

    // 磁贴或小部件配置变化后由无障碍侧刷新
    public static void refreshAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(MainApplication.getInstance());
        int[] ids = manager.getAppWidgetIds(new android.content.ComponentName(context, TaskWidgetProvider.class));
        if (ids.length == 0) return;
        for (int id : ids) {
            manager.updateAppWidget(id, new TaskWidgetProvider().buildRemoteViews(context));
        }
    }
}
