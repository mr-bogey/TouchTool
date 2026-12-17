package top.bogey.touch_tool.ui.blueprint.geometry;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.util.IdentityHashMap;

import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutSpec.Box;
import top.bogey.touch_tool.R;

/**
 * 按已测量的叶子尺寸排版普通卡片，独立计算父容器内的偏移。
 * 权重、字体缩放、换行由 Android 测量阶段处理。只处理普通卡片实际使用的容器。
 */
final class MeasuredBoxes {
    private final IdentityHashMap<View, Box> boxes = new IdentityHashMap<>();
    private boolean supported = true;

    // 不读取子 View 的布局结果。值控件是叶子，内部样式由对应的 Android 控件负责。
    boolean calculate(ViewGroup card) {
        // 卡片自身的 translation 由相机和拖动维护。引擎只累加卡片内部的位移。
        place(card, -card.getTranslationX(), -card.getTranslationY());
        return supported;
    }

    Box get(View view) {
        return boxes.getOrDefault(view, Box.EMPTY);
    }

    // 先记录本级，再按布局类型分配子节点。
    private void place(View v, float left, float top) {
        if (v.getVisibility() != View.VISIBLE) return;
        float x = left + v.getTranslationX(), y = top + v.getTranslationY();
        boxes.put(v, new Box(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight()));
        if (!(v instanceof ViewGroup parent)) return;
        if ((v.getId() == R.id.pinBox && v instanceof FrameLayout)
                || v.getId() == R.id.pinSlotBox) return;
        if (parent instanceof LinearLayout linear) {
            linear(linear, x, y);
        } else if (parent instanceof FrameLayout) {
            frame(parent, x, y);
        } else {
            supported = false;
        }
    }

    // 计算横向与纵向剩余空间的分配；调用方已排除 RTL。
    private static int align(int free, int start, int end, int gravity, boolean horizontal) {
        int mask = horizontal ? Gravity.HORIZONTAL_GRAVITY_MASK : Gravity.VERTICAL_GRAVITY_MASK;
        int mode = gravity & mask;
        if (mode == (horizontal ? Gravity.RIGHT : Gravity.BOTTOM)) return free - end;
        if (mode == (horizontal ? Gravity.CENTER_HORIZONTAL : Gravity.CENTER_VERTICAL))
            return free / 2 + start - end;
        return start;
    }

    // FrameLayout 独立应用每个子项的 gravity。
    private void frame(ViewGroup parent, float x, float y) {
        int width = parent.getMeasuredWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
        int height = parent.getMeasuredHeight() - parent.getPaddingTop() - parent.getPaddingBottom();
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (!(child.getLayoutParams() instanceof FrameLayout.LayoutParams p)) {
                supported = false;
                return;
            }
            int gravity = p.gravity < 0 ? 0 : p.gravity;
            place(child, x + parent.getPaddingLeft() + align(width - child.getMeasuredWidth(),
                            p.leftMargin, p.rightMargin, gravity, true),
                    y + parent.getPaddingTop() + align(height - child.getMeasuredHeight(),
                            p.topMargin, p.bottomMargin, gravity, false));
        }
    }

    // 主轴按可见顺序累加；不可见的 Space 保留尺寸，GONE 不占位。
    private void linear(LinearLayout parent, float x, float y) {
        boolean horizontal = parent.getOrientation() == LinearLayout.HORIZONTAL;
        int width = parent.getMeasuredWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
        int height = parent.getMeasuredHeight() - parent.getPaddingTop() - parent.getPaddingBottom();
        int free = horizontal ? width : height;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child.getVisibility() == View.GONE) continue;
            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) child.getLayoutParams();
            free -= horizontal ? child.getMeasuredWidth() + p.leftMargin + p.rightMargin
                    : child.getMeasuredHeight() + p.topMargin + p.bottomMargin;
        }
        int cursor = align(free, 0, 0, parent.getGravity(), horizontal);
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child.getVisibility() == View.GONE) continue;
            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) child.getLayoutParams();
            int gravity = p.gravity < 0 ? parent.getGravity() : p.gravity;
            int left = horizontal ? cursor + p.leftMargin : align(width - child.getMeasuredWidth(),
                    p.leftMargin, p.rightMargin, gravity, true);
            int top = horizontal ? align(height - child.getMeasuredHeight(),
                    p.topMargin, p.bottomMargin, gravity, false) : cursor + p.topMargin;
            place(child, x + parent.getPaddingLeft() + left, y + parent.getPaddingTop() + top);
            cursor = horizontal ? left + child.getMeasuredWidth() + p.rightMargin
                    : top + child.getMeasuredHeight() + p.bottomMargin;
        }
    }
}
