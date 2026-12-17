package top.bogey.touch_tool.ui.blueprint;

import android.content.Context;

import androidx.core.graphics.ColorUtils;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.utils.DisplayUtil;

/** 编辑卡片、平移预览与整图总览共用的卡片配色。 */
public record BlueprintCardColors(int surface, int stroke, int primary, int selectedSurface) {
    // 取窗口实际生效的调色板，纯黑主题沿用中性底色。
    public static BlueprintCardColors resolve(Context context) {
        int primary = DisplayUtil.getAttrColor(context, androidx.appcompat.R.attr.colorPrimary);
        int surface = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorSurfaceContainerLow);
        int stroke = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorOutlineVariant);
        int selected = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorSecondaryContainer);
        if (primary != context.getColor(R.color.theme_primary)) {
            int container = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorPrimaryContainer);
            // 保留浅色或深色表面的明度，避免同色系标题在选中时和底色混在一起。
            selected = ColorUtils.blendARGB(surface, selected, 0.60f);
            surface = ColorUtils.blendARGB(surface, container, 0.25f);
            stroke = ColorUtils.blendARGB(stroke, primary, 0.45f);
        }
        return new BlueprintCardColors(surface, stroke, primary, selected);
    }
}
