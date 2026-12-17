package top.bogey.touch_tool.ui.blueprint.widget;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;
import androidx.core.widget.ImageViewCompat;
import androidx.appcompat.widget.AppCompatImageButton;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.utils.DisplayUtil;

/**
 * 蓝图卡片与针脚工具条上的轻量图标按钮（P1-2）。
 *
 * <p>替代原来的 {@code MaterialButton + ?attr/iconButton}：MaterialButton 每次创建都要走
 * Material3 的主题/形状/insets 解析，一张卡十几个按钮时占掉单卡创建时间的大头。这里只是一个
 * {@link AppCompatImageButton}，图标、圆形描边与「选中填充」都自己画，尺寸/内边距沿用主题里的
 * iconButtonSize / iconButtonPadding，视觉与原图标按钮一致。
 *
 * <p>对外保留 MaterialButton 用过的语义：{@link #setIconResource(int)} 与
 * {@link #setChecked(boolean)}。ImageView 的 drawable state 不能追加 state_checked，所以选中态用
 * {@code state_activated} 表达，配套的选择器是 {@code @color/blueprint_*}。
 */
public class BlueprintIconButton extends AppCompatImageButton {
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean checked;
    private boolean outlined;
    @Nullable
    private ColorStateList checkFill;

    public BlueprintIconButton(Context context) {
        this(context, null);
    }

    public BlueprintIconButton(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public BlueprintIconButton(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setScaleType(ScaleType.FIT_CENTER);
        TypedArray array = context.obtainStyledAttributes(attrs, R.styleable.BlueprintIconButton);
        outlined = array.getBoolean(R.styleable.BlueprintIconButton_bpOutlined, false);
        checkFill = array.getColorStateList(R.styleable.BlueprintIconButton_bpCheckFill);
        array.recycle();
        // 普通图标跟随卡片主色，锁定和删除等按钮保留布局指定的状态色。
        if (ImageViewCompat.getImageTintList(this) == null && getSupportImageTintList() == null) {
            setSupportImageTintList(ColorStateList.valueOf(DisplayUtil.getAttrColor(
                    getContext(), androidx.appcompat.R.attr.colorPrimary)));
        }
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(DisplayUtil.dp2px(context, 1));
    }

    // MaterialButton 同名 API：卡片/针脚代码不用改
    public void setIconResource(@DrawableRes int res) {
        setImageResource(res);
    }

    public void setChecked(boolean checked) {
        if (this.checked == checked) return;
        this.checked = checked;
        setActivated(checked);
        invalidate();
    }

    public boolean isChecked() {
        return checked;
    }

    public void setOutlined(boolean outlined) {
        if (this.outlined == outlined) return;
        this.outlined = outlined;
        invalidate();
    }

    // 锁定是持续状态；删除按钮的临时确认色不代表开关。
    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (getId() == R.id.lockButton) {
            info.setCheckable(true);
            info.setChecked(checked);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int width = getWidth(), height = getHeight();
        if (width > 0 && height > 0) {
            float cx = width / 2f, cy = height / 2f;
            float radius = Math.min(width, height) / 2f - strokePaint.getStrokeWidth();
            if (radius > 0) {
                if (checkFill != null && isActivated()) {
                    int color = checkFill.getColorForState(getDrawableState(), 0);
                    if (color != 0) {
                        fillPaint.setColor(color);
                        canvas.drawCircle(cx, cy, radius, fillPaint);
                    }
                }
                // 有前景涟漪时由系统反馈，无前景的按钮补一层按压色。
                if (isEnabled() && isPressed() && getForeground() == null) {
                    fillPaint.setColor(DisplayUtil.getAttrColor(getContext(), androidx.appcompat.R.attr.colorPrimary));
                    fillPaint.setAlpha(38);
                    canvas.drawCircle(cx, cy, radius, fillPaint);
                }
                if (isFocused()) {
                    strokePaint.setColor(DisplayUtil.getAttrColor(getContext(), androidx.appcompat.R.attr.colorPrimary));
                    strokePaint.setStrokeWidth(DisplayUtil.dp2px(getContext(), 2));
                    canvas.drawCircle(cx, cy, radius, strokePaint);
                    strokePaint.setStrokeWidth(DisplayUtil.dp2px(getContext(), 1));
                } else if (outlined) {
                    strokePaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorOutline));
                    canvas.drawCircle(cx, cy, radius, strokePaint);
                }
            }
        }
        super.onDraw(canvas);
    }
}
