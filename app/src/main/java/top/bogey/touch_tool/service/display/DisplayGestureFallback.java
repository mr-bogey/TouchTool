package top.bogey.touch_tool.service.display;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Looper;
import android.os.SystemClock;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath.PathPart;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath.PathPoint;
import top.bogey.touch_tool.service.super_user.CmdResult;

import static top.bogey.touch_tool.service.display.InjectResult.Channel.ACCESSIBILITY;
import static top.bogey.touch_tool.service.display.InjectResult.Channel.SHELL;

// 只有完整的单指单笔轨迹能安全地交给备用通道。
final class DisplayGestureFallback {
    private DisplayGestureFallback() {
    }

    record Stroke(int[] xs, int[] ys, int duration) {
        // input swipe 只保留首尾，明显拐弯、折返的路径不能截成直线。
        String shellCommand() {
            int last = xs.length - 1;
            double dx = xs[last] - xs[0];
            double dy = ys[last] - ys[0];
            double length = Math.hypot(dx, dy);
            double furthest = 0;
            double tolerance = Math.max(3, length * 0.05);
            for (int i = 1; i < last; i++) {
                double x = xs[i] - xs[0];
                double y = ys[i] - ys[0];
                if (length == 0) {
                    if (x != 0 || y != 0) return null;
                    continue;
                }
                double along = (x * dx + y * dy) / length;
                if (Math.abs(x * dy - y * dx) > tolerance * length
                        || along < furthest - tolerance || along > length + tolerance) return null;
                furthest = Math.max(furthest, along);
            }
            return "input swipe " + xs[0] + " " + ys[0] + " " + xs[last] + " " + ys[last] + " " + duration;
        }
    }

    // 坐标已按屏换算，沿用主通道的边界和每段时长下限。
    static Stroke singleStroke(List<PathPart> parts, Rect bounds, float speed) {
        if (parts.isEmpty()) return null;
        int[] xs = new int[parts.size()];
        int[] ys = new int[parts.size()];
        int id = -1;
        int duration = 0;
        for (int i = 0; i < parts.size(); i++) {
            PathPart part = parts.get(i);
            if (part.getPoints().size() != 1) return null;
            PathPoint point = part.getPoints().iterator().next();
            if (i == 0) id = point.getId();
            if (point.getId() != id || (point.isEnd() && i + 1 < parts.size())) return null;
            long ms = Math.max(1, (long) (part.getTime() / (double) speed));
            if (ms > 10000 - duration) return null;
            duration += (int) ms;
            xs[i] = Math.max(bounds.left, Math.min(bounds.right - 1, point.x));
            ys[i] = Math.max(bounds.top, Math.min(bounds.bottom - 1, point.y));
        }
        return new Stroke(xs, ys, duration);
    }

    // 无障碍接单后即使被取消也可能已经触屏，只在未接单时尝试按屏命令。
    static void run(IDisplayService service, AccessibilityService accessibility, int displayId,
                    Stroke stroke, BooleanSupplier cancelled,
                    List<InjectResult> attempts) throws InterruptedException {
        if (displayId <= 0 || cancelled.getAsBoolean()) return;
        if (accessibility != null && DisplayCapability.isApiSupported()
                && Looper.myLooper() != Looper.getMainLooper()) {
            if (dispatch(accessibility, displayId, stroke, cancelled, attempts)) return;
        } else {
            attempts.add(InjectResult.none("无障碍按屏手势不可用"));
        }
        String command = stroke.shellCommand();
        if (command == null) {
            attempts.add(InjectResult.none("按屏命令无法保留曲线或折返"));
            return;
        }
        if (cancelled.getAsBoolean()) return;
        long start = SystemClock.uptimeMillis();
        try {
            CmdResult result = service.runCommandOnDisplay(displayId, command);
            long elapsed = SystemClock.uptimeMillis() - start;
            attempts.add(result != null && result.getResult() ? InjectResult.ok(SHELL, elapsed)
                    : InjectResult.failed(SHELL, elapsed, "按屏滑动命令失败"));
        } catch (RuntimeException e) {
            attempts.add(InjectResult.failed(SHELL, SystemClock.uptimeMillis() - start, e.getClass().getSimpleName()));
        }
    }

    // 区分系统拒绝、接单后取消、回调超时。回调不再触发任务统计，避免重复计数。
    private static boolean dispatch(AccessibilityService service, int displayId, Stroke stroke,
                                    BooleanSupplier cancelled, List<InjectResult> attempts) throws InterruptedException {
        long start = SystemClock.uptimeMillis();
        CountDownLatch done = new CountDownLatch(1);
        class Callback extends AccessibilityService.GestureResultCallback {
            boolean completed;

            @Override
            public void onCompleted(GestureDescription gestureDescription) {
                completed = true;
                done.countDown();
            }

            @Override
            public void onCancelled(GestureDescription gestureDescription) {
                done.countDown();
            }
        }
        Callback callback = new Callback();
        try {
            Path path = new Path();
            path.moveTo(stroke.xs[0], stroke.ys[0]);
            for (int i = 1; i < stroke.xs.length; i++) path.lineTo(stroke.xs[i], stroke.ys[i]);
            GestureDescription gesture = new GestureDescription.Builder().setDisplayId(displayId)
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, stroke.duration)).build();
            if (cancelled.getAsBoolean()) return true;
            if (!service.dispatchGesture(gesture, callback, null)) {
                attempts.add(InjectResult.failed(ACCESSIBILITY, SystemClock.uptimeMillis() - start, "系统拒绝下发"));
                return false;
            }
        } catch (RuntimeException e) {
            attempts.add(InjectResult.failed(ACCESSIBILITY, SystemClock.uptimeMillis() - start, e.getClass().getSimpleName()));
            return !(e instanceof SecurityException || e instanceof IllegalArgumentException);
        }
        while (!done.await(50, TimeUnit.MILLISECONDS)) {
            long elapsed = SystemClock.uptimeMillis() - start;
            if (cancelled.getAsBoolean() || elapsed > stroke.duration + 1500) {
                attempts.add(InjectResult.failed(ACCESSIBILITY, elapsed, "任务取消或回调超时"));
                return true;
            }
        }
        long elapsed = SystemClock.uptimeMillis() - start;
        attempts.add(callback.completed ? InjectResult.ok(ACCESSIBILITY, elapsed)
                : InjectResult.failed(ACCESSIBILITY, elapsed, "系统取消手势"));
        return true;
    }
}
