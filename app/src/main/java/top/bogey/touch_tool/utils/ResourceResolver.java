package top.bogey.touch_tool.utils;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

// 控件资源反查：把 pkg:type/entry 解析成目标应用资源名，并尝试定位来源布局
public class ResourceResolver {
    private static final Map<String, Resources> resourcesCache = new HashMap<>();
    // 来源布局扫描结果缓存：按「包名:控件类」缓存（空串代表已扫过未命中），避免重复枚举
    private static final Map<String, String> layoutCache = new HashMap<>();

    // 解析 viewIdResourceName 并反查资源名；失败返回原始字符串
    public static String resolveName(Context context, String viewIdResourceName) {
        if (viewIdResourceName == null || viewIdResourceName.isEmpty()) return null;
        int colon = viewIdResourceName.indexOf(':');
        if (colon <= 0) return viewIdResourceName;
        String pkg = viewIdResourceName.substring(0, colon);
        int slash = viewIdResourceName.indexOf('/', colon);
        if (slash <= 0) return viewIdResourceName;
        String type = viewIdResourceName.substring(colon + 1, slash);
        String entry = viewIdResourceName.substring(slash + 1);
        Resources resources = getResources(context, pkg);
        if (resources == null) return viewIdResourceName;
        int id = resources.getIdentifier(entry, type, pkg);
        return id != 0 ? resources.getResourceName(id) : viewIdResourceName;
    }

    // 读取已缓存的来源布局结果；未扫描过返回 null，未命中返回空串
    public static String getCachedLayout(String className, String viewIdResourceName) {
        return layoutCache.get(cacheKey(className, viewIdResourceName));
    }

    private static String cacheKey(String className, String viewIdResourceName) {
        return viewIdResourceName + ":" + className;
    }

    // 定位来源布局：枚举目标应用的 layout 资源并逐个解析比对（启发式，失败无害）
    public static String findLayout(Context context, String className, String viewIdResourceName) {
        if (viewIdResourceName == null || viewIdResourceName.isEmpty()) return null;
        int colon = viewIdResourceName.indexOf(':');
        if (colon <= 0) return null;
        String pkg = viewIdResourceName.substring(0, colon);
        String key = cacheKey(className, viewIdResourceName);
        if (layoutCache.containsKey(key)) return layoutCache.get(key);
        Resources resources = getResources(context, pkg);
        if (resources == null) return null;
        String layout = scanLayouts(resources, pkg, className);
        layoutCache.put(key, layout == null ? "" : layout);
        return layout;
    }

    // 通过资产目录列举全部 layout 条目：getIdentifier("layout","layout",pkg) 恒为 0，
    // 文档里的「首个 id 连续扫描」起不了步，改用目录列举 + 逐个解析，目标一致
    private static String scanLayouts(Resources resources, String pkg, String className) {
        try {
            String[] layouts = resources.getAssets().list("res/layout");
            if (layouts == null) return null;
            for (String layout : layouts) {
                if (!layout.endsWith(".xml")) continue;
                String entry = layout.substring(0, layout.length() - 4);
                int layoutId = resources.getIdentifier(entry, "layout", pkg);
                if (layoutId != 0 && layoutContains(resources, layoutId, className)) {
                    return "layout/" + entry;
                }
            }
        } catch (IOException ignored) {
        }
        return null;
    }

    // 解析单个 layout XML，比对是否包含目标控件类
    private static boolean layoutContains(Resources resources, int layoutId, String className) {
        try (XmlResourceParser parser = resources.getLayout(layoutId)) {
            int event;
            while ((event = parser.next()) != XmlResourceParser.END_DOCUMENT) {
                if (event == XmlResourceParser.START_TAG && Objects.equals(className, parser.getName())) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static Resources getResources(Context context, String pkg) {
        Resources resources = resourcesCache.get(pkg);
        if (resources == null) {
            try {
                resources = context.getPackageManager().getResourcesForApplication(pkg);
                resourcesCache.put(pkg, resources);
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }
        return resources;
    }
}
