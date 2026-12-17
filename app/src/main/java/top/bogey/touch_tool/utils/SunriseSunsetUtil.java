package top.bogey.touch_tool.utils;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * 日出日落计算：NOAA 简化公式，天顶角 90.833°（官方日出日落定义）。
 */
public class SunriseSunsetUtil {

    // 计算 timeMillis 当天/明天的日出或日落本地毫秒时刻（带分钟偏移）
    public static long nextOccurrence(long timeMillis, double lat, double lng, boolean rise, int offsetMinute) {
        long today = calcForDate(timeMillis, lat, lng, rise);
        long now = timeMillis + 30 * 1000;
        if (today > now) return today + offsetMinute * 60_000L;
        // 今天已过，算明天
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(timeMillis);
        calendar.add(Calendar.DAY_OF_MONTH, 1);
        long tomorrow = calcForDate(calendar.getTimeInMillis(), lat, lng, rise);
        return tomorrow + offsetMinute * 60_000L;
    }

    // 计算 timeMillis 当天的日出/日落本地毫秒时刻
    public static long calcForDate(long timeMillis, double lat, double lng, boolean rise) {
        Calendar date = Calendar.getInstance();
        date.setTimeInMillis(timeMillis);
        int dayOfYear = date.get(Calendar.DAY_OF_YEAR);

        double lngHour = lng / 15.0;
        double t = dayOfYear + ((rise ? 6.0 : 18.0) - lngHour) / 24.0;

        // 太阳平近点角
        double m = 0.9856 * t - 3.289;
        // 太阳真黄经
        double l = m + 1.916 * Math.sin(Math.toRadians(m)) + 0.020 * Math.sin(Math.toRadians(2 * m)) + 282.634;
        if (l < 0) l += 360;
        if (l >= 360) l -= 360;

        // 太阳赤经（修正到正确象限）
        double ra = Math.toDegrees(Math.atan(0.91764 * Math.tan(Math.toRadians(l))));
        double lQuadrant = Math.floor(l / 90.0) * 90.0;
        double raQuadrant = Math.floor(ra / 90.0) * 90.0;
        ra = ra + (lQuadrant - raQuadrant);
        ra /= 15.0;

        // 太阳赤纬
        double sinDec = 0.39782 * Math.sin(Math.toRadians(l));
        double cosDec = Math.cos(Math.asin(sinDec));

        // 太阳时角
        double cosH = (Math.cos(Math.toRadians(90.8333)) - sinDec * Math.sin(Math.toRadians(lat)))
                / (cosDec * Math.cos(Math.toRadians(lat)));
        if (cosH > 1) cosH = 1;   // 极昼
        if (cosH < -1) cosH = -1; // 极夜
        double h = rise ? 360 - Math.toDegrees(Math.acos(cosH)) : Math.toDegrees(Math.acos(cosH));
        h /= 15.0;

        // 当地时间（小时）
        double tLocal = h + ra - 0.06571 * t - 6.622;
        // 换算为本地时区
        TimeZone zone = TimeZone.getDefault();
        double offsetHours = zone.getOffset(timeMillis) / 3600000.0;
        double localHours = tLocal - lngHour + offsetHours;
        localHours = ((localHours % 24) + 24) % 24;

        // 当天零点 + 时刻
        Calendar start = Calendar.getInstance();
        start.setTimeInMillis(timeMillis);
        start.set(Calendar.HOUR_OF_DAY, 0);
        start.set(Calendar.MINUTE, 0);
        start.set(Calendar.SECOND, 0);
        start.set(Calendar.MILLISECOND, 0);
        return start.getTimeInMillis() + (long) (localHours * 3600000);
    }
}
