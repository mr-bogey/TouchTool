package top.bogey.touch_tool.ui.setting;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.databinding.DialogPermissionCheckBinding;
import top.bogey.touch_tool.databinding.WidgetSettingNormalBinding;
import top.bogey.touch_tool.ui.setting.widget.SettingRowCorner;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.ui.BaseActivity;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.permission.PermissionCheckResult;
import top.bogey.touch_tool.utils.permission.RequiredPermissionChecker;

/**
 * 必要权限自检弹窗：手动触发一次检测，列出未授予项并可逐项跳系统设置。
 * 非阻断：关掉弹窗不影响继续使用，只在应用日志里留一条检测结果。
 */
public class PermissionCheckDialog {
    // 应用专属悬浮窗页：系统设置里由 MANAGE_APP_OVERLAY_PERMISSION 打开（Android 14 起有该平台常量，
    // MIUI 等 ROM 也注册了同一 action）；直接写常量值，避免低版本设备上被 API 检查拦下
    private static final String ACTION_MANAGE_APP_OVERLAY_PERMISSION = "android.settings.MANAGE_APP_OVERLAY_PERMISSION";

    public static void show(Activity activity) {
        PermissionCheckResult result = RequiredPermissionChecker.check(activity);
        logResult(activity, result);

        if (result.isAllGranted()) {
            Toast.makeText(activity, activity.getString(R.string.permission_check_all_granted,
                    result.getItems().size()), Toast.LENGTH_SHORT).show();
            return;
        }

        List<PermissionCheckResult.Item> missing = result.getMissing();
        // 消息与条目一起放进自定义视图：Material 对话框同时 setMessage 与 setItems 时只渲染消息，列表项不出现
        var builder = new MaterialAlertDialogBuilder(activity);
        var inflater = LayoutInflater.from(builder.getContext());
        var content = DialogPermissionCheckBinding.inflate(inflater);
        content.message.setText(activity.getString(R.string.permission_check_message,
                result.getItems().size(), missing.size()));
        AlertDialog dialog = builder
                .setTitle(R.string.permission_check_title)
                .setView(content.getRoot())
                .setPositiveButton(R.string.close, null)
                .create();

        // 与设置页共用整行点击、说明和右侧跳转箭头。
        for (PermissionCheckResult.Item item : missing) {
            var row = WidgetSettingNormalBinding.inflate(inflater, content.items, true);
            row.icon.setVisibility(View.GONE);
            row.title.setText(item.titleRes());
            row.description.setText(item.descRes());
            row.getRoot().setOnClickListener(v -> {
                dialog.dismiss();
                openSetting(activity, item.type());
            });
        }
        SettingRowCorner.applyGroup(content.items);
        dialog.show();
    }

    // 结构化结果落一条应用日志，设置页日志里可回查每次自检的状态码与缺失项
    private static void logResult(Activity activity, PermissionCheckResult result) {
        StringBuilder builder = new StringBuilder();
        builder.append("code=").append(result.getCode())
                .append(" 已授予 ").append(result.grantedCount()).append("/").append(result.getItems().size());
        if (!result.isAllGranted()) {
            builder.append(" 缺少：");
            for (PermissionCheckResult.Item item : result.getMissing()) {
                builder.append(activity.getString(item.titleRes())).append("、");
            }
            builder.setLength(builder.length() - 1);
        }
        AppLog.d(RequiredPermissionChecker.LOG_TAG, builder.toString());
    }

    // 按项跳对应的系统授权页；个别机型没有该页面时退回应用详情页
    private static void openSetting(Activity activity, PermissionCheckResult.Type type) {
        try {
            switch (type) {
                case ACCESSIBILITY -> activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                case NOTIFICATION -> openNotification(activity);
                case OVERLAY -> openOverlay(activity);
                case ALL_FILES -> AppUtil.requestAllFilesAccess(activity);
                case APP_LIST -> openAppListPermission(activity);
            }
        } catch (Exception e) {
            AppLog.e(RequiredPermissionChecker.LOG_TAG, "跳转授权页失败：" + type, e);
            AppUtil.gotoAppDetailView(activity);
        }
    }

    // 应用列表权限：国内 ROM 若定义了 GET_INSTALLED_APPS，优先弹系统运行时授权框；
    // AOSP/EMUI 等没有该权限，或用户拒绝时，退回厂商权限页/应用详情页。
    private static void openAppListPermission(Activity activity) {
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

    // 悬浮窗：优先直达本应用开关页；部分 ROM（如 MIUI）把该页声明为需要系统级权限，普通应用起不来，
    // 已有 Root/Shizuku 会话时借 shell 身份再试一次，最后才退回悬浮窗总列表
    private static void openOverlay(Activity activity) {
        Uri packageUri = Uri.parse("package:" + activity.getPackageName());
        try {
            activity.startActivity(new Intent(ACTION_MANAGE_APP_OVERLAY_PERMISSION, packageUri));
            return;
        } catch (Exception e) {
            AppLog.d(RequiredPermissionChecker.LOG_TAG, "直接打开应用专属悬浮窗页失败：" + e.getMessage());
        }
        if (startOverlayByShell(activity)) return;
        activity.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri));
    }

    // 借已有的 Root/Shizuku 会话以 shell 身份启动同一页（与 adb shell 同权限）
    private static boolean startOverlayByShell(Activity activity) {
        try {
            ISuperUser superUser = SuperUser.getInstance();
            if (superUser == null || !superUser.isValid()) return false;
            String cmd = String.format("am start -a %s -d package:%s",
                    ACTION_MANAGE_APP_OVERLAY_PERMISSION, activity.getPackageName());
            CmdResult result = superUser.runCommand(cmd);
            if (result != null && result.getResult()) return true;
            AppLog.d(RequiredPermissionChecker.LOG_TAG, "shell 启动应用专属悬浮窗页失败：" + (result == null ? "无返回" : result.getOutput()));
        } catch (Exception e) {
            AppLog.e(RequiredPermissionChecker.LOG_TAG, "shell 启动应用专属悬浮窗页异常", e);
        }
        return false;
    }

    // 33+ 还没授过通知权限时直接弹系统授权框，其余情况打开本应用的通知设置
    private static void openNotification(Activity activity) {
        boolean runtimeDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED;
        if (runtimeDenied && activity instanceof BaseActivity baseActivity) {
            baseActivity.launchNotification(null);
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            AppUtil.gotoAppDetailView(activity);
            return;
        }
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        intent.putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName());
        activity.startActivity(intent);
    }
}
