package top.bogey.touch_tool.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.service.capture.CaptureService;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.utils.AppLog;

/**
 * Logcat 前台服务：按 2 秒轮询 logcat -d 增量读取新日志行（SuperUser 仅支持一次性命令，轮询代替流式读取），
 * 新行统一走 TaskInfoSummary.setLogcatInfo → tryStartActions；需要 root/Shizuku。
 */
public class LogcatService extends Service {
    private final static int NOTIFICATION_ID = 10005;
    private final static long POLL_INTERVAL = 2000;

    private final static Set<String> activeKeys = ConcurrentHashMap.newKeySet();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Thread pollThread;
    private volatile boolean invalidLogged;
    // 只保留最近若干行：logcat -d 每次返回固定尾窗，用行内容去重代替行号计数
    private static final int TAIL_LINES = 2000;
    private static final int MAX_SEEN_LINES = 4000;

    public static void ensureKey(String key) {
        activeKeys.add(key);
        refresh(MainApplication.getInstance());
    }

    public static void releaseKey(String key) {
        activeKeys.remove(key);
        refresh(MainApplication.getInstance());
    }

    public static void clearAllKeys() {
        activeKeys.clear();
    }

    public static void refresh(Context context) {
        Intent intent = new Intent(context, LogcatService.class);
        if (activeKeys.isEmpty()) {
            context.stopService(intent);
        } else {
            try {
                context.startService(intent);
            } catch (RuntimeException e) {
                AppLog.e("Logcat", "启动服务失败", e);
            }
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        super.onStartCommand(intent, flags, startId);
        createNotification();
        startPolling();
        return START_STICKY;
    }

    private void startPolling() {
        if (pollThread != null && pollThread.isAlive()) return;
        pollThread = new Thread(() -> {
            LinkedHashSet<String> seenLines = new LinkedHashSet<>();
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    if (!SuperUser.getInstance().isValid()) {
                        if (!invalidLogged) {
                            invalidLogged = true;
                            AppLog.e("Logcat", "root/Shizuku 不可用，无法读取日志");
                        }
                        Thread.sleep(10 * 1000);
                        continue;
                    }
                    invalidLogged = false;

                    // 只取尾部固定行数，避免 root 一次性 dump 整个缓冲区；再用行内容去重增量触发
                    CmdResult result = SuperUser.getInstance().runCommand("logcat -d -v brief -t " + TAIL_LINES);
                    if (result != null && result.getResult() && result.getOutput() != null) {
                        String[] lines = result.getOutput().split("\n");
                        for (String line : lines) {
                            if (line.isEmpty()) continue;
                            if (!seenLines.add(line)) continue;
                            handler.post(() -> TaskInfoSummary.getInstance().setLogcatInfo(line));
                        }
                        trimSeenLines(seenLines);
                    }
                } catch (InterruptedException e) {
                    break;
                } catch (Exception e) {
                    AppLog.e("Logcat", "读取日志失败", e);
                }

                try {
                    Thread.sleep(POLL_INTERVAL);
                } catch (InterruptedException e) {
                    break;
                }
            }
        }, "logcat-poll");
        pollThread.start();
    }

    // 去重窗口只保留最近一段，避免长时间运行无限占内存
    private void trimSeenLines(LinkedHashSet<String> seenLines) {
        if (seenLines.size() <= MAX_SEEN_LINES) return;
        Iterator<String> iterator = seenLines.iterator();
        while (seenLines.size() > MAX_SEEN_LINES && iterator.hasNext()) {
            iterator.next();
            iterator.remove();
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (pollThread != null) {
            pollThread.interrupt();
            pollThread = null;
        }
        NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        notificationManager.cancel(NOTIFICATION_ID);
    }

    private void createNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);

            NotificationChannel runningChannel = notificationManager.getNotificationChannel(CaptureService.FOREGROUND_NOTIFICATION_CHANNEL);
            if (runningChannel == null) {
                runningChannel = new NotificationChannel(CaptureService.FOREGROUND_NOTIFICATION_CHANNEL, getString(R.string.app_setting_forge_service_channel_title), NotificationManager.IMPORTANCE_DEFAULT);
                runningChannel.setDescription(getString(R.string.app_setting_forge_service_channel_desc));
                notificationManager.createNotificationChannel(runningChannel);
            }

            Notification foregroundNotification = new NotificationCompat.Builder(this, CaptureService.FOREGROUND_NOTIFICATION_CHANNEL).build();
            startForeground(NOTIFICATION_ID, foregroundNotification);
        }
    }
}
