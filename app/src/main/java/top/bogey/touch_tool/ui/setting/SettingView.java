package top.bogey.touch_tool.ui.setting;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlarmManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.CompoundButton;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.TooltipCompat;
import androidx.annotation.Nullable;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.navigation.NavController;
import androidx.navigation.Navigation;

import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import com.google.android.material.textview.MaterialTextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.databinding.ItemFilterChipBinding;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.save.llm.LlmConfigSaver;
import top.bogey.touch_tool.bean.save.llm.LlmProfile;
import top.bogey.touch_tool.bean.save.setting.SettingSave;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.DialogLogBinding;
import top.bogey.touch_tool.databinding.PopupSettingMenuBinding;
import top.bogey.touch_tool.databinding.ViewSettingBinding;
import top.bogey.touch_tool.databinding.ViewSettingPermissionBlockBinding;
import top.bogey.touch_tool.databinding.ViewSettingTaskBlockBinding;
import top.bogey.touch_tool.databinding.WidgetSettingSelectButtonHorizontalBinding;
import top.bogey.touch_tool.service.A11yServiceController;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.display.DisplayCapability;
import top.bogey.touch_tool.service.notification.NotificationService;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.service.super_user.root.RootSuperUser;
import top.bogey.touch_tool.service.super_user.shizuku.ShizukuSuperUser;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.BaseActivity;
import top.bogey.touch_tool.ui.blueprint.picker.ColorPickerPreview;
import top.bogey.touch_tool.ui.tool.task_manager.ExportTaskDialog;
import top.bogey.touch_tool.ui.setting.llm.LlmConfigDialog;
import top.bogey.touch_tool.ui.setting.widget.SettingWidgetGroup;
import top.bogey.touch_tool.ui.setting.widget.SettingWidgetSwitch;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.permission.AppListPermissionHelper;
import top.bogey.touch_tool.utils.permission.PermissionCheckResult;
import top.bogey.touch_tool.utils.permission.RequiredPermissionChecker;

public class SettingView extends Fragment {
    // 并行分支上限下拉项对应的实际取值，0 表示不限制；顺序必须与 res/values/string_array.xml
    // 的 task_branch_limit 一致
    private static final int[] BRANCH_LIMITS = {4, 8, 16, 32, 0};
    // 系统「开发者选项」里的两个开关，统一走 settings put system 修改
    private static final String SYSTEM_OPTION_SHOW_TOUCHES = "show_touches";
    private static final String SYSTEM_OPTION_POINTER_LOCATION = "pointer_location";

    private ViewSettingBinding binding;

    // 展开状态只随当前设置页保存，不写入用户设置。
    private static final String STATE_EXPANDED = "setting.expandedGroups";
    private final ArrayList<Integer> expandedGroups = new ArrayList<>();

    // 权限区块随首屏加载，竖屏任务区块在首帧后补齐。
    private ViewSettingPermissionBlockBinding permissionBlock;
    private ViewSettingTaskBlockBinding taskBlock;

    // 权限自检缓存：设置页每次显示都要读，而检测要枚举两遍已安装应用（本机 341 个三方包），
    // 一律放后台算并缓存 30 秒，onCreateView 与 onResume 的重复调用合并成一次
    private static final long PERMISSION_CACHE_MS = 30_000L;
    private static volatile PermissionCheckResult permissionCache;
    private static volatile long permissionCacheAt;
    // 厂商应用列表权限状态变化时立即失效缓存，避免从系统设置授权后 30 秒内仍显示“未授予”
    private static volatile int permissionCacheOemState = -1;
    private boolean permissionChecking;
    // LLM 摘要缓存：只在配置对话框打开/保存后失效，进页面时不必为一行字解一次 Keystore
    private String llmSummary;

    private final MenuProvider menuProvider = new MenuProvider() {

        @Override
        public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
            menuInflater.inflate(R.menu.menu_setting, menu);
        }

