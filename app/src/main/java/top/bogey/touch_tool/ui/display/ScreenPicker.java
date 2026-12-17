package top.bogey.touch_tool.ui.display;

import android.content.Context;
import android.content.Intent;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.radiobutton.MaterialRadioButton;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.ui.setting.widget.SettingRowCorner;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.display.DisplayKeepAlivePolicy;
import top.bogey.touch_tool.service.display.DisplayProfile;
import top.bogey.touch_tool.service.display.DisplaySessionPool;
import top.bogey.touch_tool.service.display.ScreenConfig;
import top.bogey.touch_tool.ui.setting.widget.SettingInputDialog;

// 蓝图、长按运行与全局设置使用同一份目标列表，确认前只修改草稿。
public final class ScreenPicker {
    private final ScreenUi ui;
    private final Task task;
    private final boolean run;
    private int mode;
    private String id;
    private String profile;
    private int life;
    private int minutes;
    private boolean preview;
    private boolean saveChoice;

    private ScreenPicker(Context context, Task task, boolean run) {
        ui = new ScreenUi(context);
        this.task = task;
        this.run = run;
        if (task == null) {
            id = SettingSaver.DISPLAY_DEFAULT_ID.get();
            mode = id.isEmpty() ? (SettingSaver.TASK_DISPLAY_MODE.get() == 1 ? 2 : 1) : 3;
        } else {
            id = task.getScreenId();
            mode = task.getDisplayMode();
            profile = task.getDisplayProfile();
            life = task.getDisplayKeepAliveMode();
            minutes = task.getDisplayKeepAliveMinutes();
            preview = task.isDisplayPreviewEnabled();
        }
    }

    public static void global(Context context, Runnable refresh) {
        new ScreenPicker(context, null, false).show(refresh);
    }

    public static void show(Context context, Task task, boolean run) {
        new ScreenPicker(context, task, run).show(() -> {});
    }

    static void show(Context context, Task task, boolean run, Runnable refresh) {
        new ScreenPicker(context, task, run).show(refresh);
    }

    public static String globalName() {
        String id = SettingSaver.DISPLAY_DEFAULT_ID.get();
        if (id.isEmpty()) return SettingSaver.TASK_DISPLAY_MODE.get() == 1 ? "自动分配虚拟屏" : "主屏";
        ScreenConfig config = ScreenConfig.find(id);
        return config == null ? "指定屏幕已缺失" : config.name;
    }

    public static String label(Task task) {
        return switch (task.getDisplayMode()) {
            case Task.DISPLAY_MODE_MAIN -> "主屏";
            case Task.DISPLAY_MODE_VIRTUAL -> "自动分配虚拟屏";
            case Task.DISPLAY_MODE_NAMED -> {
                ScreenConfig screen = ScreenConfig.find(task.getScreenId());
                yield screen == null ? "已缺失 · " + task.getScreenName() : screen.name;
            }
            default -> "跟随全局 · " + globalName();
        };
    }

