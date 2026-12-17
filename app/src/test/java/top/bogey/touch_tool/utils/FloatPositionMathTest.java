package top.bogey.touch_tool.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

// 浮窗对齐点换算与安全区夹取：提示框左上角 / 对齐点屏幕绝对坐标互换，以及夹取边界
public class FloatPositionMathTest {

    // 对齐点把矩形按 3x3 切分：左/中/右、上/中/下
    @Test
    public void anchorPointsAreOnGrid() {
        assertEquals(0, FloatPositionMath.anchorX(0, 300, EAnchor.TOP_LEFT));
        assertEquals(150, FloatPositionMath.anchorX(0, 300, EAnchor.TOP_CENTER));
        assertEquals(300, FloatPositionMath.anchorX(0, 300, EAnchor.TOP_RIGHT));
        assertEquals(0, FloatPositionMath.anchorY(0, 90, EAnchor.TOP_RIGHT));
        assertEquals(45, FloatPositionMath.anchorY(0, 90, EAnchor.CENTER_RIGHT));
        assertEquals(90, FloatPositionMath.anchorY(0, 90, EAnchor.BOTTOM_RIGHT));
    }

    // 已知位置换成对齐点绝对坐标再换回来，必须回到原位置
    @Test
    public void anchorPointRoundTrip() {
        int toastLeft = 137;
        int toastTop = 421;
        int width = 293;
        int height = 87;

        for (EAnchor anchor : EAnchor.values()) {
            int anchorX = FloatPositionMath.anchorX(toastLeft, width, anchor);
            int anchorY = FloatPositionMath.anchorY(toastTop, height, anchor);
            assertEquals(toastLeft, FloatPositionMath.toastLeft(anchorX, width, anchor));
            assertEquals(toastTop, FloatPositionMath.toastTop(anchorY, height, anchor));
        }
    }

    // 默认的底-底：对齐点就是提示框底边中心
    @Test
    public void bottomCenterAnchorIsBottomCenter() {
        assertEquals(250, FloatPositionMath.anchorX(100, 300, EAnchor.BOTTOM_CENTER));
        assertEquals(280, FloatPositionMath.anchorY(200, 80, EAnchor.BOTTOM_CENTER));
    }

    // 左上对齐：对齐点就是提示框左上角，位置即左上角屏幕坐标
    @Test
    public void topLeftAnchorIsToastTopLeft() {
        assertEquals(137, FloatPositionMath.anchorX(137, 300, EAnchor.TOP_LEFT));
        assertEquals(421, FloatPositionMath.anchorY(421, 80, EAnchor.TOP_LEFT));
        assertEquals(137, FloatPositionMath.toastLeft(137, 300, EAnchor.TOP_LEFT));
        assertEquals(421, FloatPositionMath.toastTop(421, 80, EAnchor.TOP_LEFT));
    }

    // 安全区 = 整屏去掉系统栏（状态栏/导航栏）
    @Test
    public void safeBoundsRemovesSystemBars() {
        FloatPositionMath.SafeBounds bounds = FloatPositionMath.safeBounds(1440, 3200, 0, 100, 0, 126);
        assertEquals(0, bounds.left());
        assertEquals(100, bounds.top());
        assertEquals(1440, bounds.right());
        assertEquals(3074, bounds.bottom());
    }

    // 安全区内的位置原样保留：默认「下」对齐点 x=720、y=2560 不越界
    @Test
    public void clampKeepsInsidePositionUnchanged() {
        assertEquals(720, FloatPositionMath.clampAnchorX(720, 300, EAnchor.BOTTOM_CENTER, 0, 1440));
        assertEquals(2560, FloatPositionMath.clampAnchorY(2560, 120, EAnchor.BOTTOM_CENTER, 100, 3074));
    }

    // 右侧越界：提示框右边缘贴安全区右边缘，锚点跟着回退
    @Test
    public void clampMovesRightAnchorInside() {
        // 左上角 700 -> 右边缘 1000；锚点 = 700 + 300/2
        assertEquals(850, FloatPositionMath.clampAnchorX(1000, 300, EAnchor.BOTTOM_CENTER, 0, 1000));
    }

    // 左侧/底部越界：贴安全区左/下边缘
    @Test
    public void clampMovesLeftAndBottomAnchorInside() {
        assertEquals(150, FloatPositionMath.clampAnchorX(50, 300, EAnchor.BOTTOM_CENTER, 0, 1440));
        assertEquals(3074, FloatPositionMath.clampAnchorY(3150, 120, EAnchor.BOTTOM_CENTER, 100, 3074));
        assertEquals(220, FloatPositionMath.clampAnchorY(0, 120, EAnchor.BOTTOM_CENTER, 100, 3074));
    }

    // 安全区有左侧/顶部偏移（刘海/状态栏）时按偏移后的边界夹取
    @Test
    public void clampUsesOffsetSafeArea() {
        assertEquals(250, FloatPositionMath.clampAnchorX(0, 300, EAnchor.BOTTOM_CENTER, 100, 1440));
        assertEquals(220, FloatPositionMath.clampAnchorY(0, 120, EAnchor.BOTTOM_CENTER, 100, 3074));
    }

    // 左上对齐时锚点就是左上角，右下越界直接夹到安全区边界
    @Test
    public void clampTopLeftAnchor() {
        assertEquals(1140, FloatPositionMath.clampAnchorX(2000, 300, EAnchor.TOP_LEFT, 0, 1440));
        assertEquals(2954, FloatPositionMath.clampAnchorY(3000, 120, EAnchor.TOP_LEFT, 100, 3074));
    }

    // 提示框比安全区还宽/高时贴安全区左/上边缘，不能因为 min > max 崩掉
    @Test
    public void clampOversizedToastToSafeStart() {
        assertEquals(0, FloatPositionMath.clampLeft(300, 2000, 0, 1440));
        assertEquals(100, FloatPositionMath.clampTop(200, 4000, 100, 3074));
    }
}
