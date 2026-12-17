package top.bogey.touch_tool.service.display;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.service.super_user.SuperUser;

// 虚拟屏能力探测：能不能用、不能用时是哪种原因，供设置页/任务菜单置灰与提示
public final class DisplayCapability {
    // 读副屏窗口（getWindowsOnAllDisplays）与副屏手势（GestureDescription.setDisplayId）都要求 R
    public static final int MIN_SDK = Build.VERSION_CODES.R;

    private DisplayCapability() {
    }

    public static boolean isApiSupported() {
        return Build.VERSION.SDK_INT >= MIN_SDK;
    }

    // 当前可用的显示能力通道：Shizuku（含 Shizuku root 模式）或 Root 常驻显示助手提供类型化 Binder 服务
    public static IDisplayService displayService() {
        try {
            return SuperUser.getInstance().getDisplayService();
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean hasDisplayService() {
        return displayService() != null;
    }

    public static boolean isAvailable() {
        return isApiSupported() && hasDisplayService();
    }

    // 系统是否声明支持副屏 Activity：只作提示，不作建屏门槛（实际以建屏/启动结果为准）
    public static boolean hasSecondaryDisplayFeature(Context context) {
        if (context == null) return false;
        return context.getPackageManager()
                .hasSystemFeature(PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS);
    }

    // 不可用原因：0 可用，1 系统版本低，2 无 Root/Shizuku 通道
    public static int reasonCode() {
        if (!isApiSupported()) return 1;
        if (!hasDisplayService()) return 2;
        return 0;
    }

    public static int reasonRes() {
        return switch (reasonCode()) {
            case 1 -> R.string.display_unavailable_api_low;
            case 2 -> R.string.display_unavailable_no_super_user;
            default -> 0;
        };
    }
}
