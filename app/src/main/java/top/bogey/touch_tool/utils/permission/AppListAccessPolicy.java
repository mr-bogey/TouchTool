package top.bogey.touch_tool.utils.permission;

/**
 * 应用列表可见性判定（纯逻辑，便于 JVM 单测）。
 * declared：清单声明且系统已授予 QUERY_ALL_PACKAGES；
 * thirdPartyInstalled：getInstalledApplications 里除自身外的第三方应用数；
 * thirdPartyLaunchers：启动器查询里除自身外的第三方应用数。
 */
public final class AppListAccessPolicy {
    private AppListAccessPolicy() {
    }

    public static boolean isAvailable(boolean declared, int thirdPartyInstalled, int thirdPartyLaunchers) {
        if (!declared) return false;
        if (thirdPartyInstalled > 0) return true;
        // 一个第三方应用都看不到：真·新设备（启动器里也没有第三方应用）不误报；
        // 启动器里能看到、安装列表里没有，说明被系统裁剪（MIUI/HyperOS 的「获取应用列表」）
        return thirdPartyLaunchers == 0;
    }
}
