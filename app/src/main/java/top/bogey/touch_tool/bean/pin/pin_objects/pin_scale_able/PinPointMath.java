package top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able;

// PinPoint 的比例/像素换算：纯数学，不依赖 Android 运行环境，可直接 JVM 单测。
// 基准是「整块屏幕」（不是安全区），比例可越界（偏移点可能为负或大于 1），这里不做夹取。
public final class PinPointMath {
    private PinPointMath() {
    }

    // 宽高是否可用于换算：启动早期/异常显示时屏幕尺寸可能为 0，除法前要先判断
    public static boolean isScreenSizeValid(int width, int height) {
        return width > 0 && height > 0;
    }

    // 比例 -> 当前屏幕像素，四舍五入（与原来的 int 强转相比误差不超过 1px）
    public static int ratioToPixel(float ratio, int screenSize) {
        return Math.round(ratio * screenSize);
    }

    // 当前屏幕像素 -> 比例；屏幕尺寸无效时返回 0，避免除零
    public static float pixelToRatio(int pixel, int screenSize) {
        if (screenSize <= 0) return 0f;
        return pixel / (float) screenSize;
    }
}
