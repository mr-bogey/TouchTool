package top.bogey.touch_tool.utils.permission;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.os.Build;

import androidx.core.content.ContextCompat;

import top.bogey.touch_tool.utils.AppLog;

/**
 * 应用列表权限探测与厂商兜底。
 *
 * 两层权限：
 * 1. android.permission.QUERY_ALL_PACKAGES：Android 11+ normal 权限，安装时授予，不能运行时申请；
 * 2. com.android.permission.GET_INSTALLED_APPS：国内 ROM 额外的运行时权限（TAF 108-2022）。
 *
 * 这里只做探测与跳转，运行时申请由 BaseActivity 统一发起，避免各个页面各写一套 requestPermissions。
 */
public final class AppListPermissionHelper {
    public static final String PERMISSION_GET_INSTALLED_APPS = "com.android.permission.GET_INSTALLED_APPS";

    // 厂商权限状态：未定义 / 已定义未授予 / 已授予
    public static final int OEM_UNDEFINED = 0;
    public static final int OEM_DENIED = 1;
    public static final int OEM_GRANTED = 2;

    private static final String LOG_TAG = "应用列表权限";
    private static final String MIUI_PERMISSION_OWNER = "com.lbe.security.miui";
    private static final String ACTION_MIUI_APP_PERM_EDITOR = "miui.intent.action.APP_PERM_EDITOR";

    private AppListPermissionHelper() {
    }

    // Android 11+ 的包可见性权限；API < 30 不涉及包可见性，直接视为通过
    public static boolean hasQueryAllPackages(Context context) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.R
                || ContextCompat.checkSelfPermission(context, Manifest.permission.QUERY_ALL_PACKAGES)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * 读取厂商“获取应用列表”权限状态。
     * AOSP/EMUI 等没有该权限时返回 OEM_UNDEFINED，调用方不要发起运行时申请。
     */
    public static int getOemPermissionState(Context context) {
        try {
            PermissionInfo info = context.getPackageManager()
                    .getPermissionInfo(PERMISSION_GET_INSTALLED_APPS, 0);
            if (info == null) return OEM_UNDEFINED;
            return ContextCompat.checkSelfPermission(context, PERMISSION_GET_INSTALLED_APPS)
                    == PackageManager.PERMISSION_GRANTED ? OEM_GRANTED : OEM_DENIED;
        } catch (PackageManager.NameNotFoundException e) {
            return OEM_UNDEFINED;
        } catch (Exception e) {
            AppLog.e(LOG_TAG, "读取厂商应用列表权限失败", e);
            return OEM_UNDEFINED;
        }
    }

    public static boolean isOemPermissionDefined(Context context) {
        return getOemPermissionState(context) != OEM_UNDEFINED;
    }

    public static boolean isOemPermissionGranted(Context context) {
        return getOemPermissionState(context) == OEM_GRANTED;
    }

    // 小米文档推荐的 MIUI 判定；其他 ROM 只用 isOemPermissionDefined 判断。
    public static boolean isMiui(Context context) {
        try {
            PermissionInfo info = context.getPackageManager()
                    .getPermissionInfo(PERMISSION_GET_INSTALLED_APPS, 0);
            return info != null && MIUI_PERMISSION_OWNER.equals(info.packageName);
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Exception e) {
            AppLog.e(LOG_TAG, "读取 MIUI 权限定义失败", e);
            return false;
        }
    }

    // MIUI/HyperOS 的厂商权限页；失败返回 false，由调用方退回应用详情页。
    public static boolean openMiuiPermissionEditor(Activity activity) {
        try {
            Intent intent = new Intent(ACTION_MIUI_APP_PERM_EDITOR);
            intent.putExtra("extra_pkgname", activity.getPackageName());
            activity.startActivity(intent);
            return true;
        } catch (Exception e) {
            AppLog.d(LOG_TAG, "打开 MIUI 权限管理页失败：" + e.getMessage());
            return false;
        }
    }
}
