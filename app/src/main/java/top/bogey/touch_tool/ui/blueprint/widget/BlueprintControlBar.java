package top.bogey.touch_tool.ui.blueprint.widget;

import android.content.Context;
import android.util.AttributeSet;

import androidx.core.graphics.ColorUtils;

import com.google.android.material.card.MaterialCardView;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.ui.blueprint.BlueprintCardColors;
import top.bogey.touch_tool.utils.DisplayUtil;

// 蓝图工具栏按所在窗口取色，延迟加载的选中栏和窄屏第二行也共用卡片配色。
public final class BlueprintControlBar extends MaterialCardView {
    public BlueprintControlBar(Context context, AttributeSet attrs) {
        super(context, attrs);
        BlueprintCardColors colors = BlueprintCardColors.resolve(getContext());
        if (colors.primary() == getContext().getColor(R.color.theme_primary)) return;
        // 用户选的颜色可能与图标接近，先用卡面混色，仍不够清晰时退回主题表面色。
        int surface = colors.surface();
        if (ColorUtils.calculateContrast(colors.primary(), surface) < 4.5) {
            surface = DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorSurface);
        }
        setCardBackgroundColor(surface);
    }
}