        @Override
        public boolean onMenuItemSelected(@NonNull MenuItem menuItem) {
            if (menuItem.getItemId() == R.id.menuMore) {
                showPopupMenu();
                return true;
            }
            return false;
        }
    };

    // 右上角菜单：用卡片弹窗替代系统 PopupMenu，图标与文字对齐、行高统一
    private void showPopupMenu() {
        if (binding == null) return;
        PopupSettingMenuBinding menu = PopupSettingMenuBinding.inflate(getLayoutInflater());

        menu.rowHelpDoc.setOnClickListener(v -> {
            dismissPopup(menu.getRoot());
            AppUtil.gotoUrl(requireContext(), getString(R.string.setting_help_doc_url));
        });
        menu.rowHelpVideo.setOnClickListener(v -> {
            dismissPopup(menu.getRoot());
            AppUtil.gotoUrl(requireContext(), getString(R.string.setting_help_video_url));
        });
        menu.rowAutoCapture.setOnClickListener(v -> {
            dismissPopup(menu.getRoot());
            showAutoCapturePermissionCmd();
        });
        menu.rowRestrictedSettings.setOnClickListener(v -> {
            dismissPopup(menu.getRoot());
            showRestrictedSettingsCmd();
        });
        menu.rowLog.setOnClickListener(v -> {
            dismissPopup(menu.getRoot());
            showLogDialog();
        });

        PopupWindow popup = new PopupWindow(menu.getRoot(),
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setElevation(DisplayUtil.dp2px(requireContext(), 6));
        menu.getRoot().setTag(popup);

        int[] location = new int[2];
        binding.toolBar.getLocationOnScreen(location);
        int y = location[1] + binding.toolBar.getHeight();
        popup.showAtLocation(binding.toolBar, Gravity.TOP | Gravity.END,
                (int) DisplayUtil.dp2px(requireContext(), 8), y);
    }

    private void dismissPopup(View view) {
        if (view == null) return;
        Object tag = view.getTag();
        if (tag instanceof PopupWindow popup) popup.dismiss();
    }

    // 系统辅助开关：初始状态直接读系统设置；读不到就按关闭显示
    private void initDeveloperSettings() {
        binding.showTouchesSwitch.setChecked(isSystemOptionEnabled(SYSTEM_OPTION_SHOW_TOUCHES));
        binding.showTouchesSwitch.setOnSwitchClickListener(v ->
                toggleSystemOption(binding.showTouchesSwitch, SYSTEM_OPTION_SHOW_TOUCHES, R.string.developer_setting_show_touches));

        binding.pointerLocationSwitch.setChecked(isSystemOptionEnabled(SYSTEM_OPTION_POINTER_LOCATION));
        binding.pointerLocationSwitch.setOnSwitchClickListener(v ->
                toggleSystemOption(binding.pointerLocationSwitch, SYSTEM_OPTION_POINTER_LOCATION, R.string.developer_setting_pointer_location));
    }

    private boolean isSystemOptionEnabled(String key) {
        try {
            return Settings.System.getInt(requireContext().getContentResolver(), key, 0) != 0;
        } catch (Throwable e) {
            return false;
        }
    }

    // 一键开关：有 Root/Shizuku 时直接执行 settings 命令，没有就给可复制的 adb 命令
    private void toggleSystemOption(SettingWidgetSwitch widget, String key, int titleRes) {
        boolean enabled = widget.isChecked();
        String command = "settings put system " + key + " " + (enabled ? 1 : 0);

        ISuperUser superUser = SuperUser.getInstance();
        if (superUser == null) {
            showSystemOptionCommand(widget, key, titleRes, command);
            return;
        }
        if (superUser.isValid()) {
            applySystemOption(widget, key, titleRes, enabled, command, superUser);
            return;
        }
        // 首次使用还没初始化超级用户会话，初始化完再执行；初始化一直没有回调时按失败处理
        AtomicBoolean handled = new AtomicBoolean(false);
        binding.getRoot().postDelayed(() -> {
            if (!isAdded() || !handled.compareAndSet(false, true)) return;
            showSystemOptionCommand(widget, key, titleRes, command);
        }, 3000);
        superUser.init(result -> {
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                if (!handled.compareAndSet(false, true)) return;
                if (result) applySystemOption(widget, key, titleRes, enabled, command, superUser);
                else showSystemOptionCommand(widget, key, titleRes, command);
            });
        });
    }

    private void applySystemOption(SettingWidgetSwitch widget, String key, int titleRes, boolean enabled, String command, ISuperUser superUser) {
        CmdResult result = superUser.runCommand(command);
        if (result == null || !result.getResult()) {
            showSystemOptionCommand(widget, key, titleRes, command);
            return;
        }
        boolean actual = enabled;
        try {
            actual = Settings.System.getInt(requireContext().getContentResolver(), key, enabled ? 1 : 0) != 0;
        } catch (Throwable ignored) {
            // 读不到就按命令的目标状态显示
        }
        widget.setChecked(actual);
        Toast.makeText(requireContext(), actual ? R.string.developer_setting_on : R.string.developer_setting_off, Toast.LENGTH_SHORT).show();
    }

    private void showSystemOptionCommand(SettingWidgetSwitch widget, String key, int titleRes, String command) {
        widget.setChecked(isSystemOptionEnabled(key));
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext())
                .setMessage(getString(R.string.developer_setting_need_root) + "\n\n" + command)
                .setPositiveButton(R.string.setting_copy_shell, (dialog, which) -> AppUtil.copyToClipboard(requireContext(), command))
                .setNegativeButton(R.string.close, null);
        if (titleRes != 0) builder.setTitle(titleRes);
        builder.show();
    }

    // 自动开启录屏：授予 PROJECT_MEDIA
    private void showAutoCapturePermissionCmd() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.setting_auto_give_capture_permission)
                .setMessage(R.string.setting_auto_give_capture_permission_des);
        String cmd = String.format("appops set %s PROJECT_MEDIA allow", requireActivity().getPackageName());
        if (SuperUser.getInstance().isValid()) {
            builder.setPositiveButton(R.string.setting_execute_shell, (dialog, which) -> SuperUser.getInstance().runCommand(cmd))
                    .setNegativeButton(R.string.setting_copy_shell, (dialog, which) -> AppUtil.copyToClipboard(requireContext(), cmd))
                    .setNeutralButton(R.string.cancel, null)
                    .show();
        } else {
            builder.setPositiveButton(R.string.setting_copy_shell, (dialog, which) -> AppUtil.copyToClipboard(requireContext(), cmd))
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }
    }

    // 等到系统真正连上再反馈结果，离开设置页面也不会中断写回。
    private void restartAccessibilityService(MainActivity activity, View button) {
        button.setEnabled(false);
        SettingSaver.APP_SERVICE_MANUAL_OFF.set(false);
        SettingSaver.APP_SERVICE.set(true);
        A11yServiceController.restartAsync(activity, success -> activity.runOnUiThread(() -> {
            button.setEnabled(true);
            if (!button.isAttachedToWindow()) return;
            Toast.makeText(activity, success ? R.string.app_setting_reload_success
                    : R.string.app_setting_reload_error, Toast.LENGTH_SHORT).show();
        }));
    }

    // 部分机型禁止侧载应用开启无障碍，需要放开「受限设置」，用 appops 指令授予
    private void showRestrictedSettingsCmd() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.setting_give_restricted_settings)
                .setMessage(R.string.setting_give_restricted_settings_des);
        String cmd = String.format("appops set %s ACCESS_RESTRICTED_SETTINGS allow", requireActivity().getPackageName());
        if (SuperUser.getInstance().isValid()) {
            builder.setPositiveButton(R.string.setting_execute_shell, (dialog, which) -> SuperUser.getInstance().runCommand(cmd))
                    .setNegativeButton(R.string.setting_copy_shell, (dialog, which) -> AppUtil.copyToClipboard(requireContext(), cmd))
                    .setNeutralButton(R.string.cancel, null)
                    .show();
        } else {
            builder.setPositiveButton(R.string.setting_copy_shell, (dialog, which) -> AppUtil.copyToClipboard(requireContext(), cmd))
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        }
    }

    // 旋转时复用 Fragment，主题重建时从实例状态恢复。
    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState == null) return;
        ArrayList<Integer> groups = savedInstanceState.getIntegerArrayList(STATE_EXPANDED);
        if (groups != null) expandedGroups.addAll(groups);
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putIntegerArrayList(STATE_EXPANDED, new ArrayList<>(expandedGroups));
    }

    // 每个组合行独立恢复，兼容首帧后才创建的任务设置。
    private void bindGroup(SettingWidgetGroup group) {
        Integer id = group.getId();
        group.bindExpansion(expandedGroups.contains(id), open -> {
            if (open) expandedGroups.add(id);
            else expandedGroups.remove(id);
        });
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        getParentFragmentManager().beginTransaction().detach(this).commitAllowingStateLoss();
        getParentFragmentManager().beginTransaction().attach(this).commitAllowingStateLoss();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        // 视图销毁时丢掉惰性区块的绑定：旋转/重建后会走一遍全新的 onCreateView
        permissionBlock = null;
        taskBlock = null;
    }

    @Override
    public void onResume() {
        // 从系统设置返回后同步文件访问权限开关
        if (permissionBlock != null) permissionBlock.fileAccessSwitch.setChecked(top.bogey.touch_tool.utils.AppUtil.hasAllFilesAccess());
        super.onResume();
        // 从系统设置返回后刷新服务状态、角标权限与忽略电量
        if (binding == null || !isAdded()) return;
        MainAccessibilityService serv = MainApplication.getInstance().getService();
        binding.enableHero.setChecked(serv != null && serv.isEnabled());
        refreshHeroCorner((MainActivity) requireActivity());
        refreshIgnoreBattery();
        refreshPermissionCheck();
        updateDisplaySettingSummary();
        // 系统开发者选项可能在系统设置里被改过，回来同步开关
        binding.showTouchesSwitch.setChecked(isSystemOptionEnabled(SYSTEM_OPTION_SHOW_TOUCHES));
        binding.pointerLocationSwitch.setChecked(isSystemOptionEnabled(SYSTEM_OPTION_POINTER_LOCATION));
    }

    @SuppressLint("SetTextI18n")
    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        MainActivity activity = (MainActivity) requireActivity();

        binding = ViewSettingBinding.inflate(inflater, container, false);

        binding.toolBar.addMenuProvider(menuProvider, getViewLifecycleOwner());

        // 功能启用：点击整块切换服务开关
        binding.enableHero.setOnClickListener(v -> {
            MainAccessibilityService service = MainApplication.getInstance().getService();
            boolean enable = false;
            if (!binding.enableHero.isChecked()) {
                // 用户要开：清除「主动关闭」标记，系统无障碍连上后会自动补开总开关
                SettingSaver.APP_SERVICE_MANUAL_OFF.set(false);
                if (service != null && service.isConnected()) {
                    enable = true;
                    service.setEnabled(true);
                } else {
                    // 无障碍未开启时只做引导，不写入总开关
                    if (SettingSaver.SHOW_APP_SERVICE_ENABLE_TIPS.get()) {
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    } else {
                        AppUtil.showDialog(activity, getString(R.string.app_setting_enable_tips, getString(R.string.app_name)), result -> {
                            if (result) {
                                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                            }
                        });
                        SettingSaver.SHOW_APP_SERVICE_ENABLE_TIPS.set(true);
                    }
                }
            } else {
                if (service != null) {
                    service.setEnabled(false);
                }
                // 用户主动关总开关：记下标记，系统无障碍重连时不再自动开启
                SettingSaver.APP_SERVICE_MANUAL_OFF.set(true);
            }
            binding.enableHero.setChecked(enable);
            SettingSaver.APP_SERVICE.set(enable);
            A11yServiceController.syncBackgroundCheck(activity);
        });

        // 重绑通常晚于页面恢复，主卡跟随服务的真实状态刷新。
        MainAccessibilityService.connected.observe(getViewLifecycleOwner(), connected -> {
            if (!connected) binding.enableHero.setChecked(false);
            PermissionCheckResult cached = permissionCache;
            if (cached != null) applyPermissionResult(cached);
        });
        MainAccessibilityService.enabled.observe(getViewLifecycleOwner(), enabled -> {
            MainAccessibilityService service = MainApplication.getInstance().getService();
            binding.enableHero.setChecked(service != null && service.isEnabled());
        });
        refreshHeroCorner(activity);

        // 应用设置：后台运行与数据管理
        // 前台服务
        binding.forgeServiceSwitch.setOnSwitchClickListener(v -> SettingSaver.APP_KEEP_ALIVE_SERVICE.set(activity, binding.forgeServiceSwitch.isChecked()));
        binding.forgeServiceSwitch.setChecked(SettingSaver.APP_KEEP_ALIVE_SERVICE.get());

        // 忽略电量限制：已忽略则去应用详情，否则去授权页
        binding.ignoreBatterySetting.setOnClickListener(v -> {
            if (AppUtil.isIgnoredBattery(activity)) {
                AppUtil.gotoAppDetailView(activity);
            } else {
                AppUtil.gotoIgnoreBattery(activity);
            }
        });
        refreshIgnoreBattery();

        // 自动重启无障碍：同步后台检查，关闭时撤销系统任务
        bindGroupSwitch(binding.autoRestartSwitch, SettingSaver.APP_AUTO_RESTART_SERVICE, () -> {
            refreshStartupSummary();
            A11yServiceController.syncBackgroundCheck(activity);
            if (binding.autoRestartSwitch.isChecked()) {
                AppUtil.scheduleAccessibilityRestart(activity);
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.app_setting_auto_reload)
                        .setMessage(R.string.app_setting_auto_reload_desc)
                        .setPositiveButton(R.string.close, null)
                        .show();
            }
        });

        // 开机自启
        bindGroupSwitch(binding.autoStartSwitch, SettingSaver.APP_AUTO_START, () -> {
            refreshStartupSummary();
            if (binding.autoStartSwitch.isChecked()) {
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.app_setting_auto_start)
                        .setMessage(R.string.app_setting_auto_start_desc)
                        .setPositiveButton(R.string.close, null)
                        .show();
            }
        });

        bindGroup(binding.startupGroup);
        refreshStartupSummary();

        // 自动备份
        binding.autoBackupSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                View view = group.findViewById(checkedId);
                int index = group.indexOfChild(view);
                SettingSaver.TASK_AUTO_BACKUP.set(index);
                MainAccessibilityService service = MainApplication.getInstance().getService();
                if (service != null && service.isEnabled()) {
                    service.addAlarm();
                }
            }
        });
        binding.autoBackupSelect.checkIndex(SettingSaver.TASK_AUTO_BACKUP.get());
        binding.autoBackupSelect.setOnCornerClickListener(v -> {
            ExportTaskDialog.autoBackup(activity);
            Toast.makeText(activity, R.string.app_setting_auto_backup_tips, Toast.LENGTH_SHORT).show();
        });

        // 清理缓存
        binding.cleanCacheButton.setOnClickListener(v -> {
            String[] dirs = new String[]{AppUtil.LOG_DIR_NAME, AppUtil.TASK_DIR_NAME, AppUtil.DOCUMENT_DIR_NAME};
            String[] dirNames = getResources().getStringArray(R.array.cache_dir_name);
            // 多选列表的条目与勾选状态必须等长，长度对不上时按较短的来并记一条日志，避免越界
            int count = Math.min(dirs.length, dirNames.length);
            if (dirs.length != dirNames.length) {
                AppLog.e("设置", "清理缓存目录名数量不匹配：目录 " + dirs.length + " 个，名称 " + dirNames.length + " 个");
            }

            File[] files = new File[count];
            boolean[] isChecked = new boolean[count];
            String[] names = new String[count];
            for (int i = 0; i < count; i++) {
                File file = new File(activity.getCacheDir(), dirs[i]);
                files[i] = file;
                isChecked[i] = file.exists();
                names[i] = dirNames[i] + " (" + AppUtil.getFileSizeString(file) + ")";
            }
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.app_setting_clean_cache)
                    .setPositiveButton(R.string.enter, (dialog, which) -> {
                        boolean flag = true;
                        for (int i = 0; i < isChecked.length; i++) {
                            boolean checked = isChecked[i];
                            if (checked) {
                                AppUtil.deleteFile(files[i]);
                            } else {
                                flag = false;
                            }
                        }
                        if (flag) AppUtil.deleteFile(activity.getCacheDir());
                        refreshCacheSizeAsync();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .setMultiChoiceItems(names, isChecked, (dialog, which, checked) -> isChecked[which] = checked)
                    .show();
        });
        refreshCacheSizeAsync();

        // 版本号显示在应用设置标题右侧：点击查看应用内日志；长按查看线程运行态，排「任务卡住 / 分支没跑」用
        PackageManager packageManager = activity.getPackageManager();
        try {
            PackageInfo packageInfo = packageManager.getPackageInfo(activity.getPackageName(), 0);
            binding.versionText.setText(packageInfo.versionName + "(" + packageInfo.versionCode + ")");
        } catch (Exception e) {
            AppLog.e(e);
        }
        binding.versionText.setOnClickListener(v -> showLogDialog());
        binding.versionText.setOnLongClickListener(v -> {
            showThreadStateDialog();
            return true;
        });

        // 蓝图设置：卡片显示与编辑体验
        // 卡片默认展开状态
        binding.cardTypeSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                View view = group.findViewById(checkedId);
                int index = group.indexOfChild(view);
                SettingSaver.BLUEPRINT_CARD_EXPAND_STATE.set(index);
            }
        });
        binding.cardTypeSelect.checkIndex(SettingSaver.BLUEPRINT_CARD_EXPAND_STATE.get());

        // 卡片整理时的间隔
        binding.arrangeCardOffset.setSliderOnChangeListener((slider, value, fromUser) -> SettingSaver.BLUEPRINT_CARD_ARRANGE_PADDING.set((int) value));
        binding.arrangeCardOffset.setValue(SettingSaver.BLUEPRINT_CARD_ARRANGE_PADDING.get());

        // 小窗优化
        binding.supportFreeFormSwitch.setOnSwitchClickListener(v -> SettingSaver.FREE_FORM_OPTIMIZE.set(binding.supportFreeFormSwitch.isChecked()));
        binding.supportFreeFormSwitch.setChecked(SettingSaver.FREE_FORM_OPTIMIZE.get());

        // 偏好设置：主题与后台显示
        // 暗色模式
        binding.themeSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                View view = group.findViewById(checkedId);
                int index = group.indexOfChild(view);
                SettingSaver.NIGHT_MODE.set(index);
            }
        });
        binding.themeSelect.checkIndex(SettingSaver.NIGHT_MODE.get());

        // 动态颜色
        binding.dynamicColorSwitch.setOnSwitchClickListener(v -> SettingSaver.DYNAMIC_COLOR.set(activity, binding.dynamicColorSwitch.isChecked()));
        binding.dynamicColorSwitch.setOnClickListener(v -> ColorPickerPreview.showPicker(result -> SettingSaver.DYNAMIC_COLOR_OPTIONS.set(activity, result.getColor()), SettingSaver.DYNAMIC_COLOR_OPTIONS.get()));
        binding.dynamicColorSwitch.setChecked(SettingSaver.DYNAMIC_COLOR.get());

        // 隐藏后台
        binding.hideBackSwitch.setOnSwitchClickListener(v -> SettingSaver.APP_HIDE_ACTIVITY_BACKGROUND.set(activity, binding.hideBackSwitch.isChecked()));
        binding.hideBackSwitch.setChecked(SettingSaver.APP_HIDE_ACTIVITY_BACKGROUND.get());

        // 系统辅助：开发者选项里的点按反馈与指针位置
        initDeveloperSettings();

        // 权限设置紧挨着功能启用，晚一步补上会把下方内容整体下推；任务设置按屏幕方向决定是否首帧构建
        binding.permissionBlockStub.setOnInflateListener((stub, inflated) -> {
            permissionBlock = ViewSettingPermissionBlockBinding.bind(inflated);
            bindPermissionBlock(activity);
        });
        binding.taskBlockStub.setOnInflateListener((stub, inflated) -> {
            taskBlock = ViewSettingTaskBlockBinding.bind(inflated);
            bindTaskBlock();
        });
        inflateFirstFrameBlocks();
        scheduleDeferredBlocks();
        return binding.getRoot();
    }

    // 两项自检共用一行，保留各自的说明与点击入口。
    private void bindPermissionBlock(@NonNull MainActivity activity) {
        if (permissionBlock == null) return;
        TooltipCompat.setTooltipText(permissionBlock.permissionCheckSetting, getString(R.string.permission_check_desc));
        TooltipCompat.setTooltipText(permissionBlock.compatibilityCheckSetting, getString(R.string.compatibility_check_desc));
        permissionBlock.permissionCheckSetting.setOnClickListener(v -> PermissionCheckDialog.show(activity));
        permissionBlock.compatibilityCheckSetting.setOnClickListener(v -> CompatibilityCheckDialog.show(activity));
        permissionBlock.appListPermissionSetting.setOnClickListener(v -> showAppListPermission(activity));
        refreshPermissionCheck();

        // 超级用户
        permissionBlock.superUserSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                View view = group.findViewById(checkedId);
                int index = group.indexOfChild(view);
                SettingSaver.PERMISSION_SUPER_USER.set(index);

                // 尝试超级用户
                ISuperUser instance = SuperUser.getInstance();
                if (instance != null) {
                    instance.init(result -> {
                        // 快速切换时，旧通道的失败回调不能重置后来选中的模式。
                        if (SettingSaver.PERMISSION_SUPER_USER.get() != index || SuperUser.getInstance() != instance) return;
                        if (!result) {
                            SettingSaver.PERMISSION_SUPER_USER.set(0);
                            permissionBlock.superUserSelect.checkIndex(0);

                            if (instance instanceof ShizukuSuperUser) Toast.makeText(activity, R.string.permission_setting_super_user_no_shizuku, Toast.LENGTH_SHORT).show();
                            else if (instance instanceof RootSuperUser) Toast.makeText(activity, R.string.permission_setting_super_user_no_root, Toast.LENGTH_SHORT).show();
                        }
                    });
                }
                refreshNotificationCmd();
                refreshHeroCorner(activity);
            }
        });
        permissionBlock.superUserSelect.checkIndex(SettingSaver.PERMISSION_SUPER_USER.get());

        // 通知来源和隐私授权共用展开区，先回显选项再监听，避免重建时触发授权。
        bindGroup(permissionBlock.notificationGroup);
        var sources = permissionBlock.notificationTypeSelect;
        sources.setSaveFromParentEnabled(false);
        for (String option : getResources().getStringArray(R.array.notification_source_type)) {
            var button = WidgetSettingSelectButtonHorizontalBinding.inflate(getLayoutInflater(), sources, false).getRoot();
            button.setText(option);
            button.setId(View.generateViewId());
            sources.addView(button);
        }
        sources.check(sources.getChildAt(SettingSaver.PERMISSION_NOTIFICATION.get() == 1 ? 1 : 0).getId());
        sources.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                View view = group.findViewById(checkedId);
                int index = group.indexOfChild(view);
                if (index == 0) {
                    SettingSaver.PERMISSION_NOTIFICATION.set(0);
                    activity.stopService(new Intent(activity, NotificationService.class));
                } else {
                    if (NotificationService.isEnabled()) {
                        SettingSaver.PERMISSION_NOTIFICATION.set(1);
                    } else {
                        NotificationService.requestConnect(activity);
                        SettingSaver.PERMISSION_NOTIFICATION.set(0);
                        group.check(group.getChildAt(0).getId());
                    }
                }
                refreshNotificationCmd();
            }
        });

        permissionBlock.notificationTypeCmd.setOnClickListener(v -> {
            MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.permission_setting_notification_type_sensitive_dialog_title)
                    .setMessage(R.string.permission_setting_notification_type_sensitive_dialog_message);
            String cmd = String.format("appops set %s RECEIVE_SENSITIVE_NOTIFICATIONS allow", requireActivity().getPackageName());
            if (SuperUser.getInstance().isValid()) {
                builder.setPositiveButton(R.string.setting_execute_shell, (dialog, which) -> SuperUser.getInstance().runCommand(cmd))
                        .setNegativeButton(R.string.setting_copy_shell, (dialog, which) -> AppUtil.copyToClipboard(requireContext(), cmd))
                        .setNeutralButton(R.string.cancel, null)
                        .show();
            } else {
                builder.setPositiveButton(R.string.setting_copy_shell, (dialog, which) -> AppUtil.copyToClipboard(requireContext(), cmd))
                        .setNegativeButton(R.string.cancel, null)
                        .show();
            }
        });
        refreshNotificationCmd();

        // 精确定时
        AlarmManager alarmManager = (AlarmManager) activity.getSystemService(Context.ALARM_SERVICE);
        permissionBlock.alarmSwitch.setOnSwitchClickListener(v -> {
            if (permissionBlock.alarmSwitch.isChecked()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (alarmManager.canScheduleExactAlarms()) {
                        SettingSaver.PERMISSION_EXACT_ALARM.set(true);
                    } else {
                        // 带包名直达本应用的「闹钟和提醒」开关页；不带包名只会落在应用列表
                        Intent intent = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + activity.getPackageName()));
                        startActivity(intent);
                        permissionBlock.alarmSwitch.setChecked(false);
                    }
                } else {
                    permissionBlock.alarmSwitch.setChecked(true);
                }
            } else {
                SettingSaver.PERMISSION_EXACT_ALARM.set(false);
            }
            if (permissionBlock.alarmSwitch.isChecked()) {
                MainAccessibilityService service = MainApplication.getInstance().getService();
                if (service != null && service.isEnabled()) {
                    service.resetAllAlarm();
                }
            }
        });
        permissionBlock.alarmSwitch.setChecked(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && alarmManager.canScheduleExactAlarms() && SettingSaver.PERMISSION_EXACT_ALARM.get());
        permissionBlock.alarmSwitch.setVisibility(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? View.VISIBLE : View.GONE);

        // 蓝牙监听
        permissionBlock.bluetoothSwitch.setOnSwitchClickListener(v -> {
            if (permissionBlock.bluetoothSwitch.isChecked()) {
                permissionBlock.bluetoothSwitch.setChecked(false);
                activity.launcherBluetooth((code, data) -> {
                    boolean enable = code == Activity.RESULT_OK;
                    SettingSaver.PERMISSION_BLUETOOTH.set(enable);
                    permissionBlock.bluetoothSwitch.setChecked(enable);
                });
            } else {
                SettingSaver.PERMISSION_BLUETOOTH.set(false);
            }
        });
        permissionBlock.bluetoothSwitch.setChecked(SettingSaver.PERMISSION_BLUETOOTH.get());

        // 定位
        // 文件访问权限开关：仅反映系统授权状态，应用无法自行撤销或授予，点击统一跳系统页
        permissionBlock.fileAccessSwitch.setChecked(AppUtil.hasAllFilesAccess());
        permissionBlock.fileAccessSwitch.setOnSwitchClickListener(v -> {
            permissionBlock.fileAccessSwitch.setChecked(AppUtil.hasAllFilesAccess());
            AppUtil.requestAllFilesAccess(requireContext());
        });
        permissionBlock.locationSwitch.setOnSwitchClickListener(v -> {
            if (permissionBlock.locationSwitch.isChecked()) {
                permissionBlock.locationSwitch.setChecked(false);
                activity.launcherFineLocation((code, data) -> {
                    boolean enable = code == Activity.RESULT_OK;
                    enable &= activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
                    SettingSaver.PERMISSION_LOCATION.set(enable);
                    permissionBlock.locationSwitch.setChecked(enable);
                    if (enable) {
                        TaskInfoSummary.getInstance().setWifiInfo(AppUtil.getWifiInfo(activity));
                    }
                });
            } else {
                SettingSaver.PERMISSION_LOCATION.set(false);
            }
        });
        permissionBlock.locationSwitch.setChecked(SettingSaver.PERMISSION_LOCATION.get());
    }

    // 整行点击仍转给开关，写值只监听选中状态，拖动和点击都只提交一次。
    private void bindGroupSwitch(SettingWidgetSwitch row, SettingSave<Boolean> setting, Runnable onChange) {
        row.setChecked(setting.get());
        row.setOnSwitchClickListener(null);
        CompoundButton button = row.findViewById(R.id.switchButton);
        button.setOnCheckedChangeListener((view, checked) -> {
            setting.set(checked);
            onChange.run();
        });
    }

    // 摘要只读取现有开关，收起、展开都不回写业务设置。
    private void refreshStartupSummary() {
        List<String> active = new ArrayList<>();
        if (binding.autoRestartSwitch.isChecked()) active.add(getString(R.string.app_setting_auto_reload));
        if (binding.autoStartSwitch.isChecked()) active.add(getString(R.string.app_setting_auto_start));
        setSwitchSummary(binding.startupGroup, active, 2);
    }

    // 展开后改为显示已启用数量，避免重复列出子项名称。
    private void setSwitchSummary(SettingWidgetGroup group, List<String> active, int total) {
        String summary = active.isEmpty() ? getString(R.string.setting_group_disabled)
                : active.size() == total ? getString(R.string.setting_group_all_enabled)
                : TextUtils.join("、", active);
        group.setSummary(summary, getString(R.string.setting_group_count, active.size(), total));
    }

    // 三种运行反馈可任意组合。
    private void refreshFeedbackSummary() {
        List<String> active = new ArrayList<>();
        if (taskBlock.taskTipsSwitch.isChecked()) active.add(getString(R.string.task_setting_start_tips));
        if (taskBlock.showTouchSwitch.isChecked()) active.add(getString(R.string.task_setting_show_touch));
        if (taskBlock.showTargetAreaSwitch.isChecked()) active.add(getString(R.string.task_setting_show_target_area));
        setSwitchSummary(taskBlock.feedbackGroup, active, 3);
    }

    // 详细日志和启动时清空相互独立，始终同时说明两种策略。
    private void refreshLogSummary() {
        String summary = getString(R.string.setting_log_summary,
                getString(taskBlock.detailLogSwitch.isChecked() ? R.string.setting_log_record_on : R.string.setting_log_record_off),
                getString(taskBlock.resetLogSwitch.isChecked() ? R.string.setting_log_reset : R.string.setting_log_keep));
        taskBlock.logGroup.setSummary(summary, summary);
    }

    // 初始化任务区块，并在各自开关变更后刷新组合行。
    private void bindTaskBlock() {
        if (taskBlock == null) return;
        // 手动执行悬浮窗设置
        taskBlock.manualPlaySetting.setOnClickListener(v -> MainActivity.openSettingPlayView());

        bindGroupSwitch(taskBlock.taskTipsSwitch, SettingSaver.TASK_RUNNING_TIPS, this::refreshFeedbackSummary);
        bindGroupSwitch(taskBlock.showTouchSwitch, SettingSaver.TASK_GESTURE_TRACE, this::refreshFeedbackSummary);
        bindGroupSwitch(taskBlock.showTargetAreaSwitch, SettingSaver.TASK_TARGET_MARK, this::refreshFeedbackSummary);
        bindGroup(taskBlock.feedbackGroup);
        refreshFeedbackSummary();

        bindGroupSwitch(taskBlock.detailLogSwitch, SettingSaver.TASK_DETAIL_LOG, this::refreshLogSummary);
        bindGroupSwitch(taskBlock.resetLogSwitch, SettingSaver.TASK_RESET_DETAIL_LOG, this::refreshLogSummary);
        bindGroup(taskBlock.logGroup);
        refreshLogSummary();

        // 并行分支上限
        taskBlock.branchLimitSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            int index = group.indexOfChild(group.findViewById(checkedId));
            if (index >= 0 && index < BRANCH_LIMITS.length) SettingSaver.TASK_BRANCH_LIMIT.set(BRANCH_LIMITS[index]);
        });
        taskBlock.branchLimitSelect.checkIndex(branchLimitIndex(SettingSaver.TASK_BRANCH_LIMIT.get()));

        // 虚拟屏二级页：运行位置、特权通道、预览与建屏信息集中管理
        taskBlock.displaySettingEntry.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), top.bogey.touch_tool.ui.display.ScreenActivity.class)));
        updateDisplaySettingSummary();

        taskBlock.gesturePacingSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            int index = group.indexOfChild(group.findViewById(checkedId));
            SettingSaver.TASK_GESTURE_PACING.set(index);
        });
        taskBlock.gesturePacingSelect.checkIndex(SettingSaver.TASK_GESTURE_PACING.get());

        // 音量键退出
        taskBlock.volumeButtonExitSwitch.setOnSwitchClickListener(v -> SettingSaver.TASK_VOLUME_KEY_STOP.set(taskBlock.volumeButtonExitSwitch.isChecked()));
        taskBlock.volumeButtonExitSwitch.setChecked(SettingSaver.TASK_VOLUME_KEY_STOP.get());

        // LLM 配置：一个入口管理服务商预设、Key、测试连接与多套配置
        taskBlock.llmConfigSetting.setOnClickListener(v -> {
            // 打开配置页就先作废摘要，保存后回调里重新算一遍
            llmSummary = null;
            LlmConfigDialog.show(requireContext(), this::updateLlmSummary);
        });
        updateLlmSummary();
    }

    // 版本号弹窗：查看应用内日志，纯文本展示时间、分类、标签与内容，可按分类筛选
    private void showLogDialog() {
        List<AppLog.Entry> logs = AppLog.getLogs();

        DialogLogBinding dialogBinding = DialogLogBinding.inflate(getLayoutInflater());
        // 界面事件日志量大，默认关闭，这里可按需开启
        dialogBinding.eventLogSwitch.setChecked(SettingSaver.APP_LOG_EVENT.get());
        dialogBinding.eventLogSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> SettingSaver.APP_LOG_EVENT.set(isChecked));
        LogAdapter adapter = new LogAdapter();
        adapter.setLogs(logs);
        dialogBinding.recyclerView.setAdapter(adapter);
        refreshLogEmpty(dialogBinding, adapter);

        // 分类筛选：全部加日志里出现过的分类，单选
        List<String> categories = new ArrayList<>();
        categories.add(null);
        for (AppLog.Entry log : logs) {
            if (!categories.contains(log.category())) categories.add(log.category());
        }
        for (String category : categories) {
            Chip chip = ItemFilterChipBinding.inflate(LayoutInflater.from(requireContext()), dialogBinding.categoryGroup, false).getRoot();
            chip.setText(category == null ? getString(R.string.app_setting_log_filter_all) : category);
            chip.setChecked(category == null);
            chip.setOnClickListener(v -> {
                adapter.setCategoryFilter(category);
                refreshLogEmpty(dialogBinding, adapter);
            });
            dialogBinding.categoryGroup.addView(chip);
        }

        AlertDialog dialog = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.app_setting_log_title) + " " + getString(R.string.setting_value_current, logs.size()))
                .setView(dialogBinding.getRoot())
                .setNeutralButton(R.string.app_setting_clean_cache_button_text, (dialog1, which) -> AppLog.clear())
                .setNegativeButton(R.string.app_setting_log_export, (dialog1, which) -> exportLogs())
                .setPositiveButton(R.string.close, null)
                .create();
        // 宽高按屏幕比例定尺：宽度定死内容才会按固定宽度测量，否则卡片按文字宽度收缩、撑不满整宽；
        // 高度取屏幕可用高度的七成，列表撑满剩余部分，只有数条时不至于把窗口撑到全屏。
        // 要在 show 之前设好，窗口首次布局就是目标尺寸；放到 show 之后再改会先按内容排一次、再跳到目标尺寸
        Window window = dialog.getWindow();
        if (window != null) {
            Rect area = DisplayUtil.getScreenArea(requireContext());
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = Math.round(area.width() * 0.9f);
            params.height = Math.round(area.height() * 0.7f);
            window.setAttributes(params);
        }
        dialog.setOnShowListener(d -> fillLogDialogHeight(dialog));
        dialog.show();
    }

    // 线程状态弹窗：线程池活跃/排队/拒绝/排队等待，异步句柄与锁的登记情况
    private void showThreadStateDialog() {
        if (!isAdded()) return;
        MaterialTextView textView = new MaterialTextView(requireContext());
        textView.setText(ThreadUtil.debugSnapshot());
        textView.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        textView.setTypeface(Typeface.MONOSPACE);
        int padding = (int) DisplayUtil.dp2px(requireContext(), 16);
        textView.setPadding(padding, padding, padding, padding);

        ScrollView scrollView = new ScrollView(requireContext());
        scrollView.addView(textView, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.app_setting_thread_state_title)
                .setView(scrollView)
                .setNeutralButton(R.string.app_setting_thread_state_refresh, (dialog, which) -> showThreadStateDialog())
                .setNegativeButton(R.string.app_setting_stress_task_title, (dialog, which) -> showStressTaskDialog())
                .setPositiveButton(R.string.close, null)
                .show();
    }

    // 生成一张包含 N 张卡的压力任务，用于测量蓝图加载与执行耗时（Step 0 打点用）
    private void showStressTaskDialog() {
        if (!isAdded()) return;
        top.bogey.touch_tool.ui.setting.widget.SettingInputDialog.showNumber(
                requireContext(), R.string.app_setting_stress_task_title, 300, 100, 2000,
                R.string.stress_task_count_hint, this::generateStressTask);
    }

    // 生成一张「手动开始 → N 张延迟(0ms)」串行链任务：既能测加载（几百张卡物化），
    // 又能测执行（delay=0 不 sleep，纯测执行引擎调度开销）。卡片用真实类实例生成，
    // 不手写 JSON，符合任务代码（TaskCode）的针脚顺序/类型约束。
    private void generateStressTask(int count) {
        Task task = new Task();
        task.setTitle("压测-" + count);

        // 执行链起点：手动开始动作
        ManualStartAction start = new ManualStartAction();
        start.setPos(0, 0);
        task.addAction(start);

        // N 张延迟动作，delay=0，串成一条执行链
        Pin prevOut = start.getExecutePin();
        int cols = 20;
        for (int i = 0; i < count; i++) {
            DelayAction action = new DelayAction();
            action.getDelay().setValue(new PinValueArea(0, 0));
            action.setPos((i % cols + 1) * 6, (i / cols) * 4);
            task.addAction(action);
            action.getInPin().mutualAddLink(task, prevOut);
            prevOut = action.getOutPin();
        }

        task.save();
        Toast.makeText(requireContext(), getString(R.string.app_setting_stress_task_done, count), Toast.LENGTH_SHORT).show();
    }

    // 导出应用内日志为 txt，走系统文件选择器保存
    private void exportLogs() {
        StringBuilder builder = new StringBuilder();
        for (AppLog.Entry entry : AppLog.getLogs()) {
            builder.append(entry.time()).append(" [").append(entry.category()).append("] ")
                    .append(entry.tag()).append(": ").append(entry.message()).append('\n');
        }
        String fileName = "log_" + System.currentTimeMillis() + ".txt";
        top.bogey.touch_tool.utils.AppUtil.exportFile((top.bogey.touch_tool.ui.BaseActivity) requireActivity(),
                fileName, builder.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    // 当前上限值对应的下拉项下标，找不到时回到「不限制」
    private int branchLimitIndex(int limit) {
        for (int i = 0; i < BRANCH_LIMITS.length; i++) {
            if (BRANCH_LIMITS[i] == limit) return i;
        }
        return BRANCH_LIMITS.length - 1;
    }

    // 日志只有几条时按钮会跟着内容上移，把自定义视图补到标题与按钮之外的剩余高度，按钮始终贴底
    private void fillLogDialogHeight(AlertDialog dialog) {
        View panel = dialog.findViewById(androidx.appcompat.R.id.parentPanel);
        View custom = dialog.findViewById(androidx.appcompat.R.id.custom);
        if (!(panel instanceof ViewGroup) || custom == null) return;
        ViewGroup group = (ViewGroup) panel;
        ViewGroup.LayoutParams panelParams = group.getLayoutParams();
        panelParams.height = ViewGroup.LayoutParams.MATCH_PARENT;
        group.setLayoutParams(panelParams);
        // 先让标题与按钮按新高度排一遍，再量它们占掉的高度；窗口还没按目标高度排好时留着监听等下一次布局
        int[] attempts = {0};
        group.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom, int oldLeft, int oldTop, int oldRight, int oldBottom) {
                int used = 0;
                for (int i = 0; i < group.getChildCount(); i++) {
                    View child = group.getChildAt(i);
                    if (child == custom.getParent() || child.getVisibility() == View.GONE) continue;
                    used += child.getHeight();
                    ViewGroup.LayoutParams childParams = child.getLayoutParams();
                    if (childParams instanceof ViewGroup.MarginLayoutParams) {
                        ViewGroup.MarginLayoutParams marginParams = (ViewGroup.MarginLayoutParams) childParams;
                        used += marginParams.topMargin + marginParams.bottomMargin;
                    }
                }
                int height = group.getHeight() - used;
                if (height <= 0 && attempts[0]++ < 3) return;
                group.removeOnLayoutChangeListener(this);
                if (height <= 0) return;
                ViewGroup.LayoutParams customParams = custom.getLayoutParams();
                customParams.height = height;
                custom.setLayoutParams(customParams);
            }
        });
    }

    // 筛选后没有条目时显示空态
    private void refreshLogEmpty(DialogLogBinding binding, LogAdapter adapter) {
        binding.emptyText.setVisibility(adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
    }

    private void refreshNotificationCmd() {
        if (permissionBlock == null) return;
        int notificationType = SettingSaver.PERMISSION_NOTIFICATION.get();
        String[] options = getResources().getStringArray(R.array.notification_source_type);
        permissionBlock.notificationGroup.setSummary(options[notificationType == 1 ? 1 : 0],
                getString(R.string.permission_setting_notification_type_desc));
        boolean version = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM;
        permissionBlock.notificationTypeCmd.setVisibility(notificationType == 1 && version ? View.VISIBLE : View.GONE);
    }

    // 有写安全设置权限时角标是重启图标，没有时是写入权限的图标，两者同一套淡底配色
    private void refreshHeroCorner(MainActivity activity) {
        boolean granted = activity.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            binding.enableHero.setCornerIcon(R.drawable.icon_refresh, getString(R.string.app_setting_reload_button_text));
            binding.enableHero.setOnCornerClickListener(v -> restartAccessibilityService(activity, v));
        } else {
            binding.enableHero.setCornerIcon(R.drawable.icon_adb, getString(R.string.app_setting_write_secure_settings));
            binding.enableHero.setOnCornerClickListener(v -> {
                MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.app_setting_auto_reload_title)
                        .setMessage(R.string.app_setting_auto_reload_message);
                String cmd = String.format("pm grant %s %s", activity.getPackageName(), Manifest.permission.WRITE_SECURE_SETTINGS);
                if (SuperUser.getInstance().isValid()) {
                    builder.setPositiveButton(R.string.setting_execute_shell, (dialog, which) -> {
                                SuperUser.getInstance().runCommand(cmd);
                                binding.getRoot().postDelayed(() -> refreshHeroCorner(activity), 500);
                            })
                            .setNegativeButton(R.string.setting_copy_shell, (dialog, which) -> AppUtil.copyToClipboard(requireContext(), cmd))
                            .setNeutralButton(R.string.cancel, null)
                            .show();
                } else {
                    builder.setPositiveButton(R.string.setting_copy_shell, (dialog, which) -> AppUtil.copyToClipboard(requireContext(), cmd))
                            .setNegativeButton(R.string.cancel, null)
                            .show();
                }
            });
        }
    }

    // 忽略电量行的说明随当前状态变化
    private void refreshIgnoreBattery() {
        boolean ignored = AppUtil.isIgnoredBattery(requireContext());
        binding.ignoreBatterySetting.setDescription(getString(ignored ? R.string.app_setting_ignore_battery_on : R.string.app_setting_ignore_battery_off));
    }

    // 权限自检行：说明区显示当前必要权限的检测结果（每次手动检测的日志由弹窗侧记录）；
    // 同时刷新应用列表行。检测要枚举两遍已安装应用，统一放后台算，主线程只负责回填
    private void refreshPermissionCheck() {
        if (binding == null) return;
        Context context = requireContext().getApplicationContext();
        int oemState = AppListPermissionHelper.getOemPermissionState(context);
        PermissionCheckResult cached = permissionCache;
        if (cached != null
                && System.currentTimeMillis() - permissionCacheAt < PERMISSION_CACHE_MS
                && oemState == permissionCacheOemState) {
            applyPermissionResult(cached);
            return;
        }
        if (permissionChecking) return;
        permissionChecking = true;
        View root = binding.getRoot();
        ThreadUtil.execute(() -> {
            PermissionCheckResult result = RequiredPermissionChecker.check(context);
            permissionCache = result;
            permissionCacheOemState = oemState;
            permissionCacheAt = System.currentTimeMillis();
            root.post(() -> {
                permissionChecking = false;
                if (binding == null || !isAdded()) return;
                applyPermissionResult(result);
            });
        });
    }

    // 把检测结果写回两行说明（只在主线程调用）
    private void applyPermissionResult(@NonNull PermissionCheckResult result) {
        if (permissionBlock == null) return;
        int total = result.getItems().size();
        // 枚举应用的结果可缓存，重连后的无障碍状态不能沿用掉线时的快照。
        boolean connected = Boolean.TRUE.equals(MainAccessibilityService.connected.getValue());
        int missing = 0;
        boolean appListGranted = false;
        for (PermissionCheckResult.Item item : result.getItems()) {
            boolean granted = item.type() == PermissionCheckResult.Type.ACCESSIBILITY ? connected : item.granted();
            if (!granted) missing++;
            if (item.type() == PermissionCheckResult.Type.APP_LIST) appListGranted = granted;
        }
        permissionBlock.permissionCheckSummary.setText(missing == 0
                ? getString(R.string.setting_check_granted, total, total)
                : getString(R.string.setting_check_missing, missing));
        permissionBlock.appListPermissionSetting.setDescription(getString(appListGranted
                ? R.string.app_list_permission_row_granted
                : R.string.app_list_permission_row_denied));
    }

    // 清理缓存行的大小要递归遍历缓存目录，放后台算完回填，别卡首帧
    private void refreshCacheSizeAsync() {
        if (binding == null) return;
        View root = binding.getRoot();
        Context context = requireContext().getApplicationContext();
        ThreadUtil.execute(() -> {
            String text = context.getString(R.string.app_setting_clean_cache_desc, AppUtil.getCacheDirsSizeString(context));
            root.post(() -> {
                if (binding == null || !isAdded()) return;
                binding.cleanCacheButton.setDescription(text);
            });
        });
    }

    // 首帧就构建的区块：权限设置紧跟功能启用，放到首帧之后再补会把下方内容整体下推；
    // 横屏任务设置与权限设置同在首屏双栏里，一并前移，避免右栏高度先矮后高
    private void inflateFirstFrameBlocks() {
        if (binding == null) return;
        if (permissionBlock == null && binding.permissionBlockStub.getParent() != null) {
            binding.permissionBlockStub.inflate();
        }
        if (isLandscape() && taskBlock == null && binding.taskBlockStub.getParent() != null) {
            binding.taskBlockStub.inflate();
        }
    }

    // 竖屏时任务设置位于页面中部，首帧画完再补；横屏已在首帧构建，这里只会补竖屏那一组
    private void scheduleDeferredBlocks() {
        View root = binding.getRoot();
        root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                ViewTreeObserver observer = root.getViewTreeObserver();
                if (observer.isAlive()) observer.removeOnPreDrawListener(this);
                root.post(SettingView.this::inflateDeferredBlocks);
                return true;
            }
        });
    }

    // 补齐剩下的惰性区块，并把依赖它们的两行说明刷新一遍
    private void inflateDeferredBlocks() {
        if (binding == null || !isAdded()) return;
        if (permissionBlock == null && binding.permissionBlockStub.getParent() != null) {
            binding.permissionBlockStub.inflate();
        }
        if (taskBlock == null && binding.taskBlockStub.getParent() != null) {
            binding.taskBlockStub.inflate();
        }
        refreshNotificationCmd();
        refreshPermissionCheck();
        updateDisplaySettingSummary();
        updateLlmSummary();
        if (permissionBlock != null) permissionBlock.fileAccessSwitch.setChecked(AppUtil.hasAllFilesAccess());
    }

    // 当前是否横屏：横屏是双栏，任务设置与权限设置同处首屏
    private boolean isLandscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    // 应用列表权限说明弹窗：厂商定义了 GET_INSTALLED_APPS 时给「立即授权」；
    // AOSP/EMUI 等没有运行时权限，只保留「去设置」。
    private void showAppListPermission(Activity activity) {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.app_list_permission_title)
                .setMessage(R.string.app_list_permission_message)
                .setNeutralButton(R.string.cancel, null);

        if (AppListPermissionHelper.isOemPermissionDefined(activity)) {
            builder.setPositiveButton(R.string.app_list_permission_request,
                    (dialog, which) -> requestAppListPermission(activity));
            builder.setNegativeButton(R.string.app_list_permission_open,
                    (dialog, which) -> AppUtil.gotoAppListPermission(activity));
        } else {
            builder.setPositiveButton(R.string.app_list_permission_open,
                    (dialog, which) -> AppUtil.gotoAppListPermission(activity));
        }
        builder.show();
    }

    // 厂商权限运行时申请；拒绝/不可用时退回厂商权限页或应用详情页
    private void requestAppListPermission(Activity activity) {
        if (activity instanceof BaseActivity baseActivity) {
            baseActivity.launcherAppListPermission((code, data) -> {
                if (code == Activity.RESULT_OK) {
                    Toast.makeText(activity, R.string.app_list_permission_granted, Toast.LENGTH_SHORT).show();
                } else {
                    AppUtil.gotoAppListPermission(activity);
                }
            });
        } else {
            AppUtil.gotoAppListPermission(activity);
        }
    }

    // 虚拟屏入口摘要：运行位置 + 建屏参数 + 预览开关 + 能力状态。
    // 能力探测要走一次 Shizuku/Root 通道（跨进程），放后台算完回填，别占主线程
    private void updateDisplaySettingSummary() {
        if (binding == null || taskBlock == null) return;
        View root = binding.getRoot();
        Context context = requireContext().getApplicationContext();
        ThreadUtil.execute(() -> {
            String place = top.bogey.touch_tool.ui.display.ScreenPicker.globalName();
            String preview = SettingSaver.TASK_DISPLAY_PREVIEW.get()
                    ? context.getString(R.string.display_status_preview_on) : context.getString(R.string.display_status_preview_off);
            String summary = context.getString(R.string.display_status_summary, place, preview);
            String profile = top.bogey.touch_tool.service.display.DisplayProfile
                    .fromJson(SettingSaver.TASK_DISPLAY_PROFILE.get()).label();
            if (SettingSaver.DISPLAY_DEFAULT_ID.get().isEmpty()) summary = summary + " · " + profile;
            if (!DisplayCapability.isAvailable()) {
                summary = summary + " · " + context.getString(R.string.display_status_unavailable);
            }
            String text = summary;
            root.post(() -> {
                if (binding == null || !isAdded() || taskBlock == null) return;
                taskBlock.displaySettingEntry.setDescription(text);
            });
        });
    }

    // LLM 入口摘要：只显示服务商/模型/Key 状态，不显示地址和 Key；
    // Key 状态只看密文（hasStoredApiKey），不为了一行字去解一次 Keystore
    private void updateLlmSummary() {
        if (binding == null || taskBlock == null) return;
        if (llmSummary != null) {
            taskBlock.llmConfigSetting.setDescription(llmSummary);
            return;
        }
        LlmProfile profile = LlmConfigSaver.getInstance().getActiveProfile();
        llmSummary = (profile == null || !profile.hasStoredApiKey())
                ? getString(R.string.llm_config_unconfigured)
                : profile.getSummary(requireContext());
        taskBlock.llmConfigSetting.setDescription(llmSummary);
    }
}
