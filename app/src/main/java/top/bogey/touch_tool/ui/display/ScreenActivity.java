package top.bogey.touch_tool.ui.display;

import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.databinding.ItemScreenTitleBinding;
import top.bogey.touch_tool.databinding.ScreenDetailTabsBinding;
import top.bogey.touch_tool.databinding.WidgetSettingSelectButtonHorizontalBinding;
import top.bogey.touch_tool.ui.setting.widget.SettingRowCorner;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.save.task.TaskSummary;
import top.bogey.touch_tool.bean.save.task.TaskSummarySaver;
import top.bogey.touch_tool.service.display.*;
import top.bogey.touch_tool.service.display.DisplaySessionPool.Target;
import top.bogey.touch_tool.service.display.TaskDumpParser.AppWindow;
import top.bogey.touch_tool.ui.BaseActivity;
import top.bogey.touch_tool.ui.custom.float_view.DisplayPreviewFloatView;
import top.bogey.touch_tool.ui.custom.float_view.DisplayWindowFloatView;
import top.bogey.touch_tool.ui.setting.CompatibilityCheckDialog;
import top.bogey.touch_tool.ui.setting.DisplayDiagnosticsExporter;
import top.bogey.touch_tool.ui.setting.DisplaySettingActivity;
import top.bogey.touch_tool.utils.AppLog;

