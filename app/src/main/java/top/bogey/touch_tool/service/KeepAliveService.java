package top.bogey.touch_tool.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.capture.CaptureService;

public class KeepAliveService extends Service {
    private static final int NOTIFICATION_ID = 10001;

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // 只在用户选择前台服务时请求系统重建，重建时 intent 可以为空。
    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        if (!SettingSaver.APP_KEEP_ALIVE_SERVICE.get()) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        createNotification();
        A11yServiceController.scheduleRestart(this);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();

        NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        notificationManager.cancel(NOTIFICATION_ID);
    }

    // 进程重建后沿用同一条前台通知。
    private void createNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);

            NotificationChannel runningChannel = notificationManager.getNotificationChannel(CaptureService.FOREGROUND_NOTIFICATION_CHANNEL);
            if (runningChannel == null) {
                runningChannel = new NotificationChannel(CaptureService.FOREGROUND_NOTIFICATION_CHANNEL, getString(R.string.app_setting_forge_service_channel_title), NotificationManager.IMPORTANCE_DEFAULT);
                runningChannel.setDescription(getString(R.string.app_setting_forge_service_channel_desc));
                notificationManager.createNotificationChannel(runningChannel);
            }
        }
        Notification foregroundNotification = new NotificationCompat.Builder(this, CaptureService.FOREGROUND_NOTIFICATION_CHANNEL)
                .setSmallIcon(R.drawable.icon_touch_app)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.app_setting_forge_service))
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .build();
        startForeground(NOTIFICATION_ID, foregroundNotification);
    }
}