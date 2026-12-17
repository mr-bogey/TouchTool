package top.bogey.touch_tool.ui.blueprint.pin_widget;

import android.content.Context;
import android.widget.FrameLayout;
import android.view.View;
import android.view.ViewGroup;

import com.google.android.material.textfield.TextInputLayout;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;

public abstract class PinWidget<T extends PinBase> extends FrameLayout {
    protected final ActionCard card;
    protected final PinView pinView;
    protected final T pinBase;
    protected final boolean custom;

    public PinWidget(@NonNull Context context, ActionCard card, PinView pinView, T pinBase, boolean custom) {
        super(context);
        this.card = card;
        this.pinView = pinView;
        this.pinBase = pinBase;
        this.custom = custom;
    }

    protected void init() {
        // 初始回填不是用户输入。原生控件与离屏模板都应直接展示最终值和已经浮起的标签。
        var animated = new java.util.ArrayList<TextInputLayout>();
        pauseHintAnimations(this, animated);
        try {
            initBase();
            if (custom) initCustom();
        } finally {
            for (TextInputLayout field : animated) field.setHintAnimationEnabled(true);
        }
    }

    private static void pauseHintAnimations(View child, java.util.List<TextInputLayout> animated) {
        if (child instanceof TextInputLayout field) {
            if (field.isHintAnimationEnabled()) {
                animated.add(field);
                field.setHintAnimationEnabled(false);
            }
        } else if (child instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) pauseHintAnimations(group.getChildAt(i), animated);
        }
    }

    // 屏幕尺寸/方向变化后刷新值控件显示；默认没有需要重算的值
    public void refreshValue() {
    }

    protected abstract void initBase();

    protected abstract void initCustom();
}
