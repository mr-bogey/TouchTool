package top.bogey.touch_tool.utils;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.os.Build;

import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.shortcut.ShortcutRunActivity;

// 桌面快捷方式：每个任务一条，点击直接执行；任务删除后禁用对应快捷方式
public class ShortcutUtil {
    private final static String SHORTCUT_PREFIX = "task_";

    private ShortcutUtil() {
    }

    public static String shortcutId(String taskId) {
        return SHORTCUT_PREFIX + taskId.replace("-", "");
    }

    // 请求固定到桌面（系统会弹确认框）
    public static boolean requestPin(Context context, Task task) {
        if (task == null) return false;
        try {
            ShortcutInfoCompat info = buildShortcut(context, task);
            return ShortcutManagerCompat.requestPinShortcut(context, info, null);
        } catch (Throwable e) {
            AppLog.e("快捷方式", "创建快捷方式失败", e);
            return false;
        }
    }

    public static ShortcutInfoCompat buildShortcut(Context context, Task task) {
        Intent intent = new Intent(context, ShortcutRunActivity.class);
        intent.setAction(Intent.ACTION_VIEW);
        intent.putExtra(ShortcutRunActivity.EXTRA_TASK_ID, task.getId());
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);

        String title = task.getTitle();
        if (title == null || title.isEmpty()) title = context.getString(R.string.app_name);

        return new ShortcutInfoCompat.Builder(context, shortcutId(task.getId()))
                .setShortLabel(trim(title))
                .setLongLabel(trim(title))
                .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                .setIntent(intent)
                .build();
    }

    // 任务改名后同步桌面上已存在的快捷方式标题
    public static void updateLabel(Context context, Task task) {
        if (task == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            ShortcutManager manager = context.getSystemService(ShortcutManager.class);
            if (manager == null) return;
            List<ShortcutInfo> updates = new ArrayList<>();
            for (ShortcutInfo shortcut : manager.getPinnedShortcuts()) {
                if (!shortcutId(task.getId()).equals(shortcut.getId())) continue;
                updates.add(new ShortcutInfo.Builder(context, shortcut.getId())
                        .setShortLabel(trim(task.getTitle()))
                        .setLongLabel(trim(task.getTitle()))
                        .build());
            }
            if (!updates.isEmpty()) manager.updateShortcuts(updates);
        } catch (Throwable e) {
            AppLog.e("快捷方式", "更新快捷方式标题失败", e);
        }
    }

    // 任务删除后禁用对应快捷方式：点击会提示已不可用，而不是执行空任务
    public static void disableForTask(Context context, String taskId) {
        if (taskId == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            ShortcutManager manager = context.getSystemService(ShortcutManager.class);
            if (manager == null) return;
            String id = shortcutId(taskId);
            for (ShortcutInfo shortcut : manager.getPinnedShortcuts()) {
                if (!id.equals(shortcut.getId())) continue;
                manager.disableShortcuts(java.util.Collections.singletonList(id), context.getString(R.string.shortcut_task_missing));
                return;
            }
        } catch (Throwable e) {
            AppLog.e("快捷方式", "禁用快捷方式失败", e);
        }
    }

    private static String trim(String title) {
        if (title == null) return "";
        return title.length() > 24 ? title.substring(0, 24) : title;
    }
}