    private void show(Runnable refresh) {
        LinearLayout box = ui.column(22);
        RadioGroup group = new RadioGroup(ui.context);
        box.addView(group, -1, -2);
        LinearLayout options = ui.column(0);
        if (task != null) add(group, "跟随全局 · " + globalName(), 0, "", options);
        add(group, "主屏", 1, "", options);
        add(group, "自动分配虚拟屏", 2, "", options);
        List<ScreenConfig> configs = ScreenConfig.all();
        for (ScreenConfig config : configs) {
            var target = DisplaySessionPool.getInstance().namedTarget(config.id);
            String state = target == null ? config.autoStart ? "按需启动" : "已关闭" : target.controlled() ? "占用中" : "已启动";
            add(group, config.name + "  ·  " + state + "\n" + config.resolve().label(), 3, config.id, options);
        }
        if (mode == 3 && ScreenConfig.find(id) == null)
            ui.body(box, "指定屏幕已缺失，请重新选择 " + (task == null ? "" : task.getScreenName()), ui.error);
        var actions = ui.row(box);
        box.addView(options);
        update(options);
        if (run) ui.toggle(box, "同时保存为任务默认屏幕", saveChoice)
                .setOnCheckedChangeListener((v, value) -> saveChoice = value);
        var dialog = new MaterialAlertDialogBuilder(ui.context)
                .setTitle(task == null ? "默认运行屏幕" : run ? "指定屏幕运行" : "运行屏幕")
                .setView(ui.scroll(box)).setNegativeButton("取消", null)
                .setPositiveButton(run ? "运行" : "保存", null).create();
        ui.button(actions, "新建屏幕", false, () -> {
            dialog.dismiss();
            ScreenEditor.show(ui.context, null, false, (screen, start) -> {
                if (screen != null) { mode = 3; id = screen.id; }
                show(refresh);
            });
        }).setIconResource(R.drawable.icon_add);
        ui.button(actions, "管理屏幕", false, () -> {
            dialog.dismiss();
            ui.context.startActivity(new Intent(ui.context, ScreenActivity.class));
        });
        dialog.show();
        dialog.getButton(-1).setOnClickListener(v -> {
            var config = mode == 3 ? ScreenConfig.find(id) : null;
            if (mode == 3 && config == null) {
                ui.toast("请重新选择运行屏幕");
                return;
            }
            if (task == null) {
                SettingSaver.TASK_DISPLAY_MODE.set(mode == 1 ? 0 : 1);
                SettingSaver.DISPLAY_DEFAULT_ID.set(mode == 3 ? id : "");
            } else {
                if (run && !saveChoice) {
                    dialog.dismiss();
                    top.bogey.touch_tool.utils.ThreadUtil.execute(() -> {
                        Task copy = task.copy();
                        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                            if (ui.context instanceof android.app.Activity activity && activity.isDestroyed()) return;
                            apply(copy, config);
                            run(ui.context, copy);
                        });
                    });
                    return;
                }
                apply(task, config);
                task.save();
                if (run) run(ui.context, task);
            }
            refresh.run();
            dialog.dismiss();
        });
    }

    // 临时运行只向副本应用本次选择。
    private void apply(Task selected, ScreenConfig config) {
        selected.setDisplayMode(mode);
        selected.setScreen(config == null ? "" : id, config == null ? "" : config.name);
        selected.setDisplayProfile(profile);
        selected.setDisplayKeepAlive(life, minutes);
        selected.setDisplayPreviewEnabled(preview);
    }

    private void add(RadioGroup group, String label, int value, String screen, LinearLayout options) {
        RadioButton radio = new MaterialRadioButton(ui.context);
        radio.setId(android.view.View.generateViewId());
        radio.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge);
        radio.setText(label);
        radio.setMinHeight(ui.dp(52));
        group.addView(radio, -1, -2);
        if (mode == value && (mode != 3 || screen.equals(id))) group.check(radio.getId());
        radio.setOnClickListener(v -> {
            mode = value;
            id = screen;
            update(options);
        });
    }

    // 指定屏只读展示配置，任务的自动分配覆盖值原样保留。
    private void update(LinearLayout box) {
        box.removeAllViews();
        if (task == null || mode == 1) return;
        String selected = mode == 0 ? SettingSaver.DISPLAY_DEFAULT_ID.get() : id;
        if (mode == 3 || (mode == 0 && !selected.isEmpty())) {
            ScreenConfig config = ScreenConfig.find(selected);
            if (config != null) ui.option(box, R.drawable.icon_mobile, config.name, config.resolve().label() + " · " + config.lifeLabel(),
                    anchor -> ui.context.startActivity(new Intent(ui.context, ScreenActivity.class).putExtra("screen", selected)));
        } else if (mode == 2 || SettingSaver.TASK_DISPLAY_MODE.get() == 1) {
            ui.option(box, R.drawable.icon_settings, "建屏参数", (profile.isEmpty() ? "跟随全局" : DisplayProfile.fromJson(profile).label()),
                    anchor -> ui.profile(profile, json -> { profile = json; update(box); }));
            ui.option(box, R.drawable.icon_timer, "屏生命周期", (life < 0 ? "跟随全局" : DisplayKeepAlivePolicy.of(life, minutes).label()),
                    anchor -> ui.choose("屏生命周期", new String[]{"跟随全局", "任务结束销毁", "保留到空闲", "保留指定分钟"},
                            life + 1, index -> {
                                if (index == 3) SettingInputDialog.showNumber(ui.context, R.string.display_keep_alive_minutes,
                                        minutes > 0 ? minutes : 5, 1, 120, value -> {
                                            minutes = value; life = 2; update(box);
                                        });
                                else { life = index - 1; update(box); }
                            }));
        }
        SettingRowCorner.applyGroup(box);
        var choice = ui.toggle(box, "自动显示预览" + (SettingSaver.TASK_DISPLAY_PREVIEW.get() ? "" : "（总开关已关）"), preview);
        choice.setId(R.id.screenPreviewChoice);
        choice.setOnCheckedChangeListener((v, value) -> preview = value);
    }

    // 复用蓝图手动运行入口，启动前提示明显的屏幕冲突，最终由屏池原子校验。
    static void run(Context context, Task task) {
        ScreenUi ui = new ScreenUi(context);
        var service = MainApplication.getInstance().getService();
        if (service == null || !service.isEnabled()) { ui.toast("请先开启无障碍服务"); return; }
        String id = task.resolvedScreenId();
        if (!id.isEmpty() || task.getDisplayMode() == 3) {
            ScreenConfig config = ScreenConfig.find(id);
            var target = DisplaySessionPool.getInstance().namedTarget(id);
            if (config == null) { ui.toast("指定屏幕已缺失，请重新选择"); return; }
            if (target != null && target.controlled()) { ui.toast("屏幕正在使用"); return; }
            if (target == null && !config.autoStart) { ui.toast("请先启动" + config.name); return; }
        }
        for (var action : task.getActions()) {
            if (action instanceof ManualStartAction manual) {
                service.runTask(task, manual);
                return;
            }
        }
        ui.toast("任务没有手动执行入口");
    }
}
