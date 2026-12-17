package top.bogey.touch_tool.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.service.capture.CaptureService;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.sensor.FlipDetector;
import top.bogey.touch_tool.utils.sensor.InvertConfig;
import top.bogey.touch_tool.utils.sensor.InvertDetector;
import top.bogey.touch_tool.utils.sensor.InvertRuleSet;

/**
 * 传感器/媒体/电源类事件前台服务：托管传感器监听、媒体键回调、音量键长按（Android 15+）与安装卸载广播，
 * 事件统一走 TaskInfoSummary.setXxxInfo → tryStartActions 既有模式；与无障碍解耦。
 */
public class MonitorService extends Service {
    private final static int NOTIFICATION_ID = 10004;

    // 传感器事件类型码，与 SensorStartAction 的类型下拉一致
    public final static int SENSOR_SHAKE = 0;
    public final static int SENSOR_FLIP = 1;
    public final static int SENSOR_PROXIMITY = 2;
    public final static int SENSOR_LIGHT = 3;

    // 卡片侧的业务阈值默认值：阈值针脚留空（<=0）时按这些值判定，判定在 SensorStartAction.ready() 里做
    public final static float DEFAULT_SHAKE_THRESHOLD = 20f;      // 加速度模长 m/s²
    public final static float DEFAULT_PROXIMITY_THRESHOLD = 1f;   // 距离 cm（越近越小）
    public final static float DEFAULT_LIGHT_THRESHOLD = 100f;     // 勒克斯

    // 服务端只做「上报门槛」：压掉明显无意义的抖动，判定权交给卡上的阈值针脚。
    // 门槛必须低于卡上可能配置的任何阈值，否则用户把阈值调低也不会生效（原来摇一摇/光线分别卡在 20/100）。
    private final static float SHAKE_REPORT_FLOOR = 8f;
    private final static float LIGHT_REPORT_FLOOR = 1f;
    private final static long SHAKE_COOLDOWN = 1000;
    private final static long FLIP_COOLDOWN = 1500;
    private final static long PROXIMITY_COOLDOWN = 1000;
    private final static long LIGHT_COOLDOWN = 2000;

    // 倒立判定：姿态状态节流更新，触发按每张启用卡片的参数各跑一条规则
    // 姿态状态更新间隔：供「倒立条件」针脚实时求值，纯赋值不触发任务
    private final static long INVERT_STATE_INTERVAL = 100;
    private final static long RING_CHECK_INTERVAL = 500;
    private final static float ACC_FILTER = 0.25f;
    // 传感器首帧可能是 HAL 缓存的旧数据（息屏/亮屏切换时），超过这个时长就丢弃
    private final static long SENSOR_STALE_NS = 300_000_000L;

    // 键控注册表：只要存在任一启用的监控类开始动作就保活
    private final static Set<String> activeKeys = ConcurrentHashMap.newKeySet();

    private final Handler handler = new Handler(Looper.getMainLooper());

    private SensorManager sensorManager;
    private SensorEventListener sensorListener;
    private MediaSession mediaSession;
    private BroadcastReceiver packageReceiver;

    // 音量键长按由无障碍服务 onKeyEvent 兜底上报（SDK 无公开长按监听接口），本服务不监听按键

    private long lastShakeTime;
    private long lastProximityTime;
    private long lastLightTime;

