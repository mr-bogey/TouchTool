package top.bogey.touch_tool.ui.tool.plugin;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;

import java.text.Collator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.utils.AppLog;

// 已安装插件的数据来源：声明了插件服务动作的应用（OCR / YOLO）。
// 动作名与清单 <queries> 保持一致，同包多个服务只保留一个应用条目。
public class InstalledPluginLoader {

    public static List<InstalledPlugin> load(Context context) {
        PackageManager packageManager = context.getPackageManager();
        Map<String, InstalledPlugin> pluginMap = new LinkedHashMap<>();

        for (InstalledPluginType type : InstalledPluginType.values()) {
            List<ResolveInfo> resolveInfos;
            try {
                Intent intent = new Intent(type.getAction());
                resolveInfos = packageManager.queryIntentServices(intent, PackageManager.MATCH_ALL);
            } catch (Exception e) {
                // 个别 ROM 可能因包可见性限制拒绝查询，跳过该类型由页面显示空态
                AppLog.e(e);
                continue;
            }

            for (ResolveInfo resolveInfo : resolveInfos) {
                ServiceInfo serviceInfo = resolveInfo.serviceInfo;
                if (serviceInfo == null || serviceInfo.applicationInfo == null) continue;
                ApplicationInfo applicationInfo = serviceInfo.applicationInfo;
                if (applicationInfo.packageName == null) continue;

                InstalledPlugin plugin = pluginMap.computeIfAbsent(applicationInfo.packageName,
                        key -> new InstalledPlugin(applicationInfo));
                plugin.addType(type);
            }
        }

        List<InstalledPlugin> plugins = new ArrayList<>(pluginMap.values());
        Collator collator = Collator.getInstance();
        plugins.sort((left, right) -> collator.compare(
                left.getApplicationInfo().loadLabel(packageManager).toString(),
                right.getApplicationInfo().loadLabel(packageManager).toString()));
        return plugins;
    }
}
