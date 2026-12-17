package top.bogey.touch_tool.ui.blueprint.pin;

/**
 * 针脚槽位的纯几何：卡片内基准坐标与画布坐标之间的换算。
 * 卡片的子 View 都停在未缩放的内容坐标里，槽位在画布上的位置一律是「基准坐标 × 缩放 + 卡片位置」，
 * 把这条算式抽出来才能单测把「换成缓存后端点不漂」钉死。
 */
public final class PinSlotGeometry {
    private PinSlotGeometry() {
    }

    /**
     * 槽中心相对卡片左上角的 X（未乘缩放）。
     * 竖直针脚的槽在上下边缘，取盒子水平中心；水平针脚的槽在左右边缘，输入取左边缘、输出取右边缘。
     *
     * @param relX     槽位盒子左边缘相对卡片的 X
     * @param width    槽位盒子宽度
     * @param out      是否输出针脚
     * @param vertical 针脚是否竖直排布
     */
    public static float slotBaseX(float relX, float width, boolean out, boolean vertical) {
        return vertical ? relX + width / 2f : relX + (out ? width : 0f);
    }

    /**
     * 槽中心相对卡片左上角的 Y（未乘缩放），规则与 {@link #slotBaseX} 对应。
     */
    public static float slotBaseY(float relY, float height, boolean out, boolean vertical) {
        return vertical ? relY + (out ? height : 0f) : relY + height / 2f;
    }

    /**
     * 基准坐标 → 画布坐标：乘缩放再加上卡片在画布上的位置。
     */
    public static float layoutPos(float base, float scale, float cardPos) {
        return base * scale + cardPos;
    }

    /**
     * 基准坐标 → 内容坐标：网格位置乘网格步长（未乘缩放）再加槽位基准。
     * 连线路径用内容坐标构建，绘制时只靠画布矩阵缩放平移，因此缩放不重建路径。
     *
     * @param gridCoord 卡片的数据位置（格数）
     * @param gridSize  未缩放的网格步长（像素）
     * @param slotBase  槽位相对卡片左上角的基准坐标
     */
    public static float contentPos(float gridCoord, float gridSize, float slotBase) {
        return gridCoord * gridSize + slotBase;
    }
}
