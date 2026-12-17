package top.bogey.touch_tool.utils.timing;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeSet;

// cron 表达式解析与下次触发计算（C7）：五段式「分 时 日 月 周」，
// 支持 *、?、列表、范围、步长；日与周同时受限时按标准 cron 的 OR 语义
public class CronExpression {
    // 最多往后扫的年数：找不到就返回 -1，避免死循环
    public final static int MAX_SCAN_YEARS = 8;

    private final Set<Integer> minutes;
    private final Set<Integer> hours;
    private final Set<Integer> daysOfMonth;
    private final Set<Integer> months;
    private final Set<Integer> daysOfWeek;
    private final boolean domRestricted;
    private final boolean dowRestricted;
    private final TimeZone zone;

    // 解析失败抛 IllegalArgumentException，message 为可读的中文错误
    public static CronExpression parse(String text, TimeZone zone) {
        if (text == null || text.trim().isEmpty()) throw new IllegalArgumentException("cron 表达式为空");
        String[] fields = text.trim().split("\\s+");
        if (fields.length != 5) throw new IllegalArgumentException("cron 需要 5 个字段（分 时 日 月 周），当前 " + fields.length + " 个");

        Set<Integer> minutes = parseField(fields[0], 0, 59, false, "分");
        Set<Integer> hours = parseField(fields[1], 0, 23, false, "时");
        Set<Integer> daysOfMonth = parseField(fields[2], 1, 31, true, "日");
        Set<Integer> months = parseField(fields[3], 1, 12, false, "月");
        Set<Integer> daysOfWeek = parseField(fields[4], 0, 7, true, "周");
        // cron 里 7 与 0 都表示周日，统一成 0
        if (daysOfWeek.contains(7)) {
            daysOfWeek.remove(7);
            daysOfWeek.add(0);
        }
        return new CronExpression(minutes, hours, daysOfMonth, months, daysOfWeek,
                isRestricted(fields[2]), isRestricted(fields[4]), zone);
    }

    // 校验：返回 null 表示合法，否则返回错误信息（供动作 check() 用）
    public static String validate(String text) {
        try {
            parse(text, TimeZone.getDefault());
            return null;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    // 字段是否显式受限（不是 * 或 ?）
    private static boolean isRestricted(String field) {
        return !field.equals("*") && !field.equals("?");
    }

    private CronExpression(Set<Integer> minutes, Set<Integer> hours, Set<Integer> daysOfMonth,
                           Set<Integer> months, Set<Integer> daysOfWeek,
                           boolean domRestricted, boolean dowRestricted, TimeZone zone) {
        this.minutes = minutes;
        this.hours = hours;
        this.daysOfMonth = daysOfMonth;
        this.months = months;
        this.daysOfWeek = daysOfWeek;
        this.domRestricted = domRestricted;
        this.dowRestricted = dowRestricted;
        this.zone = zone == null ? TimeZone.getDefault() : zone;
    }

    // 字段解析：条目= * | ? | 数值 | 范围 | 范围/步长 | */步长；逗号分隔；越界报错
    private static Set<Integer> parseField(String field, int min, int max, boolean allowQuestion, String name) {
        Set<Integer> values = new TreeSet<>();
        for (String part : field.split(",")) {
            if (part.isEmpty()) throw new IllegalArgumentException(name + " 字段存在空条目");
            int step = 1;
            String range = part;
            int slash = part.indexOf('/');
            if (slash >= 0) {
                range = part.substring(0, slash);
                try {
                    step = Integer.parseInt(part.substring(slash + 1));
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException(name + " 字段步长不是数字：" + part);
                }
                if (step <= 0) throw new IllegalArgumentException(name + " 字段步长必须大于 0：" + part);
            }

            int start;
            int end;
            if (range.equals("*") || range.equals("?")) {
                if (range.equals("?") && !allowQuestion) throw new IllegalArgumentException(name + " 字段不支持 ?");
                start = min;
                end = max;
            } else {
                int dash = range.indexOf('-');
                if (dash >= 0) {
                    try {
                        start = Integer.parseInt(range.substring(0, dash));
                        end = Integer.parseInt(range.substring(dash + 1));
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException(name + " 字段数值不合法：" + part);
                    }
                } else {
                    try {
                        start = Integer.parseInt(range);
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException(name + " 字段数值不合法：" + part);
                    }
                    end = slash >= 0 ? max : start;
                }
            }
            if (start < min || end > max || start > end) {
                throw new IllegalArgumentException(name + " 字段越界（允许 " + min + "–" + max + "）：" + part);
            }
            for (int value = start; value <= end; value += step) {
                values.add(value);
            }
        }
        return values;
    }

    // 下次触发时间（秒归零）；afterMillis 之后的第一次，找不到返回 -1
    public long nextAfter(long afterMillis) {
        Calendar startCal = Calendar.getInstance(zone);
        startCal.setTimeInMillis(afterMillis);
        startCal.set(Calendar.SECOND, 0);
        startCal.set(Calendar.MILLISECOND, 0);
        startCal.add(Calendar.MINUTE, 1);
        long start = startCal.getTimeInMillis();
        long limit = start + (long) MAX_SCAN_YEARS * 366 * 24 * 3600 * 1000;

        List<Integer> sortedHours = new ArrayList<>(hours);
        List<Integer> sortedMinutes = new ArrayList<>(minutes);

        // 逐天扫描：月与日/周匹配的日期里找最早的 时:分
        Calendar day = (Calendar) startCal.clone();
        while (day.getTimeInMillis() <= limit) {
            int dom = day.get(Calendar.DAY_OF_MONTH);
            int month = day.get(Calendar.MONTH) + 1;
            int javaDow = day.get(Calendar.DAY_OF_WEEK); // 1=周日 … 7=周六
            int cronDow = javaDow == Calendar.SUNDAY ? 0 : javaDow - 1; // 0=周日，1=周一 …

            if (months.contains(month) && dayMatches(dom, cronDow)) {
                Calendar candidate = (Calendar) day.clone();
                for (int hour : sortedHours) {
                    for (int minute : sortedMinutes) {
                        candidate.set(Calendar.HOUR_OF_DAY, hour);
                        candidate.set(Calendar.MINUTE, minute);
                        candidate.set(Calendar.SECOND, 0);
                        candidate.set(Calendar.MILLISECOND, 0);
                        if (candidate.getTimeInMillis() >= start) return candidate.getTimeInMillis();
                    }
                }
            }
            day.add(Calendar.DAY_OF_MONTH, 1);
        }
        return -1;
    }

    // 日/周匹配：都受限按 OR（任一命中），只受限一个按它，都不受限恒真
    private boolean dayMatches(int dom, int cronDow) {
        if (domRestricted && dowRestricted) return daysOfMonth.contains(dom) || daysOfWeek.contains(cronDow);
        if (domRestricted) return daysOfMonth.contains(dom);
        if (dowRestricted) return daysOfWeek.contains(cronDow);
        return true;
    }

    public TimeZone getZone() {
        return zone;
    }

    @Override
    public String toString() {
        return "CronExpression{minutes=" + minutes + ", hours=" + hours + ", daysOfMonth=" + daysOfMonth
                + ", months=" + months + ", daysOfWeek=" + daysOfWeek + "}";
    }
}
