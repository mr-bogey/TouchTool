package top.bogey.touch_tool.ui.setting.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.core.view.ViewCompat;

import java.util.function.Consumer;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.databinding.WidgetSettingGroupBinding;
import top.bogey.touch_tool.utils.DisplayUtil;

// 单层折叠设置行。标题负责展开，子项继续使用原来的点击与保存逻辑。
public final class SettingWidgetGroup extends FrameLayout {
    private final WidgetSettingGroupBinding binding;
    private final SettingRevealAnimator reveal;
    private boolean expanded;
    private CharSequence summary;
    private CharSequence expandedSummary;

    public SettingWidgetGroup(Context context, AttributeSet attrs) {
        super(context, attrs);
        binding = WidgetSettingGroupBinding.inflate(LayoutInflater.from(context), this, true);
        SettingRowCorner.apply(context, attrs, binding.getRoot());
        reveal = new SettingRevealAnimator(binding.body);
        try (TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.SettingWidgetGroup)) {
            binding.title.setText(a.getText(R.styleable.SettingWidgetGroup_title));
            binding.icon.setImageResource(a.getResourceId(R.styleable.SettingWidgetGroup_icon, 0));
        }
    }

    // 将页面 XML 声明的子项放进动画容器，保留原 id 和布局边距，页面仍可直接绑定。
    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        while (getChildCount() > 1) {
            View child = getChildAt(1);
            removeViewAt(1);
            binding.body.addView(child, new LinearLayout.LayoutParams((MarginLayoutParams) child.getLayoutParams()));
        }
    }

    // 任务区块可能晚于视图状态恢复才创建，由页面在绑定时传入展开状态。
    public void bindExpansion(boolean initial, Consumer<Boolean> onChange) {
        setExpanded(initial, false);
        binding.header.setOnClickListener(v -> {
            setExpanded(!expanded, true);
            onChange.accept(expanded);
        });
    }

    // 两种摘要均由当前设置值生成。
    public void setSummary(CharSequence collapsed, CharSequence opened) {
        summary = collapsed;
        expandedSummary = opened;
        binding.summary.setText(expanded ? expandedSummary : summary);
    }

    // 同步展开箭头、无障碍提示和摘要。
    private void setExpanded(boolean value, boolean animate) {
        expanded = value;
        binding.arrow.setImageResource(value ? R.drawable.icon_keyboard_arrow_up : R.drawable.icon_keyboard_arrow_down);
        ViewCompat.setStateDescription(binding.header, getContext().getString(
                value ? R.string.setting_group_open : R.string.setting_group_closed));
        binding.summary.setTextColor(DisplayUtil.getAttrColor(getContext(), value
                ? com.google.android.material.R.attr.colorOnSurfaceVariant : androidx.appcompat.R.attr.colorPrimary));
        binding.summary.setText(value ? expandedSummary : summary);
        reveal.apply(value, animate);
    }
}
