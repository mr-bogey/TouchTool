package top.bogey.touch_tool.service.display;

// 屏方向锁定（A5）：Android 12+ 用 `cmd window user-rotation -d <id> lock <rot>` 把虚拟屏转正。
// 纯 Java 实现（不 import android），JVM 可单测；低版本返回不支持，由调用方降级为主屏跟随。
public final class DisplayRotation {
    // 与 Surface.ROTATION_* 数值一致
    public static final int ROTATION_0 = 0;
    public static final int ROTATION_90 = 1;
    public static final int ROTATION_180 = 2;
    public static final int ROTATION_270 = 3;
    public static final int ROTATION_UNKNOWN = -1;

    // 方向锁定命令从 Android 12（API 31）开始提供
    public static final int MIN_SDK = 31;

    // ActivityInfo.SCREEN_ORIENTATION_* 的数值（不引 Android 常量，保证纯 Java 可测）
    private static final int ORIENTATION_UNSPECIFIED = -1;
    private static final int ORIENTATION_LANDSCAPE = 0;
    private static final int ORIENTATION_PORTRAIT = 1;
    private static final int ORIENTATION_USER = 2;
    private static final int ORIENTATION_BEHIND = 3;
    private static final int ORIENTATION_SENSOR = 4;
    private static final int ORIENTATION_NOSENSOR = 5;
    private static final int ORIENTATION_SENSOR_LANDSCAPE = 6;
    private static final int ORIENTATION_SENSOR_PORTRAIT = 7;
    private static final int ORIENTATION_REVERSE_LANDSCAPE = 8;
    private static final int ORIENTATION_REVERSE_PORTRAIT = 9;
    private static final int ORIENTATION_FULL_SENSOR = 10;
    private static final int ORIENTATION_USER_LANDSCAPE = 11;
    private static final int ORIENTATION_USER_PORTRAIT = 12;
    private static final int ORIENTATION_LOCKED = 14;

    private DisplayRotation() {
    }

    public static boolean isSupported(int sdk) {
        return sdk >= MIN_SDK;
    }

    // 目标 Activity 的 screenOrientation → 需要锁定的旋转；-1 表示不锁定（跟随系统/传感器）
    public static int fromScreenOrientation(int screenOrientation) {
        return switch (screenOrientation) {
            case ORIENTATION_LANDSCAPE, ORIENTATION_SENSOR_LANDSCAPE, ORIENTATION_USER_LANDSCAPE -> ROTATION_90;
            case ORIENTATION_REVERSE_LANDSCAPE -> ROTATION_270;
            case ORIENTATION_PORTRAIT, ORIENTATION_SENSOR_PORTRAIT, ORIENTATION_USER_PORTRAIT,
                 ORIENTATION_LOCKED -> ROTATION_0;
            case ORIENTATION_REVERSE_PORTRAIT -> ROTATION_180;
            default -> ROTATION_UNKNOWN;
        };
    }

    // 横屏方向（宽高需要对调）
    public static boolean isLandscape(int rotation) {
        return rotation == ROTATION_90 || rotation == ROTATION_270;
    }

    // 锁定命令：只在 Android 12+ 上生成，低版本返回 null
    public static String lockCommand(int sdk, int displayId, int rotation) {
        if (!isSupported(sdk) || displayId < 0 || rotation < ROTATION_0 || rotation > ROTATION_270) return null;
        return "cmd window user-rotation -d " + displayId + " lock " + rotation;
    }

    // 恢复自由旋转
    public static String freeCommand(int sdk, int displayId) {
        if (!isSupported(sdk) || displayId < 0) return null;
        return "cmd window user-rotation -d " + displayId + " free";
    }

    // 锁定方向后的屏尺寸：横屏时宽高对调（跟随主屏的竖屏 1080×2400 → 2400×1080）
    public static int[] rotatedSize(int width, int height, int rotation) {
        if (!isLandscape(rotation)) return new int[]{width, height};
        return new int[]{height, width};
    }

    // 按方向整理尺寸：只在「需要横屏但当前是竖屏」时对调，已经横屏则保持不变
    public static int[] orientedSize(int width, int height, int rotation) {
        if (!isLandscape(rotation) || width >= height) return new int[]{width, height};
        return new int[]{height, width};
    }
}
