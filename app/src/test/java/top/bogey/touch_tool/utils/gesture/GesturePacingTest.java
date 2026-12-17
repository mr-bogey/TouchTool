package top.bogey.touch_tool.utils.gesture;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Point;
import android.graphics.Rect;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath;

// 拟人化节奏的边界/瞬时模式
public class GesturePacingTest {
    @After
    public void reset() {
        GesturePacing.setInstantForTest(null);
    }

    @Test
    public void instantModeDoesNotChangeAnything() {
        GesturePacing.setInstantForTest(true);
        Rect rect = new Rect();
        rect.left = 100;
        rect.top = 200;
        rect.right = 400;
        rect.bottom = 600;
        Point center = GesturePacing.offsetInRect(rect, 12);
        assertEquals(250, center.x);
        assertEquals(400, center.y);
        assertEquals(88, GesturePacing.pressDuration(88));
        Point point = GesturePacing.offsetPoint(500, 700);
        assertEquals(500, point.x);
        assertEquals(700, point.y);
    }

    @Test
    public void naturalOffsetsStayInsideBounds() {
        GesturePacing.setInstantForTest(false);
        Rect rect = new Rect();
        rect.left = 100;
        rect.top = 200;
        rect.right = 400;
        rect.bottom = 600;
        for (int i = 0; i < 200; i++) {
            Point point = GesturePacing.offsetInRect(rect, 12);
            assertTrue(point.x > rect.left && point.x < rect.right);
            assertTrue(point.y > rect.top && point.y < rect.bottom);
            assertTrue(Math.abs(point.x - 250) <= 12);
            assertTrue(Math.abs(point.y - 400) <= 12);
        }
        for (int i = 0; i < 200; i++) {
            Point point = GesturePacing.offsetPoint(500, 700);
            assertTrue(Math.abs(point.x - 500) <= 3);
            assertTrue(Math.abs(point.y - 700) <= 3);
        }
    }

    @Test
    public void pressDurationStaysInHumanRange() {
        GesturePacing.setInstantForTest(false);
        for (int i = 0; i < 200; i++) {
            int shortPress = GesturePacing.pressDuration(50);
            assertTrue(shortPress >= 50 && shortPress <= 120);
            int longPress = GesturePacing.pressDuration(1000);
            assertTrue(longPress >= 1000 && longPress <= 1080);
        }
    }

    @Test
    public void pathPacingKeepsTimeAndPointBounds() {
        GesturePacing.setInstantForTest(false);
        List<PinTouchPath.PathPart> parts = new ArrayList<>();
        parts.add(new PinTouchPath.PathPart(100, 10, 10));
        parts.add(new PinTouchPath.PathPart(100, 50, 10));
        parts.add(new PinTouchPath.PathPart(100, 90, 10));
        for (int i = 0; i < 100; i++) {
            List<PinTouchPath.PathPart> paced = GesturePacing.pacePath(parts);
            assertEquals(parts.size(), paced.size());
            for (int j = 0; j < paced.size(); j++) {
                PinTouchPath.PathPart original = parts.get(j);
                PinTouchPath.PathPart copy = paced.get(j);
                assertTrue(copy.getTime() >= Math.max(1, Math.round(original.getTime() * 0.92f)));
                assertTrue(copy.getTime() <= Math.round(original.getTime() * 1.08f) + 1);
                PinTouchPath.PathPoint point = copy.getPoint(0);
                assertTrue(Math.abs(point.x - original.getPoint(0).x) <= 32);
                assertTrue(Math.abs(point.y - original.getPoint(0).y) <= 32);
            }
        }
    }
}
