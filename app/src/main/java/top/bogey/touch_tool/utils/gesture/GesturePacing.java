package top.bogey.touch_tool.utils.gesture;

import android.graphics.Point;
import android.graphics.Rect;
import android.os.Build;
import android.view.Display;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.DisplayGesture;
import top.bogey.touch_tool.ui.custom.float_view.TouchPathFloatView;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;

// 拟人化手势节奏：落指停顿、按住时长、轨迹轻微抖动/弧线、时长浮动；瞬时模式供回放/测试
public final class GesturePacing {
    private static final Random RANDOM = new Random();
    private static volatile Boolean instantOverride = null;

    private GesturePacing() {
    }

    public static boolean isInstant() {
        Boolean override = instantOverride;
        if (override != null) return override;
        try {
            return SettingSaver.TASK_GESTURE_PACING.get() == 1;
        } catch (Throwable e) {
            return false;
        }
    }

    // 单测/回放时强制自然或瞬时
    public static void setInstantForTest(Boolean instant) {
        instantOverride = instant;
    }

    public static void beforeGesture(TaskRunnable runnable) {
        if (runnable == null || isInstant()) return;
        runnable.sleep(30 + RANDOM.nextInt(91));
    }

    // 单击按住 50–120ms 级别；长按只加长不缩短
    public static int pressDuration(int base) {
        if (isInstant()) return base;
        if (base <= 150) {
            return Math.min(120, base + RANDOM.nextInt(71));
        }
        int extra = Math.max(0, base * 8 / 100);
        return base + (extra <= 0 ? 0 : RANDOM.nextInt(extra + 1));
    }

    // 元素内随机落点：不超过宽高 1/5、最多 maxOffset 像素
    public static Point offsetInRect(Rect rect, int maxOffset) {
        if (rect == null) return newPoint(0, 0);
        int width = rect.right - rect.left;
        int height = rect.bottom - rect.top;
        if (width <= 0 || height <= 0) return newPoint(rect.left, rect.top);
        Point center = newPoint(rect.left + width / 2, rect.top + height / 2);
        if (isInstant()) return center;
        int limitX = Math.min(maxOffset, Math.max(0, width / 5));
        int limitY = Math.min(maxOffset, Math.max(0, height / 5));
        int x = center.x + randomBetween(-limitX, limitX);
        int y = center.y + randomBetween(-limitY, limitY);
        x = Math.max(rect.left + 1, Math.min(rect.right - 1, x));
        y = Math.max(rect.top + 1, Math.min(rect.bottom - 1, y));
        return newPoint(x, y);
    }

    // 坐标点最多偏 3px
    public static Point offsetPoint(int x, int y) {
        if (isInstant()) return newPoint(x, y);
        return newPoint(x + randomBetween(-3, 3), y + randomBetween(-3, 3));
    }

    // 不用 Point(x,y) 构造：单测里 android.jar 的构造器是空实现，直接写字段
    private static Point newPoint(int x, int y) {
        Point point = new Point();
        point.x = x;
        point.y = y;
        return point;
    }

