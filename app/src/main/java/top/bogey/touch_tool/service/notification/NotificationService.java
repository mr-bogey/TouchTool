package top.bogey.touch_tool.service.notification;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.widget.Toast;

import java.util.HashMap;
import java.util.Map;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.utils.AppLog;

public class NotificationService extends NotificationListenerService {
    private static boolean isEnabled = false;
    private static NotificationService instance;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (instance == this) instance = null;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        super.onNotificationPosted(sbn);
        if (SettingSaver.PERMISSION_NOTIFICATION.get() != 1) return;
        String packageName = sbn.getPackageName();
        Map<String, String> content = new HashMap<>();
        Bundle extras = sbn.getNotification().extras;
        for (String key : extras.keySet()) {
            Object value = extras.get(key);
            content.put(key, String.valueOf(value));
        }
        TaskInfoSummary.getInstance().setNotification(TaskInfoSummary.NotificationType.NOTIFICATION, packageName, content);
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        AppLog.d("通知", "NotificationService onListenerConnected");
        isEnabled = true;
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        isEnabled = false;
    }

    public static boolean isEnabled() {
        return isEnabled;
    }

    public static void requestConnect(Context context) {
        if (!isEnabled) {
            context.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            Toast.makeText(context, R.string.permission_setting_notification_type_tips, Toast.LENGTH_SHORT).show();
        }
    }

    // 通知交互动作入口：按包名现场查找 active notifications（不做缓存，actions/extras 实时读取）

    // 回复指定包第一条带 RemoteInput 的通知；packageName 为空匹配任意
    public static boolean reply(String packageName, String text) {
        NotificationService service = instance;
        if (service == null || text == null || text.isEmpty()) return false;

        for (StatusBarNotification sbn : service.getActiveNotifications()) {
            if (!matchPackage(packageName, sbn)) continue;
            Notification notification = sbn.getNotification();
            if (notification == null || notification.actions == null) continue;
            for (Notification.Action action : notification.actions) {
                if (action == null || action.getRemoteInputs() == null || action.getRemoteInputs().length == 0) continue;
                RemoteInput remoteInput = action.getRemoteInputs()[0];
                Intent intent = new Intent();
                Bundle bundle = new Bundle();
                bundle.putCharSequence(remoteInput.getResultKey(), text);
                RemoteInput.addResultsToIntent(new RemoteInput[]{remoteInput}, intent, bundle);
                try {
                    action.actionIntent.send(service, 0, intent);
                    return true;
                } catch (PendingIntent.CanceledException e) {
                    AppLog.e("通知", "发送回复失败", e);
                }
            }
        }
        return false;
    }

    // 点击指定包第一条带按钮的通知的第 index 个按钮
    public static boolean clickButton(String packageName, int index) {
        NotificationService service = instance;
        if (service == null || index < 0) return false;

        for (StatusBarNotification sbn : service.getActiveNotifications()) {
            if (!matchPackage(packageName, sbn)) continue;
            Notification notification = sbn.getNotification();
            if (notification == null || notification.actions == null || index >= notification.actions.length) continue;
            Notification.Action action = notification.actions[index];
            if (action == null) continue;
            try {
                action.actionIntent.send(service, 0, null);
                return true;
            } catch (PendingIntent.CanceledException e) {
                AppLog.e("通知", "点击通知按钮失败", e);
            }
        }
        return false;
    }

    // 清除指定包的通知；packageName 为空清除全部
    public static boolean clear(String packageName) {
        NotificationService service = instance;
        if (service == null) return false;

        if (packageName == null || packageName.isEmpty()) {
            service.cancelAllNotifications();
            return true;
        }
        for (StatusBarNotification sbn : service.getActiveNotifications()) {
            if (packageName.equals(sbn.getPackageName())) {
                service.cancelNotification(sbn.getKey());
            }
        }
        return true;
    }

    private static boolean matchPackage(String packageName, StatusBarNotification sbn) {
        return packageName == null || packageName.isEmpty() || packageName.equals(sbn.getPackageName());
    }
}
