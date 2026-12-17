package top.bogey.touch_tool.bean.save.setting.special;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;

import java.util.List;

import top.bogey.touch_tool.bean.save.setting.SettingDef;
import top.bogey.touch_tool.bean.save.setting.SettingSave;

public class AppHideActivityBackground extends SettingSave<Boolean> {

    public AppHideActivityBackground(String key, Boolean defaultValue) {
        super(key, defaultValue);
    }

    // 用声明表里的定义构造：键与默认值都取自 SettingDef
    public AppHideActivityBackground(SettingDef<Boolean> def) {
        this(def.getKey(), def.getDefaultValue());
    }

    public void set(Activity activity, Boolean value) {
        super.set(value);
        handle(activity);
    }

    public void handle(Activity activity) {
        int taskId = activity.getTaskId();
        ActivityManager manager = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
        if (manager != null) {
            List<ActivityManager.AppTask> taskList = manager.getAppTasks();
            if (taskList != null) {
                for (ActivityManager.AppTask task : taskList) {
                    ActivityManager.RecentTaskInfo taskInfo = task.getTaskInfo();
                    if (taskInfo == null) continue;
                    if (taskInfo.id == taskId) task.setExcludeFromRecents(get());
                }
            }
        }
    }
}