// 竖屏列表与详情共用导航，宽屏同时展示。管理页本身不持有控制租约。
public final class ScreenActivity extends BaseActivity {
    final DisplaySessionPool pool = DisplaySessionPool.getInstance();
    final Handler main = new Handler(Looper.getMainLooper());
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<Preview> previews = new ArrayList<>();
    private record Preview(ImageView image, DisplaySession session, boolean large) {}
    private List<Target> targets = new ArrayList<>();
    List<AppWindow> windows = new ArrayList<>();
    List<TaskSummary> tasks = new ArrayList<>();
    private boolean loaded;
    private boolean wide;
    private boolean active;
    private boolean polling;
    private boolean connected;
    private boolean readFailed;
    private final java.util.Set<String> failedScreens = new java.util.HashSet<>();
    private String selected;
    private int tab;
    private String busy;
    private int listScroll;
    private ScrollView list;
    private ScrollView detail;
    private TextView timer;
    private volatile String timerScreen;
    private MaterialToolbar bar;
    private FrameLayout content;
    ScreenUi ui;
    private ScreenActions actions;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new ScreenUi(this);
        actions = new ScreenActions(this);
        selected = state == null ? getIntent().getStringExtra("screen") : state.getString("screen");
        tab = state == null ? 0 : state.getInt("tab");
        wide = getResources().getConfiguration().screenWidthDp >= 600;
        LinearLayout root = ui.column(0);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            var bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        bar = new MaterialToolbar(this);
        bar.setNavigationIcon(R.drawable.menu_arrow_back);
        bar.setNavigationContentDescription("返回");
        bar.setNavigationOnClickListener(v -> back());
        root.addView(bar, -1, -2);
        content = new FrameLayout(this);
        root.addView(content, -1, -1);
        setContentView(root);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { back(); }
        });
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("screen", selected);
        state.putInt("tab", tab);
    }

    private void back() {
        if (wide || selected == null) finish();
        else { selected = null; render(); }
    }

    @Override protected void onResume() {
        super.onResume();
        active = true;
        render();
        reloadTasks();
        main.post(poll);
        main.post(frames);
    }

    @Override protected void onPause() {
        active = false;
        main.removeCallbacks(poll);
        main.removeCallbacks(frames);
        super.onPause();
    }

    @Override protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }

    // 只在管理页可见时读取屏幕变化；列表不变时不重建控件。
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!active) return;
            if (!polling) {
                polling = true;
                worker.execute(() -> {
                    boolean available = DisplayCapability.isAvailable();
                    List<AppWindow> result = new ArrayList<>();
                    boolean failed = false;
                    try {
                        if (available && !pool.targets().isEmpty()) result = ScreenApps.windows();
                    } catch (RuntimeException ignored) { failed = true; }
                    boolean error = failed;
                    String countdownId = timerScreen;
                    long remaining = countdownId == null ? -1 : pool.remaining(countdownId);
                    List<AppWindow> snapshot = result;
                    main.post(() -> {
                        polling = false;
                        if (!active) return;
                        if (timer != null && countdownId != null && countdownId.equals(timerScreen)) showTimer(remaining);
                        if (connected != available || error != readFailed || !windows.equals(snapshot) || !targets.equals(pool.targets())) {
                            readFailed = error;
                            for (Target previous : targets) {
                                String key = pool.namedId(previous.session());
                                if (key != null && !previous.session().isUsable()) failedScreens.add(key);
                            }
                            connected = available;
                            windows = snapshot;
                            render();
                        }
                    });
                });
            }
            main.postDelayed(this, 2000);
        }
    };

    private boolean drawing;
    private int tick;
    private final Runnable frames = new Runnable() {
        @Override public void run() {
            if (!active) return;
            boolean thumbs = tick++ % 5 == 0;
            if (!drawing) {
                List<Preview> visible = new ArrayList<>();
                for (var p : previews) if ((thumbs || p.large()) && p.image().getGlobalVisibleRect(new Rect())) visible.add(p);
                if (!visible.isEmpty()) {
                    drawing = true;
                    worker.execute(() -> {
                        try {
                            for (var p : visible) {
                                var image = p.session().thumbnail(p.large() ? 840 : 224);
                                if (image != null) main.post(() -> {
                                    if (active && p.image().isAttachedToWindow()) p.image().setImageBitmap(image);
                                });
                            }
                        } finally {
                            main.post(() -> drawing = false);
                        }
                    });
                }
            }
            main.postDelayed(this, 200);
        }
    };

    // 所有耗时操作都在后台串行执行，失败后保留原有页面并报告原因。
    <T> void async(Supplier<T> work, Consumer<T> success) {
        worker.execute(() -> {
            try {
                T data = work.get();
                main.post(() -> {
                    if (!isDestroyed() && !isFinishing()) success.accept(data);
                });
            } catch (Exception e) {
                AppLog.e("虚拟屏", "屏幕操作失败", e);
                main.post(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    if (busy != null) failedScreens.add(busy);
                    busy = null;
                    ui.toast(e.getMessage() == null ? "操作失败，请刷新后重试" : e.getMessage());
                    render();
                });
            }
        });
    }

    // 大任务含图片和模型参数，只读取摘要，避免进入管理页时反序列化整个任务库。
    void reloadTasks() {
        async(() -> {
            var store = TaskSaver.getInstance();
            List<TaskSummary> snapshots = new ArrayList<>();
            for (String id : store.getTaskIds()) {
                Task cached = store.getCachedTask(id);
                var summary = cached == null ? TaskSummarySaver.getInstance().get(id) : TaskSummary.from(cached);
                if (summary == null) summary = TaskSummary.fromJson(store.readTaskJson(id));
                if (summary != null) snapshots.add(summary);
            }
            return snapshots;
        }, result -> {
            tasks = result;
            loaded = true;
            render();
        });
    }

    void load(TaskSummary summary, Consumer<Task> action) {
        async(() -> TaskSaver.getInstance().getTask(summary.getId()), task -> {
            if (task == null) { ui.toast("该任务已删除"); reloadTasks(); }
            else action.accept(task);
        });
    }

    List<TaskSummary> bound(String id) {
        List<TaskSummary> result = new ArrayList<>();
        for (TaskSummary task : tasks) if (id.equals(task.getScreenId())) result.add(task);
        return result;
    }

    // 切页保留列表位置，定时刷新保留详情滚动位置。
    void render() {
        if (!active) return;
        if (list != null) listScroll = list.getScrollY();
        int y = detail == null ? 0 : detail.getScrollY();
        list = detail = null;
        timer = null;
        timerScreen = null;
        content.removeAllViews();
        previews.clear();
        targets = pool.targets();
        List<ScreenConfig> configs = ScreenConfig.all();
        ScreenConfig screen = ScreenConfig.find(selected);
        if (screen == null && wide && !configs.isEmpty()) screen = configs.get(0);
        selected = screen == null ? null : screen.id;
        bar.setTitle(wide || screen == null ? "虚拟屏管理" : screen.name);
        bar.getMenu().clear();
        bar.getMenu().add("全局设置").setIcon(ui.toolbarIcon(R.drawable.icon_settings)).setOnMenuItemClickListener(item -> {
            startActivity(new Intent(this, DisplaySettingActivity.class));
            return true;
        }).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        if (wide) bar.getMenu().add("添加屏幕").setIcon(ui.toolbarIcon(R.drawable.icon_add))
                .setOnMenuItemClickListener(item -> { edit(null); return true; })
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        ScreenConfig current = screen;
        bar.getMenu().add(R.string.more).setIcon(ui.toolbarIcon(R.drawable.icon_more_vert))
                .setOnMenuItemClickListener(item -> {
                    if (current == null || wide) managerMenu();
                    else screenMenu(bar, current);
                    return true;
                }).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        LinearLayout panes = new LinearLayout(this);
        content.addView(panes, -1, -1);
        if (screen == null || wide) {
            FrameLayout left = new FrameLayout(this);
            panes.addView(left, new LinearLayout.LayoutParams(0, -1, wide ? 0.43f : 1f));
            LinearLayout box = ui.column(16);
            box.setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(6));
            list = ui.scroll(box);
            var listParams = new FrameLayout.LayoutParams(-1, -1);
            if (!wide) listParams.bottomMargin = ui.dp(80);
            left.addView(list, listParams);
            ScrollView scroll = list;
            scroll.post(() -> scroll.scrollTo(0, listScroll));
            overview(box, configs);
            ExtendedFloatingActionButton add = new ExtendedFloatingActionButton(this);
            add.setText("添加屏幕");
            add.setIconResource(R.drawable.icon_add);
            add.setOnClickListener(v -> edit(null));
            var params = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
            params.setMargins(0, 0, ui.dp(18), ui.dp(16));
            if (!wide) left.addView(add, params);
        }
        if (screen != null) {
            LinearLayout box = ui.column(16);
            box.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(32));
            detail = ui.scroll(box);
            panes.addView(detail, new LinearLayout.LayoutParams(0, -1, 0.57f));
            ScrollView scroll = detail;
            scroll.post(() -> scroll.scrollTo(0, y));
            details(box, screen);
        }
    }

    // 每次展开时读取当前显示偏好，诊断和释放操作单独分组。
    private void managerMenu() {
        ScreenMenu menu = new ScreenMenu(ui);
        menu.item(R.drawable.icon_refresh, R.string.display_refresh_status, this::reloadTasks);
        boolean temp = SettingSaver.DISPLAY_SHOW_TEMP.get();
        menu.item(R.drawable.icon_hourglass_bottom, temp ? R.string.screen_hide_temporary : R.string.screen_show_temporary, () -> {
            SettingSaver.DISPLAY_SHOW_TEMP.set(!temp);
            render();
        });
        boolean thumb = SettingSaver.DISPLAY_SHOW_THUMB.get();
        menu.item(thumb ? R.drawable.icon_visibility_off : R.drawable.icon_visibility,
                thumb ? R.string.screen_hide_thumbnail : R.string.screen_show_thumbnail, () -> {
            SettingSaver.DISPLAY_SHOW_THUMB.set(!thumb);
            render();
        });
        menu.divider();
        menu.item(R.drawable.icon_check_circle, R.string.compatibility_check, () -> CompatibilityCheckDialog.show(this));
        menu.item(R.drawable.icon_share, R.string.display_export_log, () -> DisplayDiagnosticsExporter.exportAndShare(this));
        menu.divider();
        menu.item(R.drawable.icon_stop, R.string.screen_release_all, this::releaseAll);
        menu.show(bar);
    }

    private void overview(LinearLayout box, List<ScreenConfig> configs) {
        LinearLayout header = ui.card(box, true);
        int mode = SettingSaver.PERMISSION_SUPER_USER.get();
        String channel = mode == 1 ? "Shizuku" : mode == 2 ? "Root" : "特权通道";
        ui.title(header, channel + (connected ? " 已连接" : " 未连接") + "　" + targets.size() + " / " + pool.max() + " 运行中", ui.onAccent);
        if (!wide) ui.body(header, "默认运行 · " + ScreenPicker.globalName(), ui.onAccent);
        ui.onCardClick(header, () -> ScreenPicker.global(this, this::render));
        if (!connected) ui.caption(header, "可编辑配置，启动前请在超级用户中连接通道", ui.onAccent);
        LinearLayout mainCard = wide ? box : ui.card(box, false);
        int[] size = DisplaySession.mainMetrics();
        if (!wide) ui.title(mainCard, "主屏  ·  " + size[0] + " × " + size[1], ui.onSurface);
        var buttons = ui.row(mainCard);
        ui.button(buttons, wide ? "移回主屏" : "移入应用", false, () -> actions.incoming(null));
        ui.button(buttons, wide ? "从主屏移出" : "移出应用", false, () -> actions.outgoing(null));
        ui.section(box, "我的虚拟屏  ·  " + configs.size());
        if (configs.isEmpty()) ui.body(box, "添加一块屏幕，即可独立打开应用或关联任务。", ui.muted);
        for (var config : configs) {
            var target = pool.namedTarget(config.id);
            var card = ui.card(box, config.id.equals(selected));
            ui.onCardClick(card, () -> select(config, 0));
            title(card, config, target);
            if (wide) continue;
            if (target != null) {
                var row = ui.row(card);
                if (SettingSaver.DISPLAY_SHOW_THUMB.get() && hasContent(target)) preview(row, target.session(), false);
                var info = ui.column(6);
                ui.weight(row, info);
                ui.body(info, actions.top(target), ui.primary);
                if (target.controlled()) ui.caption(info, owner(target), ui.muted);
                ui.caption(info, metrics(target.session()), ui.muted);
                var shortcuts = ui.row(card);
                ui.button(shortcuts, "预览", true, () -> DisplayPreviewFloatView.openTarget(this, target));
                ui.button(shortcuts, "应用", false, () -> select(config, 0));
                ui.button(shortcuts, "任务", false, () -> select(config, 1));
            } else {
                var row = ui.row(card);
                ui.caption(row, config.resolve().label() + (loaded ? "\n关联 " + bound(config.id).size() + " 个任务" : ""), ui.muted);
                LinearLayout button = ui.column(0);
                row.addView(button, ui.dp(82), -2);
                ui.button(button, "启动", true, () -> start(config, t -> render())).setEnabled(busy == null);
            }
        }
        boolean first = true;
        if (SettingSaver.DISPLAY_SHOW_TEMP.get()) for (var target : targets) {
            if (pool.namedId(target.session()) != null) continue;
            if (first) { ui.section(box, "临时虚拟屏"); first = false; }
            var card = ui.card(box, false);
            ui.title(card, owner(target) + " · " + state(target), ui.primary);
            ui.caption(card, metrics(target.session()) + " · " + (target.controlled()
                    ? target.controller().policy.label() : "等待回收"), ui.muted);
            ui.button(card, "预览", false, () -> DisplayPreviewFloatView.openTarget(this, target));
        }
    }

    private String metrics(DisplaySession session) {
        return session.getWidth() + " × " + session.getHeight() + " · " + session.getDensityDpi() + " DPI · 屏 " + session.getDisplayId();
    }

    private String owner(Target target) {
        return target.taskTitle() == null ? "临时窗口" : target.taskTitle();
    }

    private String state(Target target) {
        if (target == null) return "已关闭";
        if (readFailed) return "窗口信息异常";
        if (DisplayWindowFloatView.controls(target)) return "手动控制";
        if (target.controlled()) return "任务中";
        return actions.on(target).isEmpty() ? "空闲" : "已启动";
    }

    private void title(LinearLayout box, ScreenConfig config, Target target) {
        var row = ItemScreenTitleBinding.inflate(getLayoutInflater(), box, true);
        row.title.setText(config.name);
        boolean failed = target == null && failedScreens.contains(config.id) && !config.id.equals(busy);
        row.status.setText(config.id.equals(busy) ? "处理中…" : failed ? "异常 · 可重试" : state(target));
        if (failed || target != null) {
            row.badge.setCardBackgroundColor(ui.color(failed ? com.google.android.material.R.attr.colorErrorContainer
                    : com.google.android.material.R.attr.colorPrimaryContainer));
            row.status.setTextColor(ui.color(failed ? com.google.android.material.R.attr.colorOnErrorContainer
                    : com.google.android.material.R.attr.colorOnPrimaryContainer));
        }
        row.more.setContentDescription(config.name + " 更多");
        row.more.setOnClickListener(v -> screenMenu(v, config));
    }

    // 先恢复选中项再监听，避免重建详情时触发第二次选屏。
    private void addTabs(LinearLayout box, ScreenConfig config) {
        var tabs = ScreenDetailTabsBinding.inflate(getLayoutInflater(), box, true).getRoot();
        for (String name : new String[]{"应用", "任务", "配置"}) {
            var button = WidgetSettingSelectButtonHorizontalBinding.inflate(getLayoutInflater(), tabs, true).getRoot();
            button.setId(View.generateViewId());
            button.setText(name);
            // 详情页没有设置卡片衬底，用表面容器色区分未选项。
            button.setBackgroundTintList(getColorStateList(R.color.screen_detail_tab));
        }
        tabs.check(tabs.getChildAt(tab).getId());
        tabs.addOnButtonCheckedListener((group, id, checked) -> {
            if (checked) select(config, group.indexOfChild(group.findViewById(id)));
        });
    }

    private void select(ScreenConfig config, int index) {
        selected = config.id;
        tab = index;
        detail = null;
        render();
    }

    // 部分 ROM 在窗口搬走后继续输出最后一帧，空屏不展示旧应用画面。
    private boolean hasContent(Target target) {
        return actions.on(target).stream().anyMatch(AppWindow::visible);
    }

    private void preview(LinearLayout box, DisplaySession session, boolean large) {
        ImageView image = new ImageView(this);
        image.setBackgroundColor(ui.color(com.google.android.material.R.attr.colorSurfaceContainerLow));
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription(large ? "实时画面，仅预览" : "屏幕缩略图");
        box.addView(image, large ? -1 : ui.dp(96), ui.dp(large ? (wide ? 142 : 208) : 72));
        previews.add(new Preview(image, session, large));
    }

    private void details(LinearLayout box, ScreenConfig config) {
        Target target = pool.namedTarget(config.id);
        if (wide) title(box, config, target);
        if (target == null) {
            ui.body(box, config.resolve().label() + " · " + config.lifeLabel(), ui.muted);
            ui.button(box, config.id.equals(busy) ? "正在启动…" : "启动屏幕", true,
                    () -> start(config, t -> render())).setEnabled(busy == null);
        } else {
            if (hasContent(target)) preview(box, target.session(), true);
            else ui.body(ui.card(box, false), "等待应用画面", ui.muted);
            if (!wide) ui.caption(box, state(target) + " · " + metrics(target.session()), ui.muted);
            var tools = ui.row(box);
            ui.button(tools, "悬浮预览", false, () -> DisplayPreviewFloatView.openTarget(this, target));
            ui.button(tools, DisplayWindowFloatView.controls(target) ? "结束控制" : "手动操作", true, () -> {
                if (DisplayWindowFloatView.controls(target)) DisplayWindowFloatView.dismissWindow();
                else if (target.controlled()) actions.stop(target);
                else DisplayWindowFloatView.control(target);
            });
            ui.button(tools, "关闭屏幕", false, () -> close(config, null));
            if (!target.controlled() && config.lifetime > 0) {
                timer = ui.button(box, "", false, () -> async(() -> {
                    pool.cancelTimer(config.id);
                    return true;
                }, done -> render()));
                timer.setVisibility(View.GONE);
                timerScreen = config.id;
            }
        }
        addTabs(box, config);
        if (tab == 0) {
            if (target == null) ui.body(box, "启动屏幕后可打开或移入应用。", ui.muted);
            else actions.apps(box, target);
        } else if (tab == 1) actions.tasks(box, config, target);
        else {
            var rows = ui.group(box);
            if (target != null) ui.option(rows, R.drawable.icon_mobile, "当前屏幕", metrics(target.session()), null);
            ui.option(rows, R.drawable.icon_settings, "建屏参数", config.resolve().label(), null);
            ui.option(rows, R.drawable.icon_timer, "关闭方式", config.lifeLabel(), null);
            ui.option(rows, R.drawable.icon_play_arrow, "任务自动启动", config.autoStart ? "开启" : "关闭", null);
            ui.option(rows, R.drawable.icon_apps, "默认应用", config.app.isEmpty() ? "无" : actions.label(config.app), null);
            if (target != null) ui.option(rows, R.drawable.icon_person_check, "实际 flags",
                    DisplayFlags.presetName(target.session().getFlagsPreset())
                            + " · 0x" + Integer.toHexString(target.session().getActualFlags()), null);
            SettingRowCorner.applyGroup(rows);
            ui.button(box, "编辑配置", true, () -> edit(config));
        }
    }

    // 读取留池期限不续租，轮询时只更新这一行，避免页面反复跳动。
    private void showTimer(long remaining) {
        timer.setVisibility(remaining < 0 ? View.GONE : View.VISIBLE);
        long minutes = (remaining + 59999) / 60000;
        timer.setText("等待关闭 · " + (minutes == 0 ? "即将检查" : "约 " + minutes + " 分钟") + "　取消倒计时");
    }

    // 卡片与详情页使用相同的操作，运行中的屏幕才显示重启和关闭。
    private void screenMenu(View anchor, ScreenConfig config) {
        ScreenMenu menu = new ScreenMenu(ui);
        menu.item(R.drawable.icon_edit, R.string.screen_edit, () -> edit(config));
        menu.item(R.drawable.icon_text_fields, R.string.screen_rename, () -> edit(config));
        menu.item(R.drawable.icon_content_copy, R.string.screen_copy, () -> {
            var copy = ScreenConfig.find(config.id);
            if (copy == null) return;
            copy.id = UUID.randomUUID().toString();
            copy.name += " 副本";
            edit(copy);
        });
        if (pool.namedTarget(config.id) != null) {
            menu.divider();
            menu.item(R.drawable.icon_refresh, R.string.screen_restart, () -> close(config, () -> start(config, t -> render())));
            menu.item(R.drawable.icon_stop, R.string.screen_close, () -> close(config, null));
        }
        menu.divider();
        menu.item(R.drawable.icon_delete, R.string.screen_delete, () -> delete(config));
        menu.show(anchor);
    }

    private void edit(ScreenConfig config) {
        ScreenConfig previous = config == null ? null : ScreenConfig.find(config.id);
        ScreenEditor.show(this, config, true, (saved, launch) -> {
            if (saved == null) return;
            render();
            Target target = pool.namedTarget(saved.id);
            if (launch) start(saved, t -> select(saved, 0));
            else if (target != null && previous != null) {
                if (previous.lifetime != saved.lifetime || previous.minutes != saved.minutes)
                    async(() -> { pool.resetTimer(saved.id); return true; }, done -> render());
                if (!previous.profile.equals(saved.profile) || previous.flags != saved.flags || previous.orientation != saved.orientation) {
                    if (target.controlled()) ui.toast("屏幕使用中，建屏设置下次启动生效");
                    else new MaterialAlertDialogBuilder(this).setTitle("重新启动后生效").setMessage("重启可能导致应用页面丢失")
                            .setNegativeButton("稍后生效", null).setPositiveButton("立即重启",
                                    (d, w) -> close(saved, () -> start(saved, t -> render()))).show();
                }
            }
        });
    }

    // 超过并发限制时仅列出可安全关闭的固定屏幕。
    void start(ScreenConfig config, Consumer<Target> callback) {
        if (busy != null) { ui.toast("请等待屏幕操作完成"); return; }
        if (pool.namedTarget(config.id) == null && pool.targets().size() >= pool.max()) {
            List<ScreenConfig> available = new ArrayList<>();
            for (var screen : ScreenConfig.all()) {
                var target = pool.namedTarget(screen.id);
                if (target != null && !target.controlled()) available.add(screen);
            }
            if (available.isEmpty()) { ui.toast("已达并发上限，请先释放虚拟屏"); return; }
            ui.choose("已达上限，选择关闭的屏幕", available.stream().map(c -> c.name).toArray(String[]::new),
                    -1, i -> close(available.get(i), () -> start(config, callback)));
            return;
        }
        busy = config.id;
        render();
        long epoch = DisplayBootstrap.epoch();
        async(() -> {
            var lease = pool.acquireNamed(config.id, epoch, "启动屏幕", true);
            if (lease == null) throw new IllegalStateException("启动失败，请检查 Root 或 Shizuku 连接");
            pool.release(lease);
            return pool.namedTarget(config.id);
        }, target -> {
            busy = null;
            render();
            if (target != null) { failedScreens.remove(config.id); callback.accept(target); }
        });
    }

    // 召回失败不释放屏幕。只有用户明确选择直接关闭时允许丢弃窗口。
    private void close(ScreenConfig config, Runnable after) {
        Target target = pool.namedTarget(config.id);
        if (target == null || target.controlled()) { ui.toast("请先停止任务或结束手动控制"); return; }
        var dialog = new MaterialAlertDialogBuilder(this).setTitle("关闭「" + config.name + "」？")
                .setMessage("直接关闭可能结束屏幕上的应用页面。")
                .setNegativeButton("取消", null)
                .setNeutralButton("直接关闭", (d, w) -> finishClose(config, target, false, after))
                .setPositiveButton("移回主屏后关闭", (d, w) -> finishClose(config, target, true, after)).show();
        dialog.getButton(-3).setTextColor(ui.error);
    }

    private void finishClose(ScreenConfig config, Target target, boolean recall, Runnable after) {
        busy = config.id;
        render();
        async(() -> {
            Target source = target;
            if (recall) {
                int display = target.session().getDisplayId();
                for (AppWindow app : ScreenApps.windows()) {
                    if (app.display() != display) continue;
                    if (source == null || source.session() != target.session()) throw new IllegalStateException("来源屏幕已改变");
                    ScreenApps.move(app, source, null, true);
                    source = pool.namedTarget(config.id);
                }
                var service = DisplayCapability.displayService();
                if (service == null || service.topTaskId(display) > 0 || source == null || source.session() != target.session())
                    throw new IllegalStateException("尚有应用未移回，已保留屏幕");
            }
            pool.closeNamed(config.id, source);
            return true;
        }, done -> {
            busy = null;
            render();
            if (after != null) after.run();
        });
    }

    private void delete(ScreenConfig config) {
        if (!loaded) { ui.toast("正在检查关联任务"); return; }
        if (config.id.equals(SettingSaver.DISPLAY_DEFAULT_ID.get())) {
            ui.toast("请先修改默认运行屏幕");
            ScreenPicker.global(this, this::render);
            return;
        }
        var links = bound(config.id);
        if (!links.isEmpty()) {
            new MaterialAlertDialogBuilder(this).setTitle("请先为关联任务重新选屏")
                    .setItems(links.stream().map(TaskSummary::getTitle).toArray(String[]::new),
                            (d, i) -> load(links.get(i), t -> ScreenPicker.show(this, t, false, this::reloadTasks)))
                    .setNegativeButton("取消", null).show();
            return;
        }
        if (pool.namedTarget(config.id) != null) { ui.toast("请先关闭屏幕再删除"); return; }
        ui.confirm("删除「" + config.name + "」？", "删除后无法恢复此屏幕配置。", "删除", () -> {
            async(() -> {
                pool.deleteConfig(config.id);
                return true;
            }, done -> render());
        });
    }

    private void releaseAll() {
        ui.confirm("释放全部虚拟屏？", getString(R.string.display_release_confirm), "释放全部", () ->
                async(() -> DisplayBootstrap.releaseAll(DisplayCapability.displayService()), result -> {
                    ui.toast(result.released < 0 ? "未能全部释放，请检查托管应用及特权连接" : "已释放 " + result.released + " 块屏幕");
                    render();
                }));
    }
}
