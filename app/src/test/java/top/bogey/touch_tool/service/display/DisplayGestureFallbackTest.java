package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import android.graphics.Rect;

import org.junit.Test;

import java.util.List;

import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath.PathPart;

public class DisplayGestureFallbackTest {
    // JVM 的 Android 桩不填充坐标，直接写入字段。
    private static PathPart part(int time, int x, int y) {
        PathPart part = new PathPart(time, x, y);
        part.getPoint(0).x = x;
        part.getPoint(0).y = y;
        return part;
    }

    // 首尾按屏裁剪，倍率按段计算，命令显式绑定目标屏。
    @Test
    public void clampsCoordinatesAndKeepsDuration() {
        Rect bounds = new Rect();
        bounds.right = 640;
        bounds.bottom = 480;
        var path = List.of(part(0, 200, 501), part(120, 201, 300), part(200, 200, -2));
        var stroke = DisplayGestureFallback.singleStroke(path, bounds, 2);
        assertEquals("input -d 37 swipe 200 479 200 0 161",
                DisplayCommand.build(37, stroke.shellCommand()).command);
        assertEquals("input swipe 80 60 80 60 650", DisplayGestureFallback
                .singleStroke(List.of(part(650, 80, 60)), bounds, 1).shellCommand());
    }

    // 不把多指、分笔、过长的手势降级为一次滑动。
    @Test
    public void rejectsUnsupportedGestures() {
        Rect bounds = new Rect();
        PathPart first = part(10, 50, 60);
        PathPart second = part(20, 30, 40);
        first.getPoint(0).setEnd(true);
        assertNull(DisplayGestureFallback.singleStroke(List.of(first, second), bounds, 1));
        second.addPoint(1, 2, 3);
        assertNull(DisplayGestureFallback.singleStroke(List.of(second), bounds, 1));
        assertNull(DisplayGestureFallback.singleStroke(List.of(part(6000, 8, 9)), bounds, 0.5f));
    }

    // 按屏命令无法保留折返或拐点。
    @Test
    public void rejectsCurvesAndReversalsForShell() {
        assertNull(new DisplayGestureFallback.Stroke(new int[]{1, 100, 1}, new int[]{0, 60, 100}, 100).shellCommand());
        assertNull(new DisplayGestureFallback.Stroke(new int[]{1, 1, 1}, new int[]{0, 90, 10}, 100).shellCommand());
        assertFalse(DisplayFailureReason.INJECT_FAILED.logLine("ACTION_MOVE").contains("三条"));
    }
}
