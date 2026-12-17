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

import java.io.IOException;
import java.net.BindException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.service.capture.CaptureService;
import top.bogey.touch_tool.utils.AppLog;

public class UdpReceiverService extends Service {
    private final static int NOTIFICATION_ID = 10002;

    // 端口注册表：key 为 taskId+actionId，值为监听端口
    private final static Map<String, Integer> portMap = new ConcurrentHashMap<>();

    // 实例侧监听：按端口管理 socket 与接收线程
    private final Map<Integer, DatagramSocket> sockets = new ConcurrentHashMap<>();
    private final Map<Integer, Thread> threads = new ConcurrentHashMap<>();

    public static void ensurePort(String key, int port) {
        portMap.put(key, port);
        refresh(MainApplication.getInstance());
    }

    public static void releasePort(String key) {
        portMap.remove(key);
        refresh(MainApplication.getInstance());
    }

    public static void clearAllPorts() {
        portMap.clear();
    }

    public static void refresh(Context context) {
        Intent intent = new Intent(context, UdpReceiverService.class);
        if (portMap.isEmpty()) {
            context.stopService(intent);
        } else {
            try {
                context.startService(intent);
            } catch (RuntimeException e) {
                // 应用处于后台时启动服务可能被系统拒绝，稍后由无障碍服务侧 refresh 兜底
                AppLog.e("UDP", "启动接收服务失败", e);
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

        // 按当前端口注册表重建监听：先关闭不再需要的旧监听，再补齐缺失端口
        Set<Integer> needed = new HashSet<>(portMap.values());
        for (Integer port : new HashSet<>(sockets.keySet())) {
            if (!needed.contains(port)) closePort(port);
        }
        for (int port : needed) {
            if (sockets.containsKey(port)) continue;
            try {
                DatagramSocket socket = new DatagramSocket(port);
                sockets.put(port, socket);
                startReceiveThread(port, socket);
            } catch (BindException e) {
                AppLog.e("UDP", "端口 " + port + " 绑定失败", e);
            } catch (IOException e) {
                AppLog.e("UDP", "端口 " + port + " 创建监听失败", e);
            }
        }
        return START_STICKY;
    }

    private void startReceiveThread(int port, DatagramSocket socket) {
        Thread thread = new Thread(() -> {
            try {
                byte[] buffer = new byte[65535];
                while (!Thread.currentThread().isInterrupted()) {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    // receive 阻塞等待报文，不需要超时设置
                    socket.receive(packet);

                    String content = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                    String address = packet.getAddress().getHostAddress();
                    // 回主线程更新事件，供开始动作判定与读取
                    new Handler(Looper.getMainLooper()).post(() -> TaskInfoSummary.getInstance().setUdpInfo(port, address, content));
                }
            } catch (IOException e) {
                // socket 被关闭时 receive 抛异常，退出循环
            } finally {
                threads.remove(port, Thread.currentThread());
            }
        }, "udp-receive-" + port);
        threads.put(port, thread);
        thread.start();
    }

    private void closePort(int port) {
        DatagramSocket socket = sockets.remove(port);
        Thread thread = threads.remove(port);
        if (socket != null) {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
        if (thread != null) thread.interrupt();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        for (Integer port : new HashSet<>(sockets.keySet())) {
            closePort(port);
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
