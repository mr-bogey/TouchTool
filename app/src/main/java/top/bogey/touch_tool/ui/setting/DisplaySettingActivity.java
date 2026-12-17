package top.bogey.touch_tool.ui.setting;

import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.ui.blueprint.selecter.select_app.SelectAppDialog;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.databinding.ActivityDisplaySettingBinding;
import top.bogey.touch_tool.service.display.DisplayBootstrap;
import top.bogey.touch_tool.service.display.DisplayCapability;
import top.bogey.touch_tool.service.display.DisplayFlags;
import top.bogey.touch_tool.service.display.DisplayKeepAlivePolicy;
import top.bogey.touch_tool.service.display.DisplayProfile;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.DisplaySessionPool;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.ui.BaseActivity;
import top.bogey.touch_tool.ui.setting.widget.SettingInputDialog;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.ThreadUtil;

// 虚拟屏二级设置：运行位置、建屏参数、flags 预设、屏生命周期、虚拟屏状态、
// 主屏接管（D1）、挂机保活（E1）、预览（F3）、特权通道与诊断集中在这里。
public class DisplaySettingActivity extends BaseActivity {
    // 显示状态兜底轮询，处理 ROM 漏发显示事件。
    private static final long DISPLAY_COUNT_POLL_MS = 2_000;
    // 合并一次插拔带来的连续事件，300ms 内只重算一次
    private static final long DISPLAY_COUNT_COALESCE_MS = 300;

    private ActivityDisplaySettingBinding binding;
    private boolean refreshing;
    private DisplayManager displayManager;
    private String lastDisplayCountText;
    private final Handler displayCountHandler = new Handler(Looper.getMainLooper());
    // 兜底轮询：只在页面可见期间运行
    private final Runnable displayCountPoll = new Runnable() {
        @Override
        public void run() {
            refreshDisplayCount();
            displayCountHandler.postDelayed(this, DISPLAY_COUNT_POLL_MS);
        }
    };
    // 合并刷新入口：显示增删一次会连来多个事件，去抖后再算
    private final Runnable displayCountRefresh = this::refreshDisplayCount;
    // 屏池回调可能来自任务线程/回收线程，统一回主线程
    private final Runnable displayPoolChanged = () ->
            displayCountHandler.post(this::requestDisplayCountRefresh);
    // 增删与尺寸变化都刷新屏状态。
    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {
            requestDisplayCountRefresh();
        }

        @Override
        public void onDisplayRemoved(int displayId) {
            requestDisplayCountRefresh();
        }

