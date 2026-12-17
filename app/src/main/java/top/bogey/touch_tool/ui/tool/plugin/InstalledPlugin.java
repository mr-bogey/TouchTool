package top.bogey.touch_tool.ui.tool.plugin;

import android.content.Context;
import android.content.pm.ApplicationInfo;

import java.util.EnumSet;
import java.util.Set;

import top.bogey.touch_tool.R;

// 一个已安装插件应用及其支持的插件协议；同一应用可能同时声明 OCR 与 YOLO
public class InstalledPlugin {
    private final ApplicationInfo applicationInfo;
    private final Set<InstalledPluginType> types = EnumSet.noneOf(InstalledPluginType.class);

    public InstalledPlugin(ApplicationInfo applicationInfo) {
        this.applicationInfo = applicationInfo;
    }

    public ApplicationInfo getApplicationInfo() {
        return applicationInfo;
    }

    public void addType(InstalledPluginType type) {
        types.add(type);
    }

    // 生成「OCR 插件」「OCR / YOLO 插件」形式的类型文案
    public String getTypeLabel(Context context) {
        StringBuilder builder = new StringBuilder();
        for (InstalledPluginType type : InstalledPluginType.values()) {
            if (!types.contains(type)) continue;
            if (builder.length() > 0) builder.append(" / ");
            builder.append(context.getString(type.getLabelRes()));
        }
        if (builder.length() == 0) return "";
        return context.getString(R.string.installed_plugin_kind, builder.toString());
    }
}
