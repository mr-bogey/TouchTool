package top.bogey.touch_tool.ui.display;

import android.content.Context;
import android.text.Editable;
import android.text.InputFilter;
import android.widget.LinearLayout;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.function.BiConsumer;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.service.display.DisplayProfile;
import top.bogey.touch_tool.service.display.DisplaySessionPool;
import top.bogey.touch_tool.service.display.ScreenConfig;
import top.bogey.touch_tool.ui.setting.DisplaySettingActivity;
import top.bogey.touch_tool.ui.setting.widget.SettingInputDialog;
import top.bogey.touch_tool.ui.setting.widget.SettingRowCorner;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

// 新建、复制和编辑共用全屏表单。保存时才提交，运行中修改不会重建正在使用的屏。
final class ScreenEditor {
    private final ScreenUi ui;
    private final ScreenConfig draft;
    private final LinearLayout fields;
    private final boolean creating;
    private final boolean allowStart;
    private final BiConsumer<ScreenConfig, Boolean> done;
    private final androidx.appcompat.app.AlertDialog dialog;
    private final TextInputLayout inputBox;
    private final TextInputEditText name;

    static void show(Context context, ScreenConfig draft, boolean allowStart, BiConsumer<ScreenConfig, Boolean> done) {
        new ScreenEditor(context, draft, allowStart, done);
    }

    private ScreenEditor(Context context, ScreenConfig input, boolean allowStart, BiConsumer<ScreenConfig, Boolean> done) {
        this.ui = new ScreenUi(context);
        this.done = done;
        this.allowStart = allowStart;
        draft = input == null ? new ScreenConfig() : input;
        creating = ScreenConfig.find(draft.id) == null;
        if (input == null) {
            int number = 1;
            while (duplicate("虚拟屏 " + number)) number++;
            draft.name = "虚拟屏 " + number;
        }
        LinearLayout root = ui.column(0);
        MaterialToolbar bar = new MaterialToolbar(context);
        bar.setTitle(creating ? "添加虚拟屏" : "编辑虚拟屏");
        bar.setNavigationIcon(ui.toolbarIcon(R.drawable.icon_close));
        bar.setNavigationContentDescription("取消");
        root.addView(bar, -1, -2);
        LinearLayout body = ui.column(16);
        root.addView(ui.scroll(body), new LinearLayout.LayoutParams(-1, 0, 1));
        inputBox = new TextInputLayout(context);
        inputBox.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        inputBox.setHint("屏幕名称");
        name = new TextInputEditText(inputBox.getContext());
        name.setSingleLine(true);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(36)});
        name.setText(draft.name);
        name.setSelectAllOnFocus(true);
        name.addTextChangedListener(new TextChangedListener() {
            @Override public void afterTextChanged(Editable s) {
                if (inputBox.getError() != null) inputBox.setError(null);
            }
        });
        inputBox.addView(name, -1, -2);
        body.addView(inputBox, -1, -2);
        fields = ui.column(0);
        body.addView(fields);
        refresh();
        dialog = new MaterialAlertDialogBuilder(context).setView(root).create();
        dialog.setOnCancelListener(d -> done.accept(null, false));
        bar.setNavigationOnClickListener(v -> dialog.cancel());
        bar.getMenu().add("保存").setOnMenuItemClickListener(item -> {
            save(false); return true;
        }).setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS);
        dialog.show();
        var window = dialog.getWindow();
        window.setBackgroundDrawableResource(android.R.color.transparent);
        root.setBackgroundColor(ui.color(com.google.android.material.R.attr.colorSurface));
        window.setLayout(-1, -1);
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    private boolean duplicate(String value) {
        return ScreenConfig.all().stream().anyMatch(it -> !it.id.equals(draft.id) && it.name.equals(value));
    }

    private void save(boolean start) {
        String value = String.valueOf(name.getText()).trim();
        if (value.isEmpty() || duplicate(value)) {
            inputBox.setError(value.isEmpty() ? "请输入屏幕名称" : "名称已存在");
            return;
        }
        draft.name = value;
        ScreenConfig.save(draft);
        dialog.dismiss();
        done.accept(draft, start);
    }

    // 只更新选项区域，保留名称、焦点与滚动位置。
    private void refresh() {
        fields.removeAllViews();
        ui.section(fields, "显示参数");
        LinearLayout display = ui.group(fields);
        ui.option(display, R.drawable.icon_settings, "建屏参数", (draft.profile.isEmpty() ? "跟随全局" : DisplayProfile.fromJson(draft.profile).label()),
                anchor -> ui.profile(draft.profile, json -> { draft.profile = json; refresh(); }));
        String[] directions = {"跟随配置", "横屏", "竖屏"};
        ui.option(display, R.drawable.icon_mobile, "屏幕方向", directions[draft.orientation], anchor ->
                ui.choose("屏幕方向", directions, draft.orientation, i -> { draft.orientation = i; refresh(); }));
        SettingRowCorner.applyGroup(display);
        ui.caption(fields, "生效参数 · " + draft.resolve().label(), ui.muted);
        ui.section(fields, "启动与关闭");
        LinearLayout start = ui.group(fields);
        ui.switchRow(start, R.drawable.icon_play_arrow, "任务需要时自动启动", draft.autoStart,
                value -> draft.autoStart = value);
        ui.option(start, R.drawable.icon_apps, "默认启动应用", (draft.app.isEmpty() ? "无" : draft.app), anchor ->
                DisplaySettingActivity.pickApp(ui.context, pkg -> {
                    if (pkg.equals(ui.context.getPackageName())) { ui.toast("请选择其他应用"); return; }
                    draft.app = pkg;
                    refresh();
                }));
        if (!draft.app.isEmpty()) ui.option(start, R.drawable.icon_delete, "清除默认应用", "", anchor -> { draft.app = ""; refresh(); });
        ui.option(start, R.drawable.icon_timer, "生命周期", draft.lifeLabel(), anchor ->
                ui.choose("生命周期", new String[]{"手动关闭", "空闲 5 分钟且无应用时关闭", "指定分钟后关闭（可能结束应用）"},
                        draft.lifetime, index -> {
                            if (index == 2) SettingInputDialog.showNumber(ui.context, R.string.display_keep_alive_minutes,
                                    draft.minutes, 1, 120, value -> { draft.minutes = value; draft.lifetime = 2; refresh(); });
                            else { draft.lifetime = index; refresh(); }
                        }));
        SettingRowCorner.applyGroup(start);
        ui.section(fields, "高级设置");
        LinearLayout advanced = ui.group(fields);
        String[] flags = {"跟随全局", "兼容", "默认", "独占"};
        ui.option(advanced, R.drawable.icon_person_check, "兼容模式", flags[draft.flags + 1], anchor ->
                ui.choose("兼容模式", flags, draft.flags + 1, index -> { draft.flags = index - 1; refresh(); }));
        String[] keep = {"跟随全局", "关闭", "前台服务", "定期活性触摸", "唤醒锁"};
        ui.option(advanced, R.drawable.icon_battery_android_full, "任务挂机保活", keep[draft.activityKeep + 1], anchor ->
                ui.choose("任务挂机保活", keep, draft.activityKeep + 1, index -> { draft.activityKeep = index - 1; refresh(); }));
        SettingRowCorner.applyGroup(advanced);
        if (DisplaySessionPool.getInstance().namedTarget(draft.id) != null)
            ui.body(fields, "显示参数和兼容模式在下次启动屏幕时生效。", ui.muted);
        else if (allowStart) ui.button(fields, "保存并启动", true, () -> save(true));
        fields.setPadding(0, 0, 0, ui.dp(32));
    }
}
