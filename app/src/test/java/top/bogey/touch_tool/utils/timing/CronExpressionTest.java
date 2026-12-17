package top.bogey.touch_tool.utils.timing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Calendar;
import java.util.TimeZone;

// cron 解析与 nextAfter 边界（C7）：跨天/跨月/闰年/周序号/步长/OR 语义
public class CronExpressionTest {
    private final static TimeZone UTC = TimeZone.getTimeZone("UTC");

    private static long at(int year, int month, int day, int hour, int minute) {
        Calendar calendar = Calendar.getInstance(UTC);
        calendar.clear();
        calendar.set(year, month - 1, day, hour, minute, 0);
        return calendar.getTimeInMillis();
    }

    private static long next(String cron, long after) {
        return CronExpression.parse(cron, UTC).nextAfter(after);
    }

    @Test
    public void everyMinuteRollsToNextMinute() {
        long after = at(2026, 12, 1, 10, 30);
        assertEquals(at(2026, 12, 1, 10, 31), next("* * * * *", after));
    }

    @Test
    public void fixedTimeCrossesDay() {
        long after = at(2026, 12, 1, 10, 30);
        assertEquals(at(2026, 12, 2, 9, 0), next("0 9 * * *", after));
    }

    @Test
    public void monthEndRollsToNextMonth() {
        long after = at(2026, 12, 31, 23, 59);
        assertEquals(at(2027, 1, 1, 0, 0), next("0 0 1 * *", after));
    }

    @Test
    public void leapYearFebruary29OnlyOnLeapYears() {
        // 2028 是闰年：从 2027 年 6 月起下一次 2 月 29 日是 2028 年
        assertEquals(at(2028, 2, 29, 0, 0), next("0 0 29 2 *", at(2027, 6, 1, 0, 0)));
        // 2026 不是闰年：从 2026 年 6 月起要等到 2028 年（2027 无 2/29）
        assertEquals(at(2028, 2, 29, 0, 0), next("0 0 29 2 *", at(2026, 6, 1, 0, 0)));
    }

    @Test
    public void weekdayMappingMondayIsOne() {
        // 2026-12-07 是周一（查日历验证），从周日晚上 8 点起下一次「周一 9:30」就是 12-07
        long after = at(2026, 12, 6, 20, 0);
        assertEquals(at(2026, 12, 7, 9, 30), next("30 9 * * 1", after));
    }

    @Test
    public void sundayAcceptsZeroAndSeven() {
        // 2026-12-06 是周日；0 与 7 都应命中同一天
        long after = at(2026, 12, 5, 20, 0);
        long fromZero = next("0 8 * * 0", after);
        long fromSeven = next("0 8 * * 7", after);
        assertEquals(at(2026, 12, 6, 8, 0), fromZero);
        assertEquals(fromZero, fromSeven);
    }

    @Test
    public void domAndDowRestrictedUseOrSemantics() {
        // 「每月 5 号 或 每周六」：2026-12-05 是周六但即使不是也命中（日=5）
        long after = at(2026, 12, 4, 12, 0);
        // 12-05 恰好周六，取 12-05；换一个场景：从 12-06 起，下一个周六 12-12
        assertEquals(at(2026, 12, 5, 6, 0), next("0 6 5 * 6", after));
        assertEquals(at(2026, 12, 12, 6, 0), next("0 6 5 * 6", at(2026, 12, 6, 0, 0)));
    }

    @Test
    public void rangeWithStep() {
        // 工作日的 10 点和 15 点
        long after = at(2026, 12, 4, 9, 0); // 周五
        assertEquals(at(2026, 12, 4, 10, 0), next("0 10,15 * * 1-5", after));
        assertEquals(at(2026, 12, 4, 15, 0), next("0 10,15 * * 1-5", at(2026, 12, 4, 10, 1)));
        // 周五 15 点后跳到下周一 10 点
        assertEquals(at(2026, 12, 7, 10, 0), next("0 10,15 * * 1-5", at(2026, 12, 4, 15, 1)));
    }

    @Test
    public void minuteStep() {
        long after = at(2026, 12, 1, 10, 0);
        assertEquals(at(2026, 12, 1, 10, 5), next("*/5 * * * *", after));
        assertEquals(at(2026, 12, 1, 10, 55), next("*/5 * * * *", at(2026, 12, 1, 10, 51)));
    }

    @Test
    public void questionMarkActsAsWildcard() {
        long after = at(2026, 12, 1, 10, 30);
        assertEquals(at(2026, 12, 2, 0, 0), next("0 0 ? * ?", after));
    }

    @Test
    public void parseErrorsAreReadable() {
        assertTrue(CronExpression.validate("") != null);
        assertTrue(CronExpression.validate("* * * *") != null);
        assertTrue(CronExpression.validate("* * * * * *") != null);
        assertTrue(CronExpression.validate("60 * * * *") != null);
        assertTrue(CronExpression.validate("* 24 * * *") != null);
        assertTrue(CronExpression.validate("* * 0 * *") != null);
        assertTrue(CronExpression.validate("* * * 13 *") != null);
        assertTrue(CronExpression.validate("* * * * 8") != null);
        assertTrue(CronExpression.validate("a * * * *") != null);
        assertTrue(CronExpression.validate("* * * * */0") != null);
        assertNull(CronExpression.validate("*/5 9-17 * * 1-5"));
    }

    @Test
    public void noOccurrenceReturnsMinusOne() {
        // 不存在的日期组合永远不触发
        assertEquals(-1, next("0 0 31 2 *", at(2026, 1, 1, 0, 0)));
    }

    // 「错过」判定（补一次策略）：上次触发后的第一次期望时间早于 now-阈值才算错过
    @Test
    public void missedSinceUsesExpectedNextAfterLastFire() {
        TimedTask task = new TimedTask("0 9 * * *", "UTC", TimedTask.MissPolicy.CATCH_UP);

        // 上次触发 2026-12-01 09:00（当日 09:00 已触发）：重启在当日 08:00（下一个 09:00 未到）→ 不算错过
        assertFalse(task.missedSince(at(2026, 12, 1, 9, 0), at(2026, 12, 2, 8, 0), 60_000));
        // 重启在当日 10:00（09:00 已被错过）→ 算错过
        assertTrue(task.missedSince(at(2026, 12, 1, 9, 0), at(2026, 12, 2, 10, 0), 60_000));
        // 阈值窗口内（刚错过 1 分钟以内）不算
        assertFalse(task.missedSince(at(2026, 12, 1, 9, 0), at(2026, 12, 2, 9, 1), 60_000));
        // 从未触发过 → 不算错过
        assertFalse(task.missedSince(-1, at(2026, 12, 2, 10, 0), 60_000));
    }
}
