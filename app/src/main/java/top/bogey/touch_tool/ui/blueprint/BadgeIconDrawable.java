package top.bogey.touch_tool.ui.blueprint;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import top.bogey.touch_tool.utils.DisplayUtil;

// 在图标右上角绘制数量角标的 Drawable（不占按钮宽度，也不受父容器裁剪影响）
public class BadgeIconDrawable extends Drawable {
    private final float height;
    private final float inset;
    private float width;
    private String label;
    private final Drawable base;
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int count;

    public BadgeIconDrawable(Context context, @NonNull Drawable base) {
        height = DisplayUtil.dp2px(context, 14);
        inset = DisplayUtil.dp2px(context, 3);
        this.base = base;
        bgPaint.setColor(DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorTertiary));
        textPaint.setColor(DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorOnTertiary));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(DisplayUtil.dp2px(context, 10));
        textPaint.setFakeBoldText(true);
    }

    public void setCount(int count) {
        if (this.count == count) return;
        this.count = count;
        // 复制和暂存组共用 99+ 上限。只在数量变化时测量，避免每帧缩字。
        label = count > 99 ? "99+" : String.valueOf(count);
        width = Math.max(height, textPaint.measureText(label) + inset * 2);
        invalidateSelf();
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Rect bounds = getBounds();
        base.setBounds(bounds);
        base.draw(canvas);
        if (count <= 0) return;

        // 右上角固定，多位数向左扩展为胶囊，不改变按钮或图标的测量尺寸。
        float right = bounds.right + inset;
        float top = bounds.top - inset;
        float radius = height / 2f;
        canvas.drawRoundRect(right - width, top, right, top + height, radius, radius, bgPaint);
        float baseline = top + radius - (textPaint.descent() + textPaint.ascent()) / 2f;
        canvas.drawText(label, right - width / 2f, baseline, textPaint);
    }

    @Override
    public void setAlpha(int alpha) {
        base.setAlpha(alpha);
        bgPaint.setAlpha(alpha);
        textPaint.setAlpha(alpha);
        invalidateSelf();
    }

    // 让 MaterialButton 的 iconTint（动态主色）能透传到图标本体，
    // 角标圆点和文字用自身 Paint 绘制，不受影响
    @Override
    public void setTintList(android.content.res.ColorStateList tint) {
        if (tint != null) androidx.core.graphics.drawable.DrawableCompat.setTintList(base, tint);
    }

    @Override
    public void setTint(int tintColor) {
        androidx.core.graphics.drawable.DrawableCompat.setTint(base, tintColor);
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        base.setColorFilter(colorFilter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public int getIntrinsicWidth() {
        return base.getIntrinsicWidth();
    }

    @Override
    public int getIntrinsicHeight() {
        return base.getIntrinsicHeight();
    }

    @Override
    public void setBounds(int left, int top, int right, int bottom) {
        super.setBounds(left, top, right, bottom);
        base.setBounds(left, top, right, bottom);
    }
}
