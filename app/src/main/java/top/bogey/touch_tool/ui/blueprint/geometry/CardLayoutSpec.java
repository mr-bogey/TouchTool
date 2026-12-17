package top.bogey.touch_tool.ui.blueprint.geometry;

import java.util.List;

/** 卡片排版输入。坐标为未缩放像素，子项只保存数值，不持有 Activity 或 View。 */
public record CardLayoutSpec(int width, int height, Box icon, Label title, Label description,
                             Label position, Label error, List<Box> buttons, List<PinLayoutSpec> pins) {
    // 所有矩形都按左闭右开处理，隐藏控件使用空框。
    public record Box(float left, float top, float right, float bottom) {
        public static final Box EMPTY = new Box(0, 0, 0, 0);

        public boolean contains(float x, float y) {
            return x >= left && x < right && y >= top && y < bottom;
        }

        public float width() { return right - left; }
        public float height() { return bottom - top; }
    }

    // 复用 Android 文本排版结果，包括字体回退、复杂字符和多行断行。
    public record Label(Box box, float baseline, float maxLineWidth, int lines) {
        static final Label EMPTY = new Label(Box.EMPTY, 0, 0, 0);
    }
}
