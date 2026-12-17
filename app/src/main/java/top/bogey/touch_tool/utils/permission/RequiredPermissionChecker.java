package top.bogey.touch_tool.utils.permission;

import android.Manifest;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;

/**
 * 必要权限自检：无障碍服务、通知、悬浮窗、所有文件访问、应用列表五项。
 * 只检测必要权限，不处理定位/蓝牙/精确定时等非必要权限；只做检测与返回，不弹窗、不跳转。
 */
public class RequiredPermissionChecker {
    // 应用日志里的分类标签
    public static final String LOG_TAG = "权限自检";

    // 检测四项必要权限，返回结构化结果（整体状态码 + 逐项状态 + 缺失清单）
    // 只做检测不写日志：设置页每次显示都要读状态，日志由手动触发的弹窗侧统一记录
    public static PermissionCheckResult check(Context context) {
        List<PermissionCheckResult.Item> items = new ArrayList<>();
        items.add(new PermissionCheckResult.Item(PermissionCheckResult.Type.ACCESSIBILITY,
                isAccessibilityEnabled(context), R.string.permission_check_accessibility, R.string.permission_check_accessibility_desc));
        items.add(new PermissionCheckResult.Item(PermissionCheckResult.Type.NOTIFICATION,
                isNotificationEnabled(context), R.string.permission_check_notification, R.string.permission_check_notification_desc));
        items.add(new PermissionCheckResult.Item(PermissionCheckResult.Type.OVERLAY,
                isOverlayEnabled(context), R.string.permission_check_overlay, R.string.permission_check_overlay_desc));
        items.add(new PermissionCheckResult.Item(PermissionCheckResult.Type.ALL_FILES,
                isAllFilesEnabled(), R.string.permission_check_all_files, R.string.permission_check_all_files_desc));
        items.add(new PermissionCheckResult.Item(PermissionCheckResult.Type.APP_LIST,
                isAppListEnabled(context), R.string.permission_check_app_list, R.string.permission_check_app_list_desc));
        return PermissionCheckResult.of(items);
    }

    // 无障碍服务是否已在系统里开启（应用核心能力，未开启时任务无法执行）
    public static boolean isAccessibilityEnabled(Context context) {
        try {
            return AppUtil.isAccessibilityServiceEnabled(context);
        } catch (Exception e) {
            AppLog.e(LOG_TAG, "读取无障碍服务状态失败", e);
            return false;
        }
    }

    // 能否发出通知：33+ 还要求 POST_NOTIFICATIONS，任何版本被系统关闭也算未授予
    public static boolean isNotificationEnabled(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        return manager != null && manager.areNotificationsEnabled();
    }

    // 悬浮窗是否已允许（M 以下安装即允许）
    public static boolean isOverlayEnabled(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        return Settings.canDrawOverlays(context);
    }

    // 所有文件访问是否已授予（R 以下安装即拥有）
    public static boolean isAllFilesEnabled() {
        return AppUtil.hasAllFilesAccess();
    }

    // 应用列表权限：Android 11+ 包可见性 + 国内 ROM 的“获取应用列表”运行时权限。
    // 厂商权限存在但未授予时直接判缺失；不存在时退回“声明级 + 可见性启发式”，避免 AOSP 误报。
    public static boolean isAppListEnabled(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true;
        try {
            int oemState = AppListPermissionHelper.getOemPermissionState(context);
            if (oemState == AppListPermissionHelper.OEM_DENIED) {
                AppLog.d(LOG_TAG, "应用列表检测：厂商 GET_INSTALLED_APPS 未授予");
                return false;
            }

            boolean declared = AppListPermissionHelper.hasQueryAllPackages(context);
            int installed = countThirdPartyApps(context, false);
            int launchers = countThirdPartyApps(context, true);
            boolean available = AppListAccessPolicy.isAvailable(declared, installed, launchers);
            AppLog.d(LOG_TAG, "应用列表检测：declared=" + declared
                    + " oem=" + oemState
                    + " 第三方=" + installed
                    + " 启动器=" + launchers + " → " + available);
            return available;
        } catch (Exception e) {
            AppLog.e(LOG_TAG, "检测应用列表状态失败", e);
            return true;
        }
    }

    // 统计除自身外的第三方应用数：launcherOnly=true 时只查有启动入口的应用
    private static int countThirdPartyApps(Context context, boolean launcherOnly) {
        PackageManager pm = context.getPackageManager();
        String self = context.getPackageName();
        int count = 0;
        if (launcherOnly) {
            Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo info : pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)) {
                ApplicationInfo app = info.activityInfo == null ? null : info.activityInfo.applicationInfo;
                if (isThirdParty(app, self)) count++;
            }
        } else {
            for (ApplicationInfo app : pm.getInstalledApplications(PackageManager.MATCH_ALL)) {
                if (isThirdParty(app, self)) count++;
            }
        }
        return count;
    }

    private static boolean isThirdParty(ApplicationInfo info, String self) {
        if (info == null || self.equals(info.packageName)) return false;
        return info.uid >= Process.FIRST_APPLICATION_UID;
    }
}
