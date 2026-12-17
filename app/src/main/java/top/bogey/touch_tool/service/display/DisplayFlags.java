package top.bogey.touch_tool.service.display;

// 虚拟屏 flags（A4）：数值与 DisplayManager 里的隐藏常量一一对应。
// 部分系统编译 SDK 没有公开 TRUSTED/OWN_FOCUS 等常量名，这里用数值自行拼装，不引用 SDK 常量。
// 只提供 3 个预设（兼容/默认/独占），不做自由勾选，避免组合爆炸难排障。
public final class DisplayFlags {
    public static final int PUBLIC = 1;
    public static final int OWN_CONTENT_ONLY = 1 << 3;
    public static final int SUPPORTS_TOUCH = 1 << 6;
    public static final int ROTATES_WITH_CONTENT = 1 << 7;
    public static final int DESTROY_CONTENT_ON_REMOVAL = 1 << 8;
    public static final int TRUSTED = 1 << 10;
    public static final int OWN_DISPLAY_GROUP = 1 << 11;
    public static final int ALWAYS_UNLOCKED = 1 << 12;
    public static final int TOUCH_FEEDBACK_DISABLED = 1 << 13;
    public static final int OWN_FOCUS = 1 << 14;
    public static final int STEAL_TOP_FOCUS_DISABLED = 1 << 16;

    // 预设：设置页只在这三档之间切换，误配时一键恢复默认
    public static final int PRESET_COMPAT = 0;
    public static final int PRESET_DEFAULT = 1;
    public static final int PRESET_EXCLUSIVE = 2;

    private DisplayFlags() {
    }

    public static String presetName(int preset) {
        return switch (preset) {
            case PRESET_COMPAT -> "兼容（去 TRUSTED/OWN_FOCUS）";
            case PRESET_EXCLUSIVE -> "独占（OWN_FOCUS + 不抢焦点）";
            default -> "默认";
        };
    }

    public static int clampPreset(int preset) {
        return Math.max(PRESET_COMPAT, Math.min(PRESET_EXCLUSIVE, preset));
    }

    // 默认预设 + 销毁内容：沿用旧行为（保留原有方法签名，供既有调用与单测使用）
    public static int of(int sdk, boolean trusted) {
        return of(sdk, trusted, PRESET_DEFAULT, true);
    }

    // 按系统版本、是否可信、flags 预设与释放策略拼装 flags（建屏时定死，运行中改不了）
    public static int of(int sdk, boolean trusted, int preset, boolean destroyContent) {
        // 固定方向：不带 ROTATES_WITH_CONTENT，虚拟屏保持建屏尺寸（跟随主屏），
        // 应用请求横屏时由系统在屏内旋转窗口，避免虚拟屏被转成横屏后 ImageReader 帧只剩局部内容
        int flags = PUBLIC | OWN_CONTENT_ONLY | SUPPORTS_TOUCH;
        if (destroyContent) flags |= DESTROY_CONTENT_ON_REMOVAL;
        if (sdk >= 33) {
            flags |= TOUCH_FEEDBACK_DISABLED;
        } else {
            // 33 以下没有这些位，按旧行为直接返回
            return flags;
        }
        switch (clampPreset(preset)) {
            case PRESET_COMPAT -> {
                // 兼容：完全去掉 TRUSTED/OWN_FOCUS 相关位，适合部分 ROM 抢焦点导致主屏无响应的机器
            }
            case PRESET_EXCLUSIVE -> {
                if (trusted) flags |= TRUSTED | OWN_DISPLAY_GROUP | ALWAYS_UNLOCKED;
                // 独占：始终加独立焦点与「不抢焦点」，即使系统版本判定不同也交给系统忽略未知位
                flags |= OWN_FOCUS | STEAL_TOP_FOCUS_DISABLED;
            }
            default -> {
                if (trusted) flags |= TRUSTED | OWN_DISPLAY_GROUP | ALWAYS_UNLOCKED;
                if (sdk >= 34 && trusted) flags |= OWN_FOCUS | STEAL_TOP_FOCUS_DISABLED;
            }
        }
        return flags;
    }
}
