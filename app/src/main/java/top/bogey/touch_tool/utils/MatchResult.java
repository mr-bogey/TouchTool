package top.bogey.touch_tool.utils;

import android.graphics.Rect;

public class MatchResult {
    public double value;
    public Rect area;
    // 匹配时使用的模板缩放比例，1.0 为原尺寸；坐标已换算回原图，此字段供调用方参考
    public float scale = 1.0f;

    public MatchResult(double value, int x, int y, int width, int height) {
        this.value = value;
        this.area = new Rect(x, y, x + width, y + height);
    }

    public MatchResult(double value, int x, int y, int width, int height, float scale) {
        this(value, x, y, width, height);
        this.scale = scale;
    }
}
