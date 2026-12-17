package top.bogey.touch_tool.utils.tree;

import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.DisplayCapability;
import top.bogey.touch_tool.service.display.DisplayGesture;
import top.bogey.touch_tool.utils.DisplayUtil;

// 容器滚动：优先用无障碍滚动动作，失败退回区域内滑动手势
public class ScrollerUtil {
    // 滑动手势时长与单次等待上限
    private final static int SWIPE_DURATION_MS = 300;
    private final static int SWIPE_TIMEOUT_MS = 2000;

    private ScrollerUtil() {
    }

    // 滚动一次；forward 为真表示向下（内容向前翻）
    public static boolean scrollOnce(NodeInfo container, boolean forward, boolean gestureFallback) {
        return scrollOnce(container, forward, gestureFallback, Display.DEFAULT_DISPLAY);
    }

    // 按屏滚动：无障碍滚动节点本身与屏无关，手势兜底要下发到目标屏
    public static boolean scrollOnce(NodeInfo container, boolean forward, boolean gestureFallback, int displayId) {
        if (displayId != Display.DEFAULT_DISPLAY && !isOnDisplay(container, displayId)) {
            container = findScrollableWindow(displayId);
        }
        if (scrollByAccessibility(container, forward)) return true;
        if (!gestureFallback) return false;
        Rect screen = DisplayUtil.getScreenArea(MainApplication.getInstance(), displayId);
        Rect area = container == null ? screen : new Rect(container.area);
        if (!area.intersect(screen)) area = screen;
        return swipe(area, forward, displayId);
    }

    // 任务切屏后，旧针脚上的控件可能仍属于之前的窗口。
    private static boolean isOnDisplay(NodeInfo container, int displayId) {
        if (container == null || container.node == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false;
        AccessibilityWindowInfo window = container.node.getWindow();
        if (window == null) return false;
        try {
            return window.getDisplayId() == displayId;
        } finally {
            window.recycle();
        }
    }

    // 无障碍滚动：容器自己不滚动时沿祖先找，找到可滚动节点为止
    public static boolean scrollByAccessibility(NodeInfo container, boolean forward) {
        NodeInfo target = container;
        int action = forward ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
        while (target != null) {
            AccessibilityNodeInfo node = target.node;
            if (node != null && node.isScrollable()) {
                try {
                    if (node.performAction(action)) return true;
                } catch (Exception ignored) {
                }
            }
            target = target.getParent();
        }
        return false;
    }

    // 区域内滑动：从 80% 划到 20%（反向则从 20% 到 80%）
    public static boolean swipe(Rect area, boolean forward) {
        return swipe(area, forward, Display.DEFAULT_DISPLAY);
    }

    public static boolean swipe(Rect area, boolean forward, int displayId) {
        if (area == null || area.isEmpty()) return false;

        int x = area.centerX();
        int fromY = forward ? area.top + area.height() * 8 / 10 : area.top + area.height() * 2 / 10;
        int toY = forward ? area.top + area.height() * 2 / 10 : area.top + area.height() * 8 / 10;

        MainApplication app = MainApplication.getInstance();
        if (displayId != Display.DEFAULT_DISPLAY) {
            var parts = DisplayGesture.swipe(x, fromY, toY, SWIPE_DURATION_MS);
            TaskRunnable task = TaskRunnable.current();
            if (task != null) return task.playDisplayGesture(displayId, parts, 1f);
            return DisplayGesture.play(DisplayCapability.displayService(), displayId,
                    DisplayUtil.getScreenArea(app, displayId), parts, 1f, () -> false);
        }
        MainAccessibilityService service = app.getService();
        if (service == null) return false;
        Path path = new Path();
        path.moveTo(x, fromY);
        path.lineTo(x, toY);
        GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(path, 0, SWIPE_DURATION_MS);

        CountDownLatch latch = new CountDownLatch(1);
        boolean[] result = {false};
        try {
            service.runGesture(displayId, Collections.singleton(stroke), r -> {
                result[0] = r;
                latch.countDown();
            });
            latch.await(SWIPE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            return false;
        }
        return result[0];
    }

    // 当前可滚动的窗口节点，找不到返回 null（调用方退回整屏手势）
    public static NodeInfo findScrollableWindow() {
        return findScrollableWindow(Display.DEFAULT_DISPLAY);
    }

    // 按屏找可滚动窗口
    public static NodeInfo findScrollableWindow(int displayId) {
        for (NodeInfo window : NodeInfo.getWindows(displayId)) {
            if (window == null || window.node == null) continue;
            if (window.node.isScrollable()) return window;
            NodeInfo scrollable = findScrollableChild(window, 0);
            if (scrollable != null) return scrollable;
        }
        return null;
    }

    private static NodeInfo findScrollableChild(NodeInfo node, int depth) {
        if (depth >= 12) return null;
        for (NodeInfo child : node.materializedChildren()) {
            if (child.node != null && child.node.isScrollable()) return child;
            NodeInfo result = findScrollableChild(child, depth + 1);
            if (result != null) return result;
        }
        return null;
    }
}
