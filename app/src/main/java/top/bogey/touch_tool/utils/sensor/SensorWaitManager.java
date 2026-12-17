package top.bogey.touch_tool.utils.sensor;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.utils.event.EventBus;

// 传感器等待：按等待键登记一次监听，条件满足后置位；卡片轮询取值，用完必须注销
public class SensorWaitManager {
    // 与 R.array.sensor_watch_type 逐位对应
    private final static int[] SENSOR_TYPES = {
            Sensor.TYPE_ACCELEROMETER,
            Sensor.TYPE_MAGNETIC_FIELD,
            Sensor.TYPE_GYROSCOPE,
            Sensor.TYPE_LIGHT,
            Sensor.TYPE_PROXIMITY,
            Sensor.TYPE_GRAVITY,
            Sensor.TYPE_LINEAR_ACCELERATION,
            Sensor.TYPE_ROTATION_VECTOR,
            Sensor.TYPE_AMBIENT_TEMPERATURE,
            Sensor.TYPE_PRESSURE,
            Sensor.TYPE_RELATIVE_HUMIDITY,
            Sensor.TYPE_ORIENTATION,
            Sensor.TYPE_STEP_COUNTER
    };

    // 与 R.array.sensor_watch_rate 逐位对应
    private final static int[] SENSOR_RATES = {
            SensorManager.SENSOR_DELAY_FASTEST,
            SensorManager.SENSOR_DELAY_GAME,
            SensorManager.SENSOR_DELAY_UI,
            SensorManager.SENSOR_DELAY_NORMAL
    };

    private static final Map<String, Waiter> waiters = new ConcurrentHashMap<>();

    private SensorWaitManager() {
    }

    // 一次等待：类型、精度档、阈值，以及到达后的采样值
    public static class Waiter {
        private final String key;
        private final int typeIndex;
        private final float threshold;
        private final SensorManager manager;
        private SensorEventListener listener;
        private Sensor sensor;

        private volatile boolean arrived = false;
        private volatile float[] values;
        private volatile int accuracy = 0;
        private volatile long timestamp = 0;
        private volatile String error;

        Waiter(String key, SensorManager manager, int typeIndex, float threshold) {
            this.key = key;
            this.manager = manager;
            this.typeIndex = typeIndex;
            this.threshold = threshold;
        }

        public boolean isArrived() {
            return arrived;
        }

        public float[] getValues() {
            return values == null ? new float[0] : values;
        }

        public int getAccuracy() {
            return accuracy;
        }

        public long getTimestamp() {
            return timestamp;
        }

        public String getError() {
            return error;
        }

        // 阈值 <= 0 视为任意变化；否则任一通道绝对值达到阈值才触发
        private boolean matches(float[] eventValues) {
            if (threshold <= 0) return true;
            for (float value : eventValues) {
                if (Math.abs(value) >= threshold) return true;
            }
            return false;
        }
    }

    // 登记监听；设备不支持该传感器时返回带 error 的等待器
    public static Waiter register(String key, int typeIndex, int rateIndex, float threshold) {
        unregister(key);

        SensorManager manager = null;
        try {
            manager = (SensorManager) MainApplication.getInstance().getSystemService(Context.SENSOR_SERVICE);
        } catch (Exception ignored) {
        }
        Waiter waiter = new Waiter(key, manager, typeIndex, threshold);
        if (manager == null) {
            waiter.error = "传感器服务不可用";
            return waiter;
        }

        int type = sensorType(typeIndex);
        Sensor sensor = manager.getDefaultSensor(type);
        if (sensor == null) {
            waiter.error = "设备不支持该传感器";
            return waiter;
        }

        waiter.sensor = sensor;
        waiter.listener = new SensorEventListener() {
            @Override
            public void onSensorChanged(SensorEvent event) {
                if (waiter.arrived) return;
                float[] eventValues = event.values;
                if (eventValues == null) return;
                waiter.accuracy = event.accuracy;
                waiter.timestamp = event.timestamp;
                if (waiter.matches(eventValues)) {
                    waiter.values = eventValues.clone();
                    waiter.arrived = true;
                    // 传感器事件上总线（G6）：等待器本身仍走直接置位快路径，
                    // 总线供其它订阅者（多等待者解耦、未来按谓词过滤）复用
                    EventBus.emit(EventBus.EVENT_SENSOR_CHANGED, waiter.typeIndex, eventValues.clone(), event.accuracy);
                }
            }

            @Override
            public void onAccuracyChanged(Sensor changed, int accuracyValue) {
                waiter.accuracy = accuracyValue;
            }
        };
        manager.registerListener(waiter.listener, sensor, sensorRate(rateIndex));
        waiters.put(key, waiter);
        return waiter;
    }

    // 注销监听：卡片结束时必须调用，否则传感器一直占着采样
    public static void unregister(String key) {
        if (key == null) return;
        Waiter waiter = waiters.remove(key);
        if (waiter == null || waiter.manager == null || waiter.listener == null) return;
        try {
            waiter.manager.unregisterListener(waiter.listener, waiter.sensor);
        } catch (Exception ignored) {
        }
    }

    // 当前登记的等待数，调试用
    public static int waiterCount() {
        return waiters.size();
    }

    private static int sensorType(int index) {
        if (index < 0 || index >= SENSOR_TYPES.length) return SENSOR_TYPES[0];
        return SENSOR_TYPES[index];
    }

    private static int sensorRate(int index) {
        if (index < 0 || index >= SENSOR_RATES.length) return SENSOR_RATES[3];
        return SENSOR_RATES[index];
    }
}
