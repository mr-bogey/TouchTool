package top.bogey.touch_tool.ui.display;

import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.ui.setting.widget.SettingRowCorner;
import top.bogey.touch_tool.bean.save.task.TaskSummary;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.DisplaySessionPool.Target;
import top.bogey.touch_tool.service.display.ScreenApps;
import top.bogey.touch_tool.service.display.ScreenConfig;
import top.bogey.touch_tool.service.display.TaskDumpParser.AppWindow;
import top.bogey.touch_tool.ui.custom.float_view.DisplayWindowFloatView;
import top.bogey.touch_tool.ui.setting.DisplaySettingActivity;

// 两个方向共用一套选窗和移屏流程。主屏由 null 表示，失效的虚拟屏不能当成主屏。
final class ScreenActions {
    private final ScreenActivity page;
    private final ScreenUi ui;

    ScreenActions(ScreenActivity page) {
        this.page = page;
        ui = page.ui;
    }

    String label(String pkg) {
        try {
            var pm = page.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception ignored) { return pkg; }
    }

    List<AppWindow> on(Target target) {
        int id = target == null ? 0 : target.session().getDisplayId();
        List<AppWindow> result = new ArrayList<>();
        for (var app : page.windows) if (app.display() == id) result.add(app);
        return result;
    }

    String top(Target target) {
        for (var app : on(target)) if (app.visible()) return label(app.pkg());
        return "暂无前台应用";
    }

    void apps(LinearLayout box, Target target) {
        ui.section(box, "当前屏幕应用");
        if (target.controlled()) ui.body(box, "屏幕正在使用，结束控制后可移动应用。", ui.muted);
        var windows = on(target);
        if (windows.isEmpty()) ui.body(box, "没有可识别的应用窗口", ui.muted);
        var rows = ui.group(box);
        for (var app : windows) {
            ui.option(rows, R.drawable.icon_apps, label(app.pkg()) + (app.visible() ? " · 前台" : " · 后台"),
                    app.pkg() + " · #" + app.task(), anchor -> appMenu(anchor, app, target));
        }
        SettingRowCorner.applyGroup(rows);
        var row = ui.row(box);
        var open = ui.button(row, "打开应用", true, () -> DisplaySettingActivity.pickApp(page, pkg -> open(target, pkg)));
        open.setIconResource(R.drawable.icon_add);
        open.setEnabled(!target.controlled());
        ui.button(row, "移入应用", false, () -> incoming(target)).setEnabled(!target.controlled());
    }

