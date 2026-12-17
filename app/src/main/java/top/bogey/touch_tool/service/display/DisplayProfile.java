package top.bogey.touch_tool.service.display;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

// 建屏参数（A1）：跟随主屏 / 预设档位 / 自定义，纯 Java 实现（只用基本类型），JVM 可直接测。
// 尺寸与 DPI 只在建屏/切换时使用；运行中由 DisplaySession 用 profile 判断是否需要 resize。
public final class DisplayProfile {
    public static final int MODE_FOLLOW_MAIN = 0;
    public static final int MODE_PRESET = 1;
    public static final int MODE_CUSTOM = 2;

    // 允许的下限/上限：过小的屏 ImageReader 与 Surface 容易失败，过大的屏内存吃不消
    public static final int MIN_SIZE = 240;
    public static final int MAX_SIZE = 7680;
    public static final int MIN_DPI = 72;
    public static final int MAX_DPI = 640;

    // 预设档位：少量固定组合（对应 A1 的 PRESET），不开放任意组合的自由勾选
    public static final Preset[] PRESETS = new Preset[]{
            new Preset(1280, 720, 240),
            new Preset(1920, 1080, 320),
            new Preset(2560, 1440, 420),
    };

    public static final class Preset {
        public final int width;
        public final int height;
        public final int densityDpi;

        public Preset(int width, int height, int densityDpi) {
            this.width = width;
            this.height = height;
            this.densityDpi = densityDpi;
        }

        // 下拉框显示用
        public String label() {
            return width + "×" + height + "@" + densityDpi;
        }
    }

    // 解析后的实际建屏参数
    public static final class Resolution {
        public final int width;
        public final int height;
        public final int densityDpi;

        public Resolution(int width, int height, int densityDpi) {
            this.width = Math.max(MIN_SIZE, Math.min(MAX_SIZE, width));
            this.height = Math.max(MIN_SIZE, Math.min(MAX_SIZE, height));
            this.densityDpi = Math.max(MIN_DPI, Math.min(MAX_DPI, densityDpi));
        }

        public boolean sameSize(int otherWidth, int otherHeight) {
            return width == otherWidth && height == otherHeight;
        }

        public boolean sameAs(int otherWidth, int otherHeight, int otherDpi) {
            return width == otherWidth && height == otherHeight && densityDpi == otherDpi;
        }
    }

    private final int mode;
    private final int width;
    private final int height;
    private final int densityDpi;

    private DisplayProfile(int mode, int width, int height, int densityDpi) {
        this.mode = mode;
        this.width = width;
        this.height = height;
        this.densityDpi = densityDpi;
    }

    public static DisplayProfile followMain() {
        return new DisplayProfile(MODE_FOLLOW_MAIN, 0, 0, 0);
    }

    public static DisplayProfile preset(int index) {
        Preset preset = PRESETS[Math.max(0, Math.min(PRESETS.length - 1, index))];
        return new DisplayProfile(MODE_PRESET, preset.width, preset.height, preset.densityDpi);
    }

    public static DisplayProfile custom(int width, int height, int densityDpi) {
        return new DisplayProfile(MODE_CUSTOM, clampSize(width), clampSize(height), clampDpi(densityDpi));
    }

    public int getMode() {
        return mode;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public int getDensityDpi() {
        return densityDpi;
    }

    public boolean isFollowMain() {
        return mode == MODE_FOLLOW_MAIN;
    }

    // 用户可见的档位名：跟随主屏 / 1280×720@240 / 自定义
    public String label() {
        return switch (mode) {
            case MODE_PRESET -> width + "×" + height + "@" + densityDpi;
            case MODE_CUSTOM -> "自定义 " + width + "×" + height + "@" + densityDpi;
            default -> "跟随主屏";
        };
    }

    // 解析实际建屏参数：跟随主屏取主屏值，预设/自定义取自身值（非法值回退主屏）
    public Resolution resolve(int mainWidth, int mainHeight, int mainDensityDpi) {
        int fallbackWidth = clampSize(mainWidth);
        int fallbackHeight = clampSize(mainHeight);
        int fallbackDpi = clampDpi(mainDensityDpi);
        if (mode == MODE_FOLLOW_MAIN) {
            return new Resolution(fallbackWidth, fallbackHeight, fallbackDpi);
        }
        if (width <= 0 || height <= 0) {
            return new Resolution(fallbackWidth, fallbackHeight, fallbackDpi);
        }
        return new Resolution(width, height, densityDpi <= 0 ? fallbackDpi : densityDpi);
    }

    // 屏池键：只由「参数档位 + flags 预设」决定，不掺主屏当前尺寸/旋转、也不掺是否销毁内容。
    // 主屏尺寸变化由 DisplaySession.syncGeometry() 的 resize 处理；并发屏的槽位由屏池分配。
    public String poolKey(int flagsPreset) {
        return "mode=" + mode + "|" + width + "x" + height + "@" + densityDpi
                + "|flags=" + flagsPreset;
    }

    public String toJson() {
        JsonObject object = new JsonObject();
        object.addProperty("mode", mode);
        object.addProperty("width", width);
        object.addProperty("height", height);
        object.addProperty("dpi", densityDpi);
        return object.toString();
    }

    // 解析设置/任务代码里的字符串：空串与非法内容都回退「跟随主屏」，保证旧存档行为不变
    public static DisplayProfile fromJson(String json) {
        if (json == null || json.isEmpty()) return followMain();
        try {
            JsonObject object = JsonParser.parseString(json).getAsJsonObject();
            int mode = object.has("mode") ? object.get("mode").getAsInt() : MODE_FOLLOW_MAIN;
            int width = object.has("width") ? object.get("width").getAsInt() : 0;
            int height = object.has("height") ? object.get("height").getAsInt() : 0;
            int dpi = object.has("dpi") ? object.get("dpi").getAsInt() : 0;
            if (mode == MODE_FOLLOW_MAIN) return followMain();
            if (mode == MODE_PRESET || mode == MODE_CUSTOM) {
                return new DisplayProfile(mode, clampSize(width), clampSize(height), clampDpi(dpi));
            }
        } catch (Throwable ignored) {
        }
        return followMain();
    }

    private static int clampSize(int value) {
        return Math.max(MIN_SIZE, Math.min(MAX_SIZE, value));
    }

    private static int clampDpi(int value) {
        return Math.max(MIN_DPI, Math.min(MAX_DPI, value));
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) return true;
        if (!(object instanceof DisplayProfile other)) return false;
        return mode == other.mode && width == other.width && height == other.height && densityDpi == other.densityDpi;
    }

    @Override
    public int hashCode() {
        return ((mode * 31 + width) * 31 + height) * 31 + densityDpi;
    }
}
