package top.bogey.touch_tool.utils;

import android.graphics.Point;
import android.graphics.Rect;

// 浮窗对齐点换算与安全区夹取：提示框左上角 ↔ 对齐点屏幕绝对坐标，以及把提示框矩形夹进安全区。
// EAnchor 的枚举顺序是 3x3：ordinal % 3 为列（左/中/右），ordinal / 3 为行（上/中/下）。
// 屏幕基准固定为左上角，所以这里只有窗口锚点的偏移，不再有屏幕锚点参数。
// ToastFloatView 与 LogPositionPicker 共用 clampAnchor，避免预览与运行时两套夹取。
public final class FloatPositionMath {
    private FloatPositionMath() {
    }

    // 安全区四边：整块屏幕去掉系统栏（纯整数，便于单测）
    public record SafeBounds(int left, int top, int right, int bottom) {
    }

    public static SafeBounds safeBounds(int screenWidth, int screenHeight,
                                        int insetLeft, int insetTop, int insetRight, int insetBottom) {
        return new SafeBounds(insetLeft, insetTop, screenWidth - insetRight, screenHeight - insetBottom);
    }

    // 对齐点相对提示框左上角的偏移
    public static int anchorOffsetX(int width, EAnchor anchor) {
        return width * (anchor.ordinal() % 3) / 2;
    }

    public static int anchorOffsetY(int height, EAnchor anchor) {
        return height * (anchor.ordinal() / 3) / 2;
    }

    // 提示框左上角 -> 对齐点绝对坐标
    public static int anchorX(int toastLeft, int width, EAnchor anchor) {
        return toastLeft + anchorOffsetX(width, anchor);
    }

    public static int anchorY(int toastTop, int height, EAnchor anchor) {
        return toastTop + anchorOffsetY(height, anchor);
    }

    // 对齐点绝对坐标 -> 提示框左上角
    public static int toastLeft(int anchorX, int width, EAnchor anchor) {
        return anchorX - anchorOffsetX(width, anchor);
    }

    public static int toastTop(int anchorY, int height, EAnchor anchor) {
        return anchorY - anchorOffsetY(height, anchor);
    }

    // 把提示框矩形夹进安全区后返回新的对齐点绝对坐标；尺寸无效时原样返回，由调用方下一帧重试
    public static Point clampAnchor(EAnchor anchor, Point pos, int width, int height, Rect safe) {
        if (pos == null) return null;
        if (width <= 0 || height <= 0 || safe == null) return new Point(pos);
        return new Point(
                clampAnchorX(pos.x, width, anchor, safe.left, safe.right),
                clampAnchorY(pos.y, height, anchor, safe.top, safe.bottom));
    }

    // 对齐点 -> 提示框左上角 -> 夹进 [safeLeft, safeRight - width] -> 反算对齐点（纯整数）
    public static int clampAnchorX(int anchorX, int width, EAnchor anchor, int safeLeft, int safeRight) {
        return anchorX(clampLeft(toastLeft(anchorX, width, anchor), width, safeLeft, safeRight), width, anchor);
    }

    public static int clampAnchorY(int anchorY, int height, EAnchor anchor, int safeTop, int safeBottom) {
        return anchorY(clampTop(toastTop(anchorY, height, anchor), height, safeTop, safeBottom), height, anchor);
    }

    public static int clampLeft(int left, int width, int safeLeft, int safeRight) {
        int min = safeLeft;
        int max = safeRight - width;
        // 提示框比安全区还宽时贴安全区左边缘，保证起点可见（Math.clamp 要求 min <= max）
        if (max < min) return min;
        return Math.clamp(left, min, max);
    }

    public static int clampTop(int top, int height, int safeTop, int safeBottom) {
        int min = safeTop;
        int max = safeBottom - height;
        if (max < min) return min;
        return Math.clamp(top, min, max);
    }
}