        @Override
        public void onDisplayChanged(int displayId) {
            requestDisplayCountRefresh();
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityDisplaySettingBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        binding.toolBar.setNavigationOnClickListener(v -> finish());
        displayManager = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        // 只读状态行不显示导航箭头，也不拦截点击。
        for (var status : java.util.List.of(binding.displayPoolStatus, binding.displayCapabilityStatus,
                binding.displayBuildInfo, binding.displayActualFlags)) {
            status.findViewById(R.id.arrow).setVisibility(View.GONE);
            View row = status.getChildAt(0);
            row.setClickable(false);
            row.setFocusable(false);
        }

        // 全局选择与蓝图共用屏幕列表，支持离线编辑。
        binding.taskDisplayModeSelect.setOnClickListener(v ->
                top.bogey.touch_tool.ui.display.ScreenPicker.global(this, this::refreshStatus));

        binding.displayProfileSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (refreshing || !isChecked) return;
            int index = group.indexOfChild(group.findViewById(checkedId));
            if (index < 0) return;
            if (index == 0) {
                SettingSaver.TASK_DISPLAY_PROFILE.set("");
            } else if (index <= DisplayProfile.PRESETS.length) {
                SettingSaver.TASK_DISPLAY_PROFILE.set(DisplayProfile.preset(index - 1).toJson());
            } else {
                showCustomProfileDialog();
                return;
            }
            Toast.makeText(this, R.string.display_profile_saved, Toast.LENGTH_SHORT).show();
            refreshProfile();
        });

        // A3 屏生命周期
        binding.displayKeepAliveSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (refreshing || !isChecked) return;
            int index = group.indexOfChild(group.findViewById(checkedId));
            if (index < 0) return;
            SettingSaver.TASK_DISPLAY_KEEP_ALIVE_MODE.set(Math.min(index, DisplayKeepAlivePolicy.MODE_KEEP_MINUTES));
            refreshKeepAlive();
        });
        binding.displayKeepAliveMinutes.setOnClickListener(v -> SettingInputDialog.showNumber(
                this, R.string.display_keep_alive_minutes,
                SettingSaver.TASK_DISPLAY_KEEP_ALIVE_MINUTES.get(), 1, 120,
                R.string.display_input_minutes_hint, value -> {
                    SettingSaver.TASK_DISPLAY_KEEP_ALIVE_MINUTES.set(value);
                    refreshKeepAlive();
                }));

        // D1 主屏接管超时与自动挪回
        binding.displayTakeoverTimeout.setOnClickListener(v -> SettingInputDialog.showNumber(
                this, R.string.display_main_takeover_timeout,
                SettingSaver.TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT.get(), 0, 120,
                R.string.display_input_takeover_hint, value -> {
                    SettingSaver.TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT.set(value);
                    refreshTakeover();
                }));
        binding.displayAutoMoveBackSwitch.setOnSwitchClickListener(v -> {
            SettingSaver.TASK_DISPLAY_AUTO_MOVE_BACK.set(binding.displayAutoMoveBackSwitch.isChecked());
            refreshTakeover();
        });
        binding.displayAutoMoveDelay.setOnClickListener(v -> SettingInputDialog.showNumber(
                this, R.string.display_auto_move_delay,
                SettingSaver.TASK_DISPLAY_AUTO_MOVE_DELAY.get(), 0, 10,
                R.string.display_input_seconds_hint, value -> {
                    SettingSaver.TASK_DISPLAY_AUTO_MOVE_DELAY.set(value);
                    refreshTakeover();
                }));
        binding.displaySmallWindowTakeoverSwitch.setOnSwitchClickListener(v -> {
            SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.set(binding.displaySmallWindowTakeoverSwitch.isChecked());
            refreshTakeover();
        });
        binding.displaySmallWindowDelay.setOnClickListener(v -> SettingInputDialog.showNumber(
                this, R.string.display_small_window_delay,
                SettingSaver.TASK_DISPLAY_SMALL_WINDOW_DELAY.get(), 0, 10,
                R.string.display_input_seconds_hint, value -> {
                    SettingSaver.TASK_DISPLAY_SMALL_WINDOW_DELAY.set(value);
                    refreshTakeover();
                }));

        // 预览与点击穿透（F3）
        binding.displayPreviewSwitch.setOnSwitchClickListener(v ->
                SettingSaver.TASK_DISPLAY_PREVIEW.set(binding.displayPreviewSwitch.isChecked()));
        binding.displayPreviewClickThroughSwitch.setOnSwitchClickListener(v ->
                SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.set(
                        binding.displayPreviewClickThroughSwitch.isChecked()));
        // C4 录制（默认关闭，含隐私提示）
        binding.displayRecordSwitch.setOnSwitchClickListener(v ->
                SettingSaver.TASK_DISPLAY_RECORD.set(binding.displayRecordSwitch.isChecked()));

        // A4 flags 预设与恢复默认
        binding.displayFlagsPresetSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (refreshing || !isChecked) return;
            int index = group.indexOfChild(group.findViewById(checkedId));
            if (index < 0) return;
            SettingSaver.TASK_DISPLAY_FLAGS_PRESET.set(DisplayFlags.clampPreset(index));
            refreshFlags();
        });
        binding.displayFlagsReset.setOnClickListener(v -> {
            SettingSaver.TASK_DISPLAY_FLAGS_PRESET.set(DisplayFlags.PRESET_DEFAULT);
            Toast.makeText(this, R.string.display_flags_reset_done, Toast.LENGTH_SHORT).show();
            refreshFlags();
        });

        // E1 挂机保活与电池优化白名单
        binding.displayActivityKeepSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (refreshing || !isChecked) return;
            int index = group.indexOfChild(group.findViewById(checkedId));
            if (index < 0) return;
            SettingSaver.TASK_DISPLAY_ACTIVITY_KEEP.set(index);
            refreshActivityKeep();
        });
        binding.displayActivityKeepInterval.setOnClickListener(v -> SettingInputDialog.showNumber(
                this, R.string.display_activity_keep_interval,
                SettingSaver.TASK_DISPLAY_ACTIVITY_KEEP_INTERVAL.get(), 1, 120,
                R.string.display_input_minutes_hint, value -> {
                    SettingSaver.TASK_DISPLAY_ACTIVITY_KEEP_INTERVAL.set(value);
                    refreshActivityKeep();
                }));
        binding.displayBatteryWhitelist.setOnClickListener(v -> requestBatteryWhitelist());
        // 有多个屏时先选镜像目标，不能默认接入任意任务。
        binding.displayWindowMode.setOnClickListener(v -> showWindowedAppPicker());

        binding.displayRefreshStatus.setOnClickListener(v -> refreshStatus());
        binding.displayReleaseAll.setOnClickListener(v -> releaseAll());
        binding.displayCompatibilityCheck.setOnClickListener(v -> CompatibilityCheckDialog.show(this, this::refreshFlags));
        binding.displayExportLog.setOnClickListener(v -> DisplayDiagnosticsExporter.exportAndShare(this));
        binding.displaySuperUserStatus.setOnClickListener(v ->
                Toast.makeText(this, R.string.display_super_user_switch_hint, Toast.LENGTH_SHORT).show());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        startDisplayCountWatch();
    }

    @Override
    protected void onPause() {
        stopDisplayCountWatch();
        super.onPause();
    }

    // 页面可见期间订阅屏池与系统显示变化，并用 2 秒轮询兜住漏事件
    private void startDisplayCountWatch() {
        if (displayManager != null) {
            try {
                displayManager.registerDisplayListener(displayListener, displayCountHandler);
            } catch (Throwable e) {
                AppLog.e("虚拟屏", "注册显示变化监听失败", e);
            }
        }
        DisplaySessionPool.getInstance().addOnChangedListener(displayPoolChanged);
        displayCountHandler.removeCallbacks(displayCountPoll);
        displayCountHandler.post(displayCountPoll);
    }

    // 页面不可见就全部注销，避免持有 Activity、也不在后台空转
    private void stopDisplayCountWatch() {
        if (displayManager != null) {
            try {
                displayManager.unregisterDisplayListener(displayListener);
            } catch (Throwable ignored) {
            }
        }
        DisplaySessionPool.getInstance().removeOnChangedListener(displayPoolChanged);
        displayCountHandler.removeCallbacksAndMessages(null);
    }

    // 去抖：一次建/拆屏会连来 added/changed 多个事件，300ms 内只刷新一次
    private void requestDisplayCountRefresh() {
        if (isFinishing() || isDestroyed()) return;
        displayCountHandler.removeCallbacks(displayCountRefresh);
        displayCountHandler.postDelayed(displayCountRefresh, DISPLAY_COUNT_COALESCE_MS);
    }

    // 逐屏显示实际参数和控制状态，末尾附系统屏数量。
    private void refreshDisplayCount() {
        if (binding == null || isFinishing() || isDestroyed()) return;
        DisplaySessionPool pool = DisplaySessionPool.getInstance();
        int real = DisplayBootstrap.countTouchToolDisplays();
        StringBuilder lines = new StringBuilder();
        for (DisplaySessionPool.Target target : pool.targets()) {
            DisplaySession session = target.session();
            if (lines.length() > 0) lines.append('\n');
            var screen = top.bogey.touch_tool.service.display.ScreenConfig.find(pool.namedId(session));
            if (screen != null) lines.append(screen.name).append(" · ");
            lines.append(getString(R.string.display_pool_active, session.getDisplayId(), session.getWidth(),
                    session.getHeight(), session.getDensityDpi(), target.controlled()
                            ? getString(R.string.display_pool_controlled) : screen == null
                            ? getString(R.string.display_pool_retained) : "已启动"));
        }
        String text = lines.length() == 0 ? getString(R.string.display_pool_empty) : lines.toString();
        if (real >= 0) text = getString(R.string.display_pool_system_count, text, real);
        if (text.equals(lastDisplayCountText)) return;
        lastDisplayCountText = text;
        binding.displayPoolStatus.setDescription(text);
    }

    private void refreshStatus() {
        if (binding == null) return;
        refreshing = true;
        binding.taskDisplayModeSelect.setDescription(top.bogey.touch_tool.ui.display.ScreenPicker.globalName());
        refreshing = false;
        binding.displayPreviewSwitch.setChecked(SettingSaver.TASK_DISPLAY_PREVIEW.get());
        binding.displayPreviewClickThroughSwitch.setChecked(SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.get());
        binding.displayRecordSwitch.setChecked(SettingSaver.TASK_DISPLAY_RECORD.get());
        binding.displaySuperUserStatus.setDescription(superUserStatus());
        binding.displayCapabilityStatus.setDescription(capabilityStatus());
        refreshProfile();
        refreshKeepAlive();
        refreshDisplayCount();
        refreshTakeover();
        refreshFlags();
        refreshActivityKeep();
        binding.displayBuildInfo.setDescription(buildInfo());
        int alpha = DisplayCapability.isAvailable() ? 1 : 0;
        binding.displayProfileSelect.setAlpha(alpha == 0 ? 0.5f : 1f);
        binding.displayKeepAliveSelect.setAlpha(alpha == 0 ? 0.5f : 1f);
        binding.displayFlagsPresetSelect.setAlpha(alpha == 0 ? 0.5f : 1f);
    }

    private void refreshProfile() {
        DisplayProfile profile = DisplayProfile.fromJson(SettingSaver.TASK_DISPLAY_PROFILE.get());
        int index = 0;
        if (profile.getMode() == DisplayProfile.MODE_PRESET) {
            for (int i = 0; i < DisplayProfile.PRESETS.length; i++) {
                DisplayProfile.Preset preset = DisplayProfile.PRESETS[i];
                if (preset.width == profile.getWidth() && preset.height == profile.getHeight()
                        && preset.densityDpi == profile.getDensityDpi()) {
                    index = i + 1;
                    break;
                }
            }
        } else if (profile.getMode() == DisplayProfile.MODE_CUSTOM) {
            index = DisplayProfile.PRESETS.length + 1;
        }
        refreshing = true;
        binding.displayProfileSelect.checkIndex(index);
        refreshing = false;
    }

    private void refreshKeepAlive() {
        int mode = SettingSaver.TASK_DISPLAY_KEEP_ALIVE_MODE.get();
        refreshing = true;
        binding.displayKeepAliveSelect.checkIndex(Math.max(0, Math.min(2, mode)));
        refreshing = false;
        binding.displayKeepAliveMinutes.setVisibility(mode == DisplayKeepAlivePolicy.MODE_KEEP_MINUTES ? View.VISIBLE : View.GONE);
        binding.displayKeepAliveMinutes.setDescription(
                getString(R.string.display_keep_alive_minutes_value,
                        SettingSaver.TASK_DISPLAY_KEEP_ALIVE_MINUTES.get()));
    }

    // 两个开关独立展开等待时间，收起时不改已保存的数值。
    private void refreshTakeover() {
        boolean away = SettingSaver.TASK_DISPLAY_AUTO_MOVE_BACK.get();
        binding.displayAutoMoveBackSwitch.setChecked(away);
        binding.displayAutoMoveDelay.setVisibility(away ? View.VISIBLE : View.GONE);
        binding.displayAutoMoveDelay.setDescription(getString(R.string.display_small_window_delay_value,
                SettingSaver.TASK_DISPLAY_AUTO_MOVE_DELAY.get()));
        binding.displaySmallWindowDelay.setVisibility(
                SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.get() ? View.VISIBLE : View.GONE);
        int minutes = SettingSaver.TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT.get();
        binding.displayTakeoverTimeout.setDescription(minutes <= 0
                ? getString(R.string.display_main_takeover_timeout_desc)
                : getString(R.string.display_takeover_timeout_minutes, minutes));
        binding.displaySmallWindowTakeoverSwitch.setChecked(
                SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.get());
        binding.displaySmallWindowDelay.setDescription(getString(
                R.string.display_small_window_delay_value,
                SettingSaver.TASK_DISPLAY_SMALL_WINDOW_DELAY.get()));
    }

    private void refreshFlags() {
        refreshing = true;
        binding.displayFlagsPresetSelect.checkIndex(DisplayFlags.clampPreset(
                SettingSaver.TASK_DISPLAY_FLAGS_PRESET.get()));
        refreshing = false;
        int actual = DisplaySession.getLastCreatedFlags();
        if (actual == 0) {
            binding.displayActualFlags.setDescription(getString(R.string.display_actual_flags_none));
        } else {
            String preset = DisplayFlags.presetName(SettingSaver.TASK_DISPLAY_FLAGS_PRESET.get());
            binding.displayActualFlags.setDescription(String.format("0x%08X", actual)
                    + " · " + preset + " · " + DisplaySession.getLastCreatedProfile());
        }
    }

    private void refreshActivityKeep() {
        int mode = SettingSaver.TASK_DISPLAY_ACTIVITY_KEEP.get();
        refreshing = true;
        binding.displayActivityKeepSelect.checkIndex(Math.max(0, Math.min(3, mode)));
        refreshing = false;
        binding.displayActivityKeepInterval.setDescription(getString(
                R.string.display_activity_keep_interval_desc)
                + "（" + SettingSaver.TASK_DISPLAY_ACTIVITY_KEEP_INTERVAL.get() + " 分钟）");
        binding.displayBatteryWhitelist.setDescription(isIgnoringBatteryOptimizations()
                ? getString(R.string.display_battery_whitelist_done)
                : getString(R.string.display_battery_whitelist_desc));
    }

    private boolean isIgnoringBatteryOptimizations() {
        try {
            PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
            return powerManager != null && powerManager.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable e) {
            return false;
        }
    }

    private void requestBatteryWhitelist() {
        if (isIgnoringBatteryOptimizations()) {
            Toast.makeText(this, R.string.display_battery_whitelist_done, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Throwable e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable ignored) {
                Toast.makeText(this, R.string.display_battery_whitelist_failed, Toast.LENGTH_SHORT).show();
            }
        }
    }

    // A6 悬浮窗：把应用投到当前这块虚拟屏，并在悬浮窗里镜像显示（不再另建第二块屏）
    private void showWindowedAppPicker() {
        if (!DisplayCapability.isAvailable()) {
            Toast.makeText(this, unavailableReason(), Toast.LENGTH_SHORT).show();
            return;
        }
        var targets = DisplaySessionPool.getInstance().targets();
        if (targets.size() > 1) {
            top.bogey.touch_tool.ui.custom.float_view.DisplayPreviewFloatView.chooseTarget(this, targets,
                    top.bogey.touch_tool.ui.custom.float_view.DisplayWindowFloatView::showMirror);
            return;
        }
        if (targets.size() == 1 && (targets.get(0).controlled()
                || DisplaySessionPool.getInstance().namedId(targets.get(0).session()) != null)) {
            top.bogey.touch_tool.ui.custom.float_view.DisplayWindowFloatView.showMirror(targets.get(0));
            return;
        }
        pickApp(this, packageName -> {
            top.bogey.touch_tool.ui.custom.float_view.DisplayWindowFloatView.show(packageName);
            Toast.makeText(this, R.string.display_window_started, Toast.LENGTH_SHORT).show();
        });
    }

    // 屏幕管理与实验悬浮窗共用原有的应用搜索和系统应用过滤。
    public static void pickApp(android.content.Context context, java.util.function.Consumer<String> callback) {
        try {
            SelectAppDialog.pickForDisplay(context, callback);
        } catch (Throwable e) {
            Toast.makeText(context, R.string.display_capability_unavailable_generic, Toast.LENGTH_SHORT).show();
        }
    }

    private String superUserStatus() {
        int selected = SettingSaver.PERMISSION_SUPER_USER.get();
        if (selected == 0) return getString(R.string.display_super_user_disabled);
        String mode = selected == 1 ? "Shizuku模式" : "Root模式";
        ISuperUser superUser = SuperUser.getInstance();
        boolean valid = superUser != null && superUser.isValid();
        return mode + " · " + getString(valid ? R.string.display_super_user_connected
                : R.string.display_super_user_disconnected);
    }

    private String capabilityStatus() {
        if (!DisplayCapability.isAvailable()) {
            return getString(R.string.display_capability_unavailable, unavailableReason());
        }
        IDisplayService service = DisplayCapability.displayService();
        String channel = service == null ? "" : "（" + service.getClass().getSimpleName() + "）";
        return getString(R.string.display_capability_available) + channel;
    }

    private String buildInfo() {
        DisplayProfile profile = DisplayProfile.fromJson(SettingSaver.TASK_DISPLAY_PROFILE.get());
        int[] metrics = DisplaySession.mainMetrics();
        return getString(R.string.display_profile) + "：" + profile.label()
                + " · 主屏 " + metrics[0] + "×" + metrics[1] + "@" + metrics[2] + "dpi"
                + " · " + getString(R.string.display_build_info_detail);
    }

    private void releaseAll() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.display_release_all)
                .setMessage(R.string.display_release_confirm)
                .setPositiveButton(R.string.display_release_confirm_ok, (dialog, which) -> doReleaseAll())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void doReleaseAll() {
        IDisplayService service = DisplayCapability.displayService();
        Toast.makeText(this, R.string.display_release_running, Toast.LENGTH_SHORT).show();
        // 释放涉及跨进程 Binder 与真实屏枚举，放后台做，完成后回主线程给可校验的结果
        ThreadUtil.execute(() -> {
            DisplayBootstrap.ReleaseResult result = DisplayBootstrap.releaseAll(service);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (result.released == -2) {
                    Toast.makeText(this, R.string.display_managed_blocked, Toast.LENGTH_LONG).show();
                } else if (!result.channelAvailable) {
                    Toast.makeText(this, getString(R.string.display_release_no_channel_count,
                            Math.max(0, result.remaining)), Toast.LENGTH_LONG).show();
                } else if (result.released < 0) {
                    Toast.makeText(this, R.string.display_release_failed, Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, getString(R.string.display_release_result,
                            result.released, Math.max(0, result.remaining)), Toast.LENGTH_LONG).show();
                }
                refreshStatus();
            });
        });
    }

    private String unavailableReason() {
        int res = DisplayCapability.reasonRes();
        return res == 0 ? getString(R.string.display_capability_unavailable_generic) : getString(res);
    }

    // 自定义建屏参数：统一输入弹窗（24dp 内边距 / 描边输入框 / 应用-取消）
    private void showCustomProfileDialog() {
        DisplayProfile current = DisplayProfile.fromJson(SettingSaver.TASK_DISPLAY_PROFILE.get());
        SettingInputDialog.showCustomProfile(this, current, profile -> {
            SettingSaver.TASK_DISPLAY_PROFILE.set(profile.toJson());
            Toast.makeText(this, R.string.display_custom_applied, Toast.LENGTH_SHORT).show();
            refreshProfile();
        });
    }
}
