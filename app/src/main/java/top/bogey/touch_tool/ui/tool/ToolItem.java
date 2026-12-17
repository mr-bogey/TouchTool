package top.bogey.touch_tool.ui.tool;

import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;

public record ToolItem(String id, @DrawableRes int icon, @StringRes int name, Runnable localAction) {
    // 普通工具同时支持卡片点击和链接启动。
    public ToolItem(String id, @DrawableRes int icon, @StringRes int name) {
        this(id, icon, name, null);
    }
}
