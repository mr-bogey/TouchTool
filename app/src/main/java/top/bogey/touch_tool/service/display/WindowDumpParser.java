package top.bogey.touch_tool.service.display;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// dumpsys window windows 的轻量解析（C3）：取指定屏最上层的可见窗口，并判断是否带 FLAG_SECURE。
// 纯 Java，JVM 可直接用真实 dumpsys 片段做单测。
public final class WindowDumpParser {
    // 窗口头：  Window #0 Window{b04e393 u0 top.bogey.touch_tool}:
    private static final Pattern WINDOW_HEADER =
            Pattern.compile("^\\s*Window #\\d+ Window\\{[0-9a-f]+ u\\d+ (.+?)\\}:?\\s*$");
    private static final Pattern DISPLAY_ID = Pattern.compile("mDisplayId=(-?\\d+)");
    private static final Pattern VISIBLE = Pattern.compile("isVisible=(true|false)");
    private static final Pattern SURFACE = Pattern.compile("mHasSurface=(true|false)");
    private static final Pattern VIEW_VISIBILITY = Pattern.compile("mViewVisibility=0x([0-9a-fA-F]+)");
    private static final Pattern SECURE = Pattern.compile("(^|[\\s=])SECURE([\\s]|$)");

    public static final class WindowInfo {
        public final String packageName;
        public final int displayId;
        public final boolean visible;
        public final boolean secure;

        WindowInfo(String packageName, int displayId, boolean visible, boolean secure) {
            this.packageName = packageName;
            this.displayId = displayId;
            this.visible = visible;
            this.secure = secure;
        }
    }

    private WindowDumpParser() {
    }

    public static List<WindowInfo> parse(String dump) {
        List<WindowInfo> windows = new ArrayList<>();
        if (dump == null || dump.isEmpty()) return windows;
        String packageName = null;
        int displayId = -1;
        Boolean visible = null;
        Boolean hasSurface = null;
        int viewVisibility = -1;
        boolean secure = false;
        for (String line : dump.split("\n")) {
            Matcher header = WINDOW_HEADER.matcher(line);
            if (header.matches()) {
                if (packageName != null) {
                    windows.add(build(packageName, displayId, visible, hasSurface, viewVisibility, secure));
                }
                packageName = header.group(1).trim();
                displayId = -1;
                visible = null;
                hasSurface = null;
                viewVisibility = -1;
                secure = false;
                continue;
            }
            if (packageName == null) continue;
            Matcher matcher = DISPLAY_ID.matcher(line);
            if (matcher.find()) {
                try {
                    displayId = Integer.parseInt(matcher.group(1));
                } catch (NumberFormatException ignored) {
                }
            }
            matcher = VISIBLE.matcher(line);
            if (matcher.find()) visible = Boolean.parseBoolean(matcher.group(1));
            matcher = SURFACE.matcher(line);
            if (matcher.find()) hasSurface = Boolean.parseBoolean(matcher.group(1));
            matcher = VIEW_VISIBILITY.matcher(line);
            if (matcher.find()) {
                try {
                    viewVisibility = Integer.parseInt(matcher.group(1), 16);
                } catch (NumberFormatException ignored) {
                }
            }
            // 只认 fl= 里的 SECURE 标记，避免把其它行的字符串误判成安全窗口
            if (line.contains("SECURE")) {
                Matcher secureMatcher = SECURE.matcher(line);
                if (secureMatcher.find()) secure = true;
            }
        }
        if (packageName != null) {
            windows.add(build(packageName, displayId, visible, hasSurface, viewVisibility, secure));
        }
        return windows;
    }

    // 指定屏最上层的可见窗口：dumpsys 顺序即 z 序，取第一个可见的
    public static WindowInfo topWindow(String dump, int displayId) {
        for (WindowInfo window : parse(dump)) {
            if (window.displayId != displayId) continue;
            if (!window.visible) continue;
            return window;
        }
        return null;
    }

    // 目标屏顶层窗口是否设置了 FLAG_SECURE（安全页面只能黑屏，无法绕过，只能提前提示）
    public static boolean isTopWindowSecure(String dump, int displayId) {
        WindowInfo window = topWindow(dump, displayId);
        return window != null && window.secure;
    }

    private static WindowInfo build(String packageName, int displayId, Boolean visible,
                                    Boolean hasSurface, int viewVisibility, boolean secure) {
        boolean isVisible;
        if (visible != null) {
            isVisible = visible;
        } else if (hasSurface != null) {
            // 没有 isVisible 字段时按「有 surface 且 view 可见」近似
            isVisible = hasSurface && (viewVisibility < 0 || viewVisibility == 0);
        } else {
            isVisible = viewVisibility == 0;
        }
        return new WindowInfo(packageName, displayId, isVisible, secure);
    }
}
