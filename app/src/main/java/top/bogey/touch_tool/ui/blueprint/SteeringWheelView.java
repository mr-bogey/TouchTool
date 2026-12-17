package top.bogey.touch_tool.ui.blueprint;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.utils.DisplayUtil;

// 蓝图画布方向盘：四向跳边界/平移画布，点中心切换模式（按 mod 实现）
public class SteeringWheelView extends android.view.View {
    public interface Listener {
        void onCenterToggled(boolean jumpEnabled);

        void onDirection(int direction);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final int containerColor;
    private final int primaryColor;
    private final int onPrimaryColor;
    // 顺序与 CardLayoutView 的方向参数一致。
    private static final int[] ACTIONS = {R.id.steer_left, R.id.steer_up, R.id.steer_right, R.id.steer_down};
    private static final int[] PAN = {R.string.control_steer_left, R.string.control_steer_up,
            R.string.control_steer_right, R.string.control_steer_down};
    private static final int[] JUMP = {R.string.control_jump_left, R.string.control_jump_up,
            R.string.control_jump_right, R.string.control_jump_down};
    private static final int CENTER = 4;
    private int pressedPart = -1;
    private boolean jumpEnabled = false;
    private Listener listener;

    public SteeringWheelView(Context context) {
        super(context);
        containerColor = DisplayUtil.getAttrColor(context, R.attr.canvasControlContainer);
        primaryColor = DisplayUtil.getAttrColor(context, R.attr.canvasControlPrimary);
        onPrimaryColor = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorOnPrimary);
        setClickable(true);
        setFocusable(true);
        updateContentDescription(false);
    }

    public boolean isJumpEnabled() {
        return jumpEnabled;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    private void updateContentDescription(boolean announce) {
        setContentDescription(getContext().getString(jumpEnabled
                ? R.string.blueprint_steering_wheel_on : R.string.blueprint_steering_wheel_off));
        if (announce) sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_SELECTED);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float radius = Math.min(getWidth(), getHeight()) / 2f;

        // 按下高亮当前区域，抬手或取消后恢复；不改变箭头、中心的命中分界。
        if (isPressed() && pressedPart >= 0) {
            float distance = radius * 0.59f;
            float x = cx + (pressedPart == 0 ? -distance : pressedPart == 2 ? distance : 0);
            float y = cy + (pressedPart == 1 ? -distance : pressedPart == 3 ? distance : 0);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(primaryColor);
            paint.setAlpha(38);
            canvas.drawCircle(x, y, radius * (pressedPart == CENTER ? 0.39f : 0.3f), paint);
        }
        if (isFocused()) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(primaryColor);
            paint.setStrokeWidth(DisplayUtil.dp2px(getContext(), 2));
            canvas.drawCircle(cx, cy, Math.max(0, radius - paint.getStrokeWidth()), paint);
        }

        // 四向箭头：必须显式设回描边，否则会沿用中心圆盘的填充样式变成实心三角
        paint.setStyle(Paint.Style.STROKE);
        float distance = radius * 0.59f;
        float size = radius * 0.15f;
        paint.setStrokeWidth(Math.max(2f, 0.07f * radius));
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(primaryColor);
        drawChevron(canvas, cx, cy - distance, 0, size);
        drawChevron(canvas, cx + distance, cy, 1, size);
        drawChevron(canvas, cx, cy + distance, 2, size);
        drawChevron(canvas, cx - distance, cy, 3, size);

        // 中心圆：跳边界模式实心，平移模式空心
        float centerRadius = radius * 0.3f;
        paint.setStyle(Paint.Style.FILL);
        if (jumpEnabled) {
            paint.setColor(primaryColor);
            canvas.drawCircle(cx, cy, centerRadius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(onPrimaryColor);
            paint.setStrokeWidth(Math.max(2f, radius * 0.05f));
            canvas.drawCircle(cx, cy, centerRadius * 0.58f, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy, centerRadius * 0.16f, paint);
            return;
        }
        paint.setColor(containerColor);
        canvas.drawCircle(cx, cy, centerRadius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(primaryColor);
        paint.setStrokeWidth(Math.max(2f, radius * 0.06f));
        canvas.drawCircle(cx, cy, centerRadius - radius * 0.02f, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(cx, cy, centerRadius * 0.28f, paint);
    }

    // direction: 0 上, 1 右, 2 下, 3 左
    private void drawChevron(Canvas canvas, float x, float y, int direction, float size) {
        canvas.save();
        canvas.rotate(direction * 90f, x, y);
        path.reset();
        path.moveTo(x - size, y + size * 0.55f);
        path.lineTo(x, y - size * 0.55f);
        path.lineTo(x + size, y + size * 0.55f);
        canvas.drawPath(path, paint);
        canvas.restore();
    }

    // 点按、键盘确认和读屏双击共用中心开关。
    @Override
    public boolean performClick() {
        if (!isEnabled()) return false;
        jumpEnabled = !jumpEnabled;
        updateContentDescription(true);
        invalidate();
        super.performClick();
        if (listener != null) listener.onCenterToggled(jumpEnabled);
        return true;
    }

    // 方向操作单独提供给辅助服务，不占用键盘方向键的焦点导航。
    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(android.widget.ToggleButton.class.getName());
        info.setCheckable(true);
        info.setChecked(jumpEnabled);
        if (!isEnabled()) return;
        for (int i = 0; i < ACTIONS.length; i++) {
            info.addAction(new AccessibilityAction(ACTIONS[i], getContext().getString((jumpEnabled ? JUMP : PAN)[i])));
        }
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (!isEnabled()) return false;
        for (int i = 0; i < ACTIONS.length; i++) {
            if (action == ACTIONS[i]) {
                if (listener == null) return false;
                listener.onDirection(i);
                return true;
            }
        }
        return super.performAccessibilityAction(action, arguments);
    }

    // 保持原来的四个扇区和中心半径，拖出窗口后不触发操作。
    private int hitPart(MotionEvent event) {
        if (event.getX() < 0 || event.getX() >= getWidth() || event.getY() < 0 || event.getY() >= getHeight()) return -1;
        float x = event.getX() - getWidth() / 2f;
        float y = event.getY() - getHeight() / 2f;
        float limit = Math.min(getWidth(), getHeight()) * 0.2f;
        if (x * x + y * y <= limit * limit) return CENTER;
        double angle = Math.atan2(y, x);
        if (angle >= -Math.PI / 4 && angle < Math.PI / 4) return 2;
        if (angle >= Math.PI / 4 && angle < 3 * Math.PI / 4) return 3;
        if (angle >= -3 * Math.PI / 4 && angle < -Math.PI / 4) return 1;
        return 0;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        int part = hitPart(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                if (pressedPart != part) {
                    pressedPart = part;
                    setPressed(part >= 0);
                    invalidate();
                }
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pressedPart = -1;
                setPressed(false);
                invalidate();
                if (event.getActionMasked() == MotionEvent.ACTION_CANCEL || part < 0) return true;
                if (part == CENTER) return performClick();
                if (listener != null) listener.onDirection(part);
            }
        }
        return true;
    }
}