    // 翻转方向由朝向状态机判定：朝上/朝下/过渡带 + 稳定窗口 + 冷却，结果以方向掩码随事件带出
    private final FlipDetector flipDetector = new FlipDetector(FLIP_COOLDOWN);
    // 倒立判定规则：每张启用卡片按参数去重后一条，参数来自卡片针脚（任务保存/删除时整体替换）
    private final static InvertRuleSet invertRules = new InvertRuleSet();
    private final static Map<String, Map<String, InvertConfig>> invertConfigs = new ConcurrentHashMap<>();
    private long invertStateAt;
    private long ringCheckedAt = -1;
    private boolean ringing;
    private BroadcastReceiver screenReceiver;
    // 翻转优先用平台融合的重力向量，原始加速度含运动分量（走动/甩动）会被误判成朝向
    private boolean useGravitySensor;
    // 加速度兜底的三轴低通状态（翻转用 z，倒立用 y 与模长）
    private float accX = Float.NaN, accY = Float.NaN, accZ = Float.NaN;
    // onStartCommand 每次 refresh 都会进来，事件源只注册一次
    private boolean monitorStarted;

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
        Intent intent = new Intent(context, MonitorService.class);
        if (activeKeys.isEmpty()) {
            context.stopService(intent);
        } else {
            try {
                context.startService(intent);
            } catch (RuntimeException e) {
                AppLog.e("监控服务", "启动服务失败", e);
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
        startMonitor();
        return START_STICKY;
    }

    // 注册全部事件源：传感器/媒体键/安装卸载广播（音量键由无障碍服务兜底）
    private void startMonitor() {
        if (monitorStarted) return;
        monitorStarted = true;
        startSensors();
        startMediaSession();
        startPackageReceiver();
        startScreenReceiver();
    }

    private void startSensors() {
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager == null) return;

        sensorListener = new SensorEventListener() {
            @Override
            public void onSensorChanged(SensorEvent event) {
                switch (event.sensor.getType()) {
                    case Sensor.TYPE_ACCELEROMETER -> handleAccelerometer(event);
                    case Sensor.TYPE_GRAVITY -> handleGravity(event);
                    case Sensor.TYPE_PROXIMITY -> handleProximity(event);
                    case Sensor.TYPE_LIGHT -> handleLight(event);
                }
            }

            @Override
            public void onAccuracyChanged(Sensor sensor, int accuracy) {
            }
        };

        Sensor accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (accelerometer != null) sensorManager.registerListener(sensorListener, accelerometer, SensorManager.SENSOR_DELAY_GAME);
        Sensor gravity = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY);
        useGravitySensor = gravity != null;
        if (useGravitySensor) sensorManager.registerListener(sensorListener, gravity, SensorManager.SENSOR_DELAY_GAME);
        Sensor proximity = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        if (proximity != null) sensorManager.registerListener(sensorListener, proximity, SensorManager.SENSOR_DELAY_NORMAL);
        Sensor light = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);
        if (light != null) sensorManager.registerListener(sensorListener, light, SensorManager.SENSOR_DELAY_NORMAL);
    }

    // 摇一摇：加速度模长超过阈值；没有重力传感器时，翻转与倒立都用低通后的加速度兜底
    private void handleAccelerometer(SensorEvent event) {
        float x = event.values[0];
        float y = event.values[1];
        float z = event.values[2];
        long now = SystemClock.elapsedRealtime();

        float magnitude = (float) Math.sqrt(x * x + y * y + z * z);
        if (magnitude >= SHAKE_REPORT_FLOOR && now - lastShakeTime >= SHAKE_COOLDOWN) {
            lastShakeTime = now;
            postSensor(SENSOR_SHAKE, magnitude);
        }

        if (!useGravitySensor) {
            filterAcceleration(x, y, z);
            handleFlip(accZ, now);
            handleInvert(event, accX, accY, accZ, now);
        }
    }

    // 重力向量：翻转看 z 轴（平放朝向），倒立看 y 轴与模长（顶部朝下）
    private void handleGravity(SensorEvent event) {
        long now = SystemClock.elapsedRealtime();
        handleFlip(event.values[2], now);
        handleInvert(event, event.values[0], event.values[1], event.values[2], now);
    }

    // 翻转：喂一次重力 z 轴采样，命中方向时上报（值即触发时的 z 轴分量）
    private void handleFlip(float z, long now) {
        int flipMask = flipDetector.update(z, now);
        if (flipMask != 0) postSensor(SENSOR_FLIP, z, flipMask);
    }

    // 加速度兜底滤波：时间常数约 80 毫秒，保留重力、压掉走动/甩动的短时抖动
    private void filterAcceleration(float x, float y, float z) {
        if (Float.isNaN(accX)) {
            accX = x;
            accY = y;
            accZ = z;
            return;
        }
        accX += (x - accX) * ACC_FILTER;
        accY += (y - accY) * ACC_FILTER;
        accZ += (z - accZ) * ACC_FILTER;
    }

    private void handleProximity(SensorEvent event) {
        float value = event.values[0];
        long now = SystemClock.elapsedRealtime();
        // 靠近时为近（值接近 0），远离时为远（值接近最大量程）；只在靠近时触发，值即测到的距离
        boolean near = value < 5f || value < event.sensor.getMaximumRange() / 2f;
        if (near && now - lastProximityTime >= PROXIMITY_COOLDOWN) {
            lastProximityTime = now;
            postSensor(SENSOR_PROXIMITY, value);
        }
    }

    private void handleLight(SensorEvent event) {
        float lux = event.values[0];
        long now = SystemClock.elapsedRealtime();
        if (lux >= LIGHT_REPORT_FLOOR && now - lastLightTime >= LIGHT_COOLDOWN) {
            lastLightTime = now;
            postSensor(SENSOR_LIGHT, lux);
        }
    }

    private void postSensor(int type, float value) {
        postSensor(type, value, 0);
    }

    // direction 仅翻转使用：FlipDetector 的方向掩码，其它类型传 0
    private void postSensor(int type, float value, int direction) {
        handler.post(() -> TaskInfoSummary.getInstance().setSensorInfo(type, value, direction));
    }

    // 倒立 --------------------------------------------------------------------------------- start

    // 卡片参数：任务保存/删除时整体替换该任务下启用卡片的判定参数（动作 id -> 参数）
    public static void updateInvertConfigs(String taskId, Map<String, InvertConfig> configs) {
        if (taskId == null || taskId.isEmpty()) return;
        if (configs == null || configs.isEmpty()) {
            invertConfigs.remove(taskId);
        } else {
            invertConfigs.put(taskId, new LinkedHashMap<>(configs));
            AppLog.d("倒立", "卡片参数更新：" + configs.size() + " 张");
        }
        rebuildInvertRules();
    }

    public static void clearInvertConfigs() {
        invertConfigs.clear();
        invertRules.setConfigs(List.of());
    }

    // 参数按签名去重：参数相同的卡片共用一条规则
    private static void rebuildInvertRules() {
        List<InvertConfig> configs = new ArrayList<>();
        for (Map<String, InvertConfig> taskConfigs : invertConfigs.values()) {
            configs.addAll(taskConfigs.values());
        }
        invertRules.setConfigs(configs);
    }

    // 亮屏：给每条规则打开一次快判窗口，抢在用户操作前判掉「仍倒立」的场景
    private void onScreenOn() {
        invertStateAt = 0;
        invertRules.onScreenOn(SystemClock.elapsedRealtime());
    }

    /**
     * 倒立判定分两条通道：
     * 状态通道——节流更新当前姿态，供「倒立条件」针脚实时求值，纯赋值不触发任务；
     * 触发通道——按每张启用卡片的参数（角度档/释放滞回/持续确认/快判窗口/熔断）各跑一条规则，
     * 命中后带参数签名上报，ready() 只响应自己这组参数的事件。
     */
    private void handleInvert(SensorEvent event, float x, float y, float z, long now) {
        // 息屏/亮屏切换时 HAL 可能给缓存的旧帧，按时间戳丢弃
        if (SystemClock.elapsedRealtimeNanos() - event.timestamp > SENSOR_STALE_NS) return;

        float magnitude = (float) Math.sqrt(x * x + y * y + z * z);
        if (magnitude < InvertDetector.GRAVITY_EARTH * 0.75f || magnitude > InvertDetector.GRAVITY_EARTH * 1.25f) return;
        // u = -y/|g|：1 = 完全倒立（顶部朝下），0 = 竖直，-1 = 正立；平放时天然接近 0
        float u = -y / magnitude;

        if (now - invertStateAt >= INVERT_STATE_INTERVAL) {
            invertStateAt = now;
            handler.post(() -> TaskInfoSummary.getInstance().updateInvertInfo(u));
        }

        if (isRinging()) return;

        InvertRuleSet.Result result = invertRules.update(x, y, z, u, now);
        for (InvertRuleSet.Pause pause : result.pauses()) {
            AppLog.d("倒立", "触发过于频繁，暂停 " + Math.max(0, pause.pauseMs() / 1000) + " 秒");
        }
        for (InvertRuleSet.Fire fire : result.fires()) {
            AppLog.d("倒立", (fire.fromScreenOn() ? "亮屏判定为倒立" : "持续倒立") + "：" + InvertDetector.ANGLE_DEGREES[fire.angleIndex()] + "° 档");
            handler.post(() -> TaskInfoSummary.getInstance().triggerInvert(fire.u(), fire.angleIndex(), fire.fromScreenOn(), fire.signature()));
        }
    }

    // 来电响铃时不判定，避免倒着拿接不到电话；结果缓存一小段时间，避免每帧查 AudioManager
    private boolean isRinging() {
        long now = SystemClock.elapsedRealtime();
        if (now - ringCheckedAt < RING_CHECK_INTERVAL) return ringing;
        ringCheckedAt = now;
        AudioManager audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        ringing = audio != null && audio.getMode() == AudioManager.MODE_RINGTONE;
        return ringing;
    }

    // 亮屏广播：开启一次倒立快判（口袋误亮屏时立刻再息屏）
    private void startScreenReceiver() {
        screenReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) onScreenOn();
            }
        };
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_EXPORTED);
    }

    // 倒立 --------------------------------------------------------------------------------- end

    private void startMediaSession() {
        MediaSessionManager manager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
        if (manager == null) return;
        mediaSession = new MediaSession(this, "TouchToolMonitor");
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override
            public boolean onMediaButtonEvent(Intent mediaButtonIntent) {
                KeyEvent event = mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                if (event != null && event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    handler.post(() -> TaskInfoSummary.getInstance().setMediaButtonInfo(event.getKeyCode()));
                    return true;
                }
                return super.onMediaButtonEvent(mediaButtonIntent);
            }
        });
        mediaSession.setActive(true);
    }

    // 音量键长按由 MainAccessibilityService.onKeyEvent 兜底（长按 2 秒上报 setVolumeKeyInfo）
    @SuppressWarnings("deprecation")
    private void startPackageReceiver() {
        packageReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                Uri data = intent.getData();
                String packageName = data == null ? "" : data.getSchemeSpecificPart();
                handler.post(() -> TaskInfoSummary.getInstance().setAppInstallInfo(action, packageName));
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addDataScheme("package");
        ContextCompat.registerReceiver(this, packageReceiver, filter, ContextCompat.RECEIVER_EXPORTED);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        monitorStarted = false;
        if (sensorManager != null && sensorListener != null) {
            sensorManager.unregisterListener(sensorListener);
        }
        sensorListener = null;

        if (mediaSession != null) {
            mediaSession.setActive(false);
            mediaSession.release();
            mediaSession = null;
        }

        if (packageReceiver != null) {
            try {
                unregisterReceiver(packageReceiver);
            } catch (Exception ignored) {
            }
            packageReceiver = null;
        }

        if (screenReceiver != null) {
            try {
                unregisterReceiver(screenReceiver);
            } catch (Exception ignored) {
            }
            screenReceiver = null;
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
