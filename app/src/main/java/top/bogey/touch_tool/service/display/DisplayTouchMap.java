package top.bogey.touch_tool.service.display;

// 悬浮窗坐标 → 虚拟屏坐标的反算（纯计算，便于单测）：
// 窗口里看到的是整块屏等比缩放后的画面，触摸要按比例还原成屏坐标再注入。
public final class DisplayTouchMap {
    private DisplayTouchMap() {
    }

    public static int[] map(float viewX, float viewY, int viewWidth, int viewHeight,
                            int displayWidth, int displayHeight) {
        if (viewWidth <= 0 || viewHeight <= 0 || displayWidth <= 0 || displayHeight <= 0) {
            return new int[]{0, 0};
        }
        float scaleX = (float) displayWidth / viewWidth;
        float scaleY = (float) displayHeight / viewHeight;
        int x = Math.round(Math.max(0, Math.min(viewWidth, viewX)) * scaleX);
        int y = Math.round(Math.max(0, Math.min(viewHeight, viewY)) * scaleY);
        return new int[]{Math.max(0, Math.min(displayWidth - 1, x)),
                Math.max(0, Math.min(displayHeight - 1, y))};
    }

    // 带屏旋转的映射（MIUI 横屏副屏会把画面旋转 90/270，注入坐标仍是未旋转的物理坐标）：
    // rotation 取 Surface.ROTATION_*（0/1/2/3），displayWidth/displayHeight 是应用看到的逻辑尺寸。
    public static int[] map(float viewX, float viewY, int viewWidth, int viewHeight,
                            int displayWidth, int displayHeight, int rotation) {
        if (rotation <= 0 || rotation > 3) {
            return map(viewX, viewY, viewWidth, viewHeight, displayWidth, displayHeight);
        }
        if (viewWidth <= 0 || viewHeight <= 0 || displayWidth <= 0 || displayHeight <= 0) {
            return new int[]{0, 0};
        }
        float scaleX = (float) displayWidth / viewWidth;
        float scaleY = (float) displayHeight / viewHeight;
        int x = Math.round(Math.max(0, Math.min(viewWidth, viewX)) * scaleX);
        int y = Math.round(Math.max(0, Math.min(viewHeight, viewY)) * scaleY);
        x = Math.max(0, Math.min(displayWidth - 1, x));
        y = Math.max(0, Math.min(displayHeight - 1, y));
        int physicalWidth = displayHeight;
        int physicalHeight = displayWidth;
        return switch (rotation) {
            // 逆时针 90°：物理 = (y, displayWidth - x)
            case 1 -> new int[]{clamp(y, physicalWidth), clamp(displayWidth - x, physicalHeight)};
            // 180°：物理 = (displayWidth - x, displayHeight - y)
            case 2 -> new int[]{clamp(displayWidth - x, physicalWidth), clamp(displayHeight - y, physicalHeight)};
            // 顺时针 90°：物理 = (displayHeight - y, x)
            case 3 -> new int[]{clamp(displayHeight - y, physicalWidth), clamp(x, physicalHeight)};
            default -> new int[]{x, y};
        };
    }

    private static int clamp(int value, int maxExclusive) {
        return Math.max(0, Math.min(Math.max(1, maxExclusive) - 1, value));
    }
}
