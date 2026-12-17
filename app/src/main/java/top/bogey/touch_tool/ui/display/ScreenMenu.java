package top.bogey.touch_tool.ui.display;

import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.PopupWindow;

import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;

import top.bogey.touch_tool.databinding.PopupScreenMenuBinding;
import top.bogey.touch_tool.databinding.PopupScreenRowBinding;

// 管理页、屏幕卡片和应用操作共用设置页的菜单行样式。
final class ScreenMenu {
    private final ScreenUi ui;
    private final PopupScreenMenuBinding menu;
    private final PopupWindow popup;

    ScreenMenu(ScreenUi ui) {
        this.ui = ui;
        menu = PopupScreenMenuBinding.inflate(LayoutInflater.from(ui.context));
        popup = new PopupWindow(menu.getRoot(), LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setElevation(ui.dp(6));
    }

    // 先收起菜单，再进入下一层弹窗或刷新页面。
    void item(@DrawableRes int icon, @StringRes int title, Runnable action) {
        var row = PopupScreenRowBinding.inflate(LayoutInflater.from(ui.context), menu.rows, true);
        row.icon.setImageResource(icon);
        row.label.setText(title);
        row.getRoot().setOnClickListener(v -> {
            popup.dismiss();
            action.run();
        });
    }

    // 释放、删除等操作与常用命令分组。
    void divider() {
        View line = new View(ui.context);
        line.setBackgroundColor(ui.color(com.google.android.material.R.attr.colorOutlineVariant));
        var params = new LinearLayout.LayoutParams(-1, ui.dp(1));
        params.setMargins(ui.dp(8), 0, ui.dp(8), 0);
        menu.rows.addView(line, params);
    }

    // 按锚点上下可用空间限制高度，横屏及小窗仍能滚动到末项。
    void show(View anchor) {
        int available = popup.getMaxAvailableHeight(anchor) - ui.dp(8);
        menu.getRoot().measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        // END 定位会在首次布局前使用窗口宽度，保留 WRAP_CONTENT 会让菜单贴到屏幕边缘。
        popup.setWidth(menu.getRoot().getMeasuredWidth());
        int height = menu.getRoot().getMeasuredHeight();
        popup.setHeight(available > 0 ? Math.min(height, available) : height);
        int inset = anchor instanceof androidx.appcompat.widget.Toolbar ? ui.dp(8) : 0;
        popup.showAsDropDown(anchor, -inset, 0, Gravity.END);
    }
}
