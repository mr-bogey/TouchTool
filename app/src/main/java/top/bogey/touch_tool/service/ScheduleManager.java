package top.bogey.touch_tool.service;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.os.Build;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import top.bogey.touch_tool.utils.AppLog;

// 定时调度器（C7 第一步）：收拢 AlarmManager 的排期/取消/快照，
// 精确闹钟权限可用走 setAlarmClock，否则 setAndAllowWhileIdle 兜底；
// 所有调用点（时间/日出日落/倒计时/自动备份/延迟删除/cron）统一用这里
public class ScheduleManager {
    // 一次排期登记：键稳定可重复取消；快照与开机重建靠它
    public static class Entry {
        private final String key;
        private final long atMillis;
        private final PendingIntent pendingIntent;

        Entry(String key, long atMillis, PendingIntent pendingIntent) {
            this.key = key;
            this.atMillis = atMillis;
            this.pendingIntent = pendingIntent;
        }

        public String getKey() {
            return key;
        }

        public long getAtMillis() {
            return atMillis;
        }

        public PendingIntent getPendingIntent() {
            return pendingIntent;
        }
    }

    private static final Map<String, Entry> entries = new ConcurrentHashMap<>();
    // 各键最近一次真实触发时间（毫秒），跨重启保留：cron「错过补一次」的判定依据
    private static final com.tencent.mmkv.MMKV lastFireStore = com.tencent.mmkv.MMKV.defaultMMKV();
    private static final String LAST_FIRE_PREFIX = "schedule_last_fire_";

    private ScheduleManager() {
    }

    // 记录一次真实触发（闹钟到点执行时由调用方记录，如 InstantActivity.doAction）
    public static void recordLastFire(String key, long atMillis) {
        if (key == null || atMillis <= 0) return;
        lastFireStore.encode(LAST_FIRE_PREFIX + key, atMillis);
    }

    // 上次真实触发时间；没有记录返回 -1
    public static long getLastFire(String key) {
        if (key == null) return -1;
        return lastFireStore.decodeLong(LAST_FIRE_PREFIX + key, -1);
    }

    // 排期：精确权限可用 → setAlarmClock；否则 setAndAllowWhileIdle（允许延迟但不丢触发）
    public static void schedule(Context context, String key, PendingIntent pendingIntent, long atMillis) {
        if (context == null || key == null || pendingIntent == null) return;
        if (atMillis <= System.currentTimeMillis()) return;

        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager == null) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (manager.canScheduleExactAlarms()) {
                AlarmManager.AlarmClockInfo clockInfo = new AlarmManager.AlarmClockInfo(atMillis, null);
                manager.setAlarmClock(clockInfo, pendingIntent);
            } else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pendingIntent);
            }
        } else {
            AlarmManager.AlarmClockInfo clockInfo = new AlarmManager.AlarmClockInfo(atMillis, null);
            manager.setAlarmClock(clockInfo, pendingIntent);
        }
        entries.put(key, new Entry(key, atMillis, pendingIntent));
    }

    // 取消：从登记表摘除并取消系统闹钟
    public static void cancel(Context context, String key) {
        if (key == null) return;
        Entry entry = entries.remove(key);
        if (entry == null) return;
        if (context != null) {
            AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (manager != null) manager.cancel(entry.getPendingIntent());
        }
    }

    public static boolean isScheduled(String key) {
        return key != null && entries.containsKey(key);
    }

    // 当前登记的排期快照（调试/开机重建用）
    public static List<Entry> snapshot() {
        return new ArrayList<>(entries.values());
    }

    // 开机重建：已过期的丢弃，仍在未来的重新排一次（闹钟在进程重启后丢失）
    public static void rescheduleAll(Context context) {
        long now = System.currentTimeMillis();
        for (Entry entry : snapshot()) {
            if (entry.getAtMillis() <= now) {
                entries.remove(entry.getKey());
                continue;
            }
            schedule(context, entry.getKey(), entry.getPendingIntent(), entry.getAtMillis());
        }
        AppLog.d("调度", "rescheduleAll: 剩余 " + entries.size() + " 项");
    }

    // 清空全部（无障碍停用时）
    public static void cancelAll(Context context) {
        for (Entry entry : snapshot()) {
            cancel(context, entry.getKey());
        }
    }

    // 调试快照：键、触发时间与剩余毫秒
    public static String debugSnapshot() {
        StringBuilder builder = new StringBuilder("schedules=").append(entries.size());
        for (Entry entry : entries.values()) {
            builder.append("\n  ").append(entry.getKey())
                    .append(" at=").append(entry.getAtMillis())
                    .append(" remain=").append(entry.getAtMillis() - System.currentTimeMillis()).append("ms");
        }
        return builder.toString();
    }
}
