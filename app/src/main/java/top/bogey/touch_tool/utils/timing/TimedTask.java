package top.bogey.touch_tool.utils.timing;

import java.util.TimeZone;

// 定时任务模型（C7 第二步）：cron 文本 + 时区 + 错过策略，负责解析与下次触发时间计算
public class TimedTask {
    // 错过策略：跳过错过的触发点 / 错过只补一次
    public enum MissPolicy {SKIP, CATCH_UP}

    private final String cronText;
    private final String zoneId;
    private final MissPolicy missPolicy;
    private CronExpression expression;
    private String error;
    private long nextFireAt = -1;

    public TimedTask(String cronText, String zoneId, MissPolicy missPolicy) {
        this.cronText = cronText == null ? "" : cronText.trim();
        this.zoneId = zoneId == null || zoneId.isEmpty() ? TimeZone.getDefault().getID() : zoneId;
        this.missPolicy = missPolicy == null ? MissPolicy.SKIP : missPolicy;
    }

    // 解析：非法表达式记录错误信息，下次触发保持 -1
    public boolean parse() {
        if (expression != null) return true;
        if (error != null) return false;
        try {
            expression = CronExpression.parse(cronText, TimeZone.getTimeZone(zoneId));
            return true;
        } catch (IllegalArgumentException e) {
            error = e.getMessage();
            return false;
        }
    }

    public boolean isValid() {
        parse();
        return expression != null;
    }

    public String getError() {
        parse();
        return error;
    }

    public String getCronText() {
        return cronText;
    }

    public String getZoneId() {
        return zoneId;
    }

    public MissPolicy getMissPolicy() {
        return missPolicy;
    }

    // 下次触发时间：afterMillis 之后的第一次；缓存结果，调用方重排前先 reset()
    public long nextFireAt(long afterMillis) {
        if (!parse()) return -1;
        if (nextFireAt <= afterMillis) {
            nextFireAt = expression.nextAfter(afterMillis);
        }
        return nextFireAt;
    }

    // 重算：触发一次后调用，基于上次触发时间排下一次
    public long nextFireAfter(long lastFireAt) {
        if (!parse()) return -1;
        nextFireAt = expression.nextAfter(lastFireAt);
        return nextFireAt;
    }

    // 「错过」判定（C7 补一次策略）：上次触发后的第一次期望时间早于 now - thresholdMs 即认为错过，
    // 避免「重启时上次触发很久以前、但下一个触发点还没到」被误判为错过
    public boolean missedSince(long lastFireAt, long now, long thresholdMs) {
        if (!parse()) return false;
        if (lastFireAt <= 0) return false;
        long expectedNext = expression.nextAfter(lastFireAt);
        return expectedNext > 0 && expectedNext < now - thresholdMs;
    }

    public void reset() {
        expression = null;
        error = null;
        nextFireAt = -1;
    }
}