    // 以应用卡片为锚点，查看信息不要求屏幕空闲。
    private void appMenu(View anchor, AppWindow app, Target source) {
        ScreenMenu menu = new ScreenMenu(ui);
        menu.item(R.drawable.icon_app, R.string.screen_app_front,
                () -> whenIdle(source, () -> open(source, app.pkg())));
        menu.item(R.drawable.icon_mobile, R.string.screen_app_home,
                () -> whenIdle(source, () -> move(app, source, null)));
        menu.item(R.drawable.icon_swap_horiz, R.string.screen_app_move,
                () -> whenIdle(source, () -> chooseDestination(app, source)));
        menu.divider();
        menu.item(R.drawable.icon_info, R.string.screen_app_info, () -> page.startActivity(
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.pkg()))));
        menu.show(anchor);
    }

    // 保留控制期间禁止切换应用的提示。
    private void whenIdle(Target source, Runnable action) {
        if (source.controlled()) ui.toast("请先结束控制");
        else action.run();
    }

    // 已有其他窗口时先征求用户选择，不能直接重启或挤走另一个任务。
    private void open(Target target, String pkg) {
        if (pkg.equals(page.getPackageName())) { ui.toast("请选择其他应用"); return; }
        page.async(ScreenApps::windows, apps -> {
            page.windows = apps;
            for (var app : apps) {
                if (!pkg.equals(app.pkg()) || app.display() == target.session().getDisplayId()) continue;
                Target source = find(app.display());
                if (app.display() != 0 && (source == null || source.controlled())) {
                    ui.toast("应用已在其他屏幕使用"); return;
                }
                new MaterialAlertDialogBuilder(page).setTitle("已有应用窗口")
                        .setMessage("将「" + label(pkg) + "」从" + screenName(source) + "移入此屏幕？")
                        .setNegativeButton("取消", null).setPositiveButton("移入", (d, w) -> move(app, source, target)).show();
                return;
            }
            page.async(() -> { ScreenApps.open(target, pkg); return ScreenApps.windows(); }, this::changed);
        });
    }

    private String screenName(Target target) {
        if (target == null) return "主屏";
        ScreenConfig config = ScreenConfig.find(page.pool.namedId(target.session()));
        return config == null ? "屏 " + target.session().getDisplayId() : config.name;
    }

    private Target find(int id) {
        for (var t : page.pool.targets()) if (t.session().getDisplayId() == id) return t;
        return null;
    }

    // 从目标端直接列出其他屏幕上的窗口，来源名称随窗口一起展示。
    void incoming(Target target) {
        pickWindow(target, true);
    }

    void outgoing(Target source) {
        pickWindow(source, false);
    }

    private void pickWindow(Target endpoint, boolean incoming) {
        page.async(ScreenApps::windows, result -> {
            page.windows = result;
            List<AppWindow> options = new ArrayList<>();
            List<Target> sources = new ArrayList<>();
            List<String> names = new ArrayList<>();
            int screen = endpoint == null ? 0 : endpoint.session().getDisplayId();
            for (var app : result) {
                if (incoming == (app.display() == screen)) continue;
                Target source = find(app.display());
                if (app.display() != 0 && (source == null || source.controlled() || page.pool.namedId(source.session()) == null)) continue;
                options.add(app);
                sources.add(source);
                names.add(label(app.pkg()) + "  ·  " + screenName(source) + "  #" + app.task());
            }
            if (options.isEmpty()) { ui.toast("没有可移动的独立窗口"); return; }
            new MaterialAlertDialogBuilder(page).setTitle((incoming ? "移入应用到" + screenName(endpoint) : "从" + screenName(endpoint) + "移出应用"))
                    .setItems(names.toArray(new String[0]), (d, i) -> {
                        if (incoming) move(options.get(i), sources.get(i), endpoint);
                        else chooseDestination(options.get(i), sources.get(i));
                    }).setNegativeButton("取消", null).show();
        });
    }

    private void chooseDestination(AppWindow app, Target source) {
        List<ScreenConfig> choices = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (ScreenConfig config : ScreenConfig.all()) {
            Target target = page.pool.namedTarget(config.id);
            if (target != null && target.session().getDisplayId() == app.display()) continue;
            choices.add(config);
            names.add(config.name + "  ·  " + (target == null ? "选择后启动" : target.controlled() ? "使用中" : top(target)));
        }
        names.add("＋ 新建虚拟屏");
        new MaterialAlertDialogBuilder(page).setTitle("移动「" + label(app.pkg()) + "」到")
                .setItems(names.toArray(new String[0]), (d, i) -> {
                    if (i == choices.size()) {
                        ScreenEditor.show(page, null, false, (config, launch) -> {
                            if (config != null) page.start(config, t -> move(app, source, t));
                        });
                        return;
                    }
                    ScreenConfig config = choices.get(i);
                    Target target = page.pool.namedTarget(config.id);
                    if (target == null) page.start(config, t -> move(app, source, t));
                    else if (target.controlled()) ui.toast("目标屏幕正在使用");
                    else move(app, source, target);
                }).setNegativeButton("取消", null).show();
    }

    private void move(AppWindow app, Target source, Target target) {
        if (target == null) {
            ui.choose("移回「" + label(app.pkg()) + "」", new String[]{"移回并立即打开", "移回并留在后台"},
                    SettingSaver.DISPLAY_PARK_MAIN.get() ? 1 : 0, index -> {
                        SettingSaver.DISPLAY_PARK_MAIN.set(index == 1);
                        transfer(app, source, null, index == 1);
                    });
        } else if (!on(target).isEmpty()) {
            new MaterialAlertDialogBuilder(page).setTitle("移入「" + screenName(target) + "」？")
                    .setMessage(top(target) + " 将切换到后台。")
                    .setPositiveButton("移入", (d, w) -> transfer(app, source, target, false))
                    .setNegativeButton("取消", null).show();
        } else transfer(app, source, target, false);
    }

    private void transfer(AppWindow app, Target source, Target target, boolean park) {
        page.async(() -> {
            ScreenApps.move(app, source, target, park);
            return ScreenApps.windows();
        }, this::changed);
    }

    private void changed(List<AppWindow> result) {
        page.windows = result;
        page.render();
    }

    // 任务列表只读存档绑定，执行和停止针对当前独占控制者。
    void tasks(LinearLayout box, ScreenConfig screen, Target target) {
        if (target != null && target.controlled()) {
            ui.section(box, "当前控制者");
            ui.button(box, target.taskTitle() + " · 停止", false, () -> stop(target));
        }
        var tasks = page.bound(screen.id);
        ui.section(box, "关联任务  ·  " + tasks.size());
        for (TaskSummary task : tasks) {
            var card = ui.card(box, false);
            ui.title(card, task.getTitle(), ui.muted);
            var tools = ui.row(card);
            ui.button(tools, "运行", true, () -> page.load(task, t -> ScreenPicker.run(page, t)));
            ui.button(tools, "更改屏幕", false, () -> page.load(task, t -> ScreenPicker.show(page, t, false, page::reloadTasks)));
        }
        ui.button(box, "关联任务", false, () -> selectTask(screen, true)).setIconResource(R.drawable.icon_add);
        ui.button(box, "临时运行其他任务", false, () -> selectTask(screen, false));
    }

    void stop(Target target) {
        if (DisplayWindowFloatView.controls(target)) { DisplayWindowFloatView.dismissWindow(); return; }
        var service = MainApplication.getInstance().getService();
        if (service != null) for (TaskRunnable task : service.getRunningTask()) {
            if (!task.controlsScreen(target)) continue;
            ui.confirm("停止「" + target.taskTitle() + "」？", "停止后可手动控制此屏幕。", "停止任务", () -> {
                if (task.controlsScreen(target) && page.pool.isCurrent(target)) task.stop();
            });
            return;
        }
        ui.toast("请先结束当前控制");
    }

    private void selectTask(ScreenConfig screen, boolean bind) {
        List<TaskSummary> choices = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        for (TaskSummary task : page.tasks) {
            if (bind && task.getScreenId().equals(screen.id)) continue;
            if (!bind && !task.getActionTypes().contains("MANUAL_START")) continue;
            choices.add(task);
            var current = task.getScreenId().isEmpty() ? null : ScreenConfig.find(task.getScreenId());
            titles.add(task.getTitle() + (current == null ? "" : " · " + current.name));
        }
        if (choices.isEmpty()) { ui.toast(bind ? "暂无其他任务" : "没有可手动运行的任务"); return; }
        new MaterialAlertDialogBuilder(page).setTitle(bind ? "关联到" + screen.name : "临时运行")
                .setItems(titles.toArray(new String[0]), (d, index) -> page.load(choices.get(index), task -> {
                    if (bind) new MaterialAlertDialogBuilder(page).setTitle("修改默认运行屏幕？")
                            .setMessage(task.getTitle() + "\n" + ScreenPicker.label(task) + " → " + screen.name)
                            .setPositiveButton("关联", (dialog, i) -> {
                                task.setScreen(screen.id, screen.name);
                                task.setDisplayMode(Task.DISPLAY_MODE_NAMED);
                                task.save();
                                page.reloadTasks();
                            }).setNegativeButton("取消", null).show();
                    else page.async(task::copy, copy -> {
                        copy.setScreen(screen.id, screen.name);
                        copy.setDisplayMode(Task.DISPLAY_MODE_NAMED);
                        ScreenPicker.run(page, copy);
                    });
                })).setNegativeButton("取消", null).show();
    }
}