    // 两种录制手势共用坐标换算、拟人化节奏与按屏投递。
    public static void playPath(TaskRunnable runnable, int displayId, PinTouchPath path, float speed,
                                int offsetX, int offsetY, boolean forceTrace, boolean showTrace) {
        beforeGesture(runnable);
        if (runnable.isCurrentInterrupt() || runnable.getDisplayId() != displayId) return;
        MainApplication app = MainApplication.getInstance();
        boolean virtual = displayId != Display.DEFAULT_DISPLAY;
        List<PinTouchPath.PathPart> points = virtual
                ? path.getPathPartsForDisplay(DisplayUtil.getScreenArea(app, displayId))
                : path.getPathParts(EAnchor.TOP_LEFT);
        List<PinTouchPath.PathPart> paced = pacePath(points);
        if (virtual) {
            paced.forEach(part -> part.offset(offsetX, offsetY));
            runnable.playDisplayGesture(displayId, paced, speed);
            return;
        }
        MainAccessibilityService service = app.getService();
        if (service == null || paced.isEmpty()) return;
        CountDownLatch done = new CountDownLatch(1);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            service.runGesture(path.getStrokesList(paced, speed, offsetX, offsetY), result -> done.countDown());
        } else {
            service.runGesture(path.getStrokes(paced, speed, offsetX, offsetY), result -> done.countDown());
        }
        if (showTrace) {
            paced.forEach(part -> part.offset(offsetX, offsetY));
            TouchPathFloatView.showGesture(paced, speed, forceTrace);
        }
        awaitGesture(runnable, done);
    }

    // 等待触摸完成后再走下一张卡，副屏点击和长按保留准确的时长。
    public static boolean press(TaskRunnable runnable, int displayId, int x, int y, int duration) {
        if (x < 0 || y < 0 || duration <= 0 || runnable.isCurrentInterrupt() || runnable.getDisplayId() != displayId) {
            return false;
        }
        if (displayId != Display.DEFAULT_DISPLAY) {
            return runnable.playDisplayGesture(displayId, DisplayGesture.press(x, y, duration), 1f);
        }
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null) return false;
        CountDownLatch done = new CountDownLatch(1);
        boolean[] success = {false};
        service.runGesture(displayId, x, y, duration, result -> {
            success[0] = result;
            done.countDown();
        });
        awaitGesture(runnable, done);
        return done.getCount() == 0 && success[0];
    }

    // 回调先于等待到达时也能结束，任务停止时解除等待。
    public static void awaitGesture(TaskRunnable runnable, CountDownLatch done) {
        try {
            while (!runnable.isCurrentInterrupt() && !done.await(100, TimeUnit.MILLISECONDS)) {
                // 等待系统手势回调。
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // 拷贝一份轨迹并做节奏化：时间 ±8%、坐标 ±2px、单指轨迹中段加轻微弧线
    public static List<PinTouchPath.PathPart> pacePath(List<PinTouchPath.PathPart> source) {
        if (source == null || source.isEmpty()) return new ArrayList<>();
        List<PinTouchPath.PathPart> parts = new ArrayList<>(source.size());
        for (PinTouchPath.PathPart part : source) {
            PinTouchPath.PathPart copy = new PinTouchPath.PathPart(part);
            if (!isInstant()) {
                int time = Math.max(1, Math.round(part.getTime() * (0.92f + RANDOM.nextFloat() * 0.16f)));
                copy.setTime(time);
                for (PinTouchPath.PathPoint point : copy.getPoints()) {
                    point.offset(randomBetween(-2, 2), randomBetween(-2, 2));
                }
            }
            parts.add(copy);
        }
        if (!isInstant() && parts.size() >= 3) {
            addSlightArc(parts);
        }
        return parts;
    }

    // 只处理单指轨迹：给中段关键点加一个垂直于前后连线的轻微偏移（≤6% 距离且 ≤30px）
    private static void addSlightArc(List<PinTouchPath.PathPart> parts) {
        int fingerId = -1;
        for (PinTouchPath.PathPart part : parts) {
            if (part.getPoints().size() != 1) return;
            if (fingerId < 0) {
                fingerId = part.getPoints().iterator().next().getId();
            } else if (part.getPoints().iterator().next().getId() != fingerId) {
                return;
            }
        }
        if (fingerId < 0) return;
        for (int i = 1; i < parts.size() - 1; i++) {
            PinTouchPath.PathPoint prev = parts.get(i - 1).getPoint(fingerId);
            PinTouchPath.PathPoint current = parts.get(i).getPoint(fingerId);
            PinTouchPath.PathPoint next = parts.get(i + 1).getPoint(fingerId);
            if (prev == null || current == null || next == null) continue;
            double dx = next.x - prev.x;
            double dy = next.y - prev.y;
            double length = Math.hypot(dx, dy);
            if (length < 1) continue;
            double amplitude = Math.min(30, length * 0.06);
            if (amplitude < 1) continue;
            double sign = RANDOM.nextBoolean() ? 1 : -1;
            int offsetX = (int) Math.round(-dy / length * amplitude * sign);
            int offsetY = (int) Math.round(dx / length * amplitude * sign);
            current.offset(offsetX, offsetY);
        }
    }

    private static int randomBetween(int min, int max) {
        if (max <= min) return min;
        return min + RANDOM.nextInt(max - min + 1);
    }
}
