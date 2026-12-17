package top.bogey.touch_tool.service.display;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// 把 Intent 拼成 `am start --display` 命令：虚拟屏上启动自定义 Intent（action/component/data/分类/flags/extras）
public final class AmStartCommand {
    private AmStartCommand() {
    }

    public static String build(int displayId, Intent intent, Bundle extras) {
        List<String> categories = new ArrayList<>();
        if (intent.getCategories() != null) {
            categories.addAll(intent.getCategories());
        }
        ComponentName component = intent.getComponent();
        return build(displayId,
                intent.getAction(),
                component == null ? null : component.flattenToShortString(),
                intent.getDataString(),
                categories,
                intent.getFlags(),
                toMap(extras));
    }

    // 纯字符串版本：便于单测，不依赖 Intent/Bundle 的运行时状态
    static String build(int displayId, String action, String component, String data,
                        List<String> categories, int flags, Map<String, Object> extras) {
        StringBuilder command = new StringBuilder("am start --display ").append(displayId);
        if (action != null && !action.isEmpty()) {
            command.append(" -a ").append(quote(action));
        }
        if (component != null && !component.isEmpty()) {
            command.append(" -n ").append(component);
        }
        if (data != null && !data.isEmpty()) {
            command.append(" -d ").append(quote(data));
        }
        if (categories != null) {
            for (String category : categories) {
                command.append(" -c ").append(quote(category));
            }
        }
        command.append(" -f ").append(flags);
        appendExtras(command, extras);
        return command.toString();
    }

    private static Map<String, Object> toMap(Bundle extras) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (extras == null) return map;
        Set<String> keys = extras.keySet();
        if (keys == null) return map;
        for (String key : keys) {
            map.put(key, extras.get(key));
        }
        return map;
    }

    // extras 按类型选 am 的参数名：字符串/布尔/整数/长整型/浮点/双精度
    private static void appendExtras(StringBuilder command, Map<String, Object> extras) {
        if (extras == null) return;
        for (Map.Entry<String, Object> entry : extras.entrySet()) {
            Object value = entry.getValue();
            if (value == null) continue;
            String name = quote(entry.getKey());
            if (value instanceof String string) {
                command.append(" --es ").append(name).append(' ').append(quote(string));
            } else if (value instanceof Boolean bool) {
                command.append(" --ez ").append(name).append(' ').append(bool);
            } else if (value instanceof Integer integer) {
                command.append(" --ei ").append(name).append(' ').append(integer);
            } else if (value instanceof Long longValue) {
                command.append(" --el ").append(name).append(' ').append(longValue);
            } else if (value instanceof Float floatValue) {
                command.append(" --ef ").append(name).append(' ').append(floatValue);
            } else if (value instanceof Double doubleValue) {
                command.append(" --ed ").append(name).append(' ').append(doubleValue);
            } else {
                // 其它类型（Uri/Parcelable 等）无法用 am 精确表达，按字符串兜底
                command.append(" --es ").append(name).append(' ').append(quote(String.valueOf(value)));
            }
        }
    }

    // shell 单引号包裹：内部单引号按 '\'' 转义
    static String quote(String value) {
        if (value == null) return "''";
        return "'" + value.replace("'", "'\\''") + "'";
    }
}
