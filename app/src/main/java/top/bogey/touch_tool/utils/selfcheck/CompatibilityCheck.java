package top.bogey.touch_tool.utils.selfcheck;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.display.DisplayBootstrap;
import top.bogey.touch_tool.service.display.DisplayCapability;
import top.bogey.touch_tool.service.display.DisplayFlags;
import top.bogey.touch_tool.service.display.DisplayKeepAlivePolicy;
import top.bogey.touch_tool.service.display.DisplayProfile;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.DisplaySessionPool;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.app.LaunchEntryResolver;

// 兼容性自检（E4）：结果结构化（code/severity/detail），同时输出可粘贴的 JSON；
// 内置「已知 ROM 特征 → 建议 flags 预设」，供用户一键应用（配合 A4）。
public final class CompatibilityCheck {
    // 自检 JSON 用不转义 HTML 的 Gson：报告要直接贴给开发者，不能出现 \u003d 这类转义
    private static final com.google.gson.Gson REPORT_GSON =
            new com.google.gson.GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public enum Severity {
        PASS, WARN, FAIL, SKIP
    }

    public static final class Item {
        public final String code;
        public final String name;
        public final Severity severity;
        public final String detail;

        Item(String code, String name, Severity severity, String detail) {
            this.code = code;
            this.name = name;
            this.severity = severity;
            this.detail = detail;
        }

        public boolean pass() {
            return severity == Severity.PASS || severity == Severity.WARN;
        }
    }

    // 探针返回值：明确给出等级与说明，不再按字符串前缀猜结果
    public static final class CheckResult {
        public final Severity severity;
        public final String detail;

        public CheckResult(Severity severity, String detail) {
            this.severity = severity;
            this.detail = detail;
        }

        public static CheckResult pass(String detail) {
            return new CheckResult(Severity.PASS, detail);
        }

        public static CheckResult warn(String detail) {
            return new CheckResult(Severity.WARN, detail);
        }

        public static CheckResult fail(String detail) {
            return new CheckResult(Severity.FAIL, detail);
        }

        public static CheckResult skip(String detail) {
            return new CheckResult(Severity.SKIP, detail);
        }
    }

    public static final class Report {
        public final List<Item> items = new ArrayList<>();
        public final long time = System.currentTimeMillis();
        // 建议的 flags 预设（A4）：0 兼容 / 1 默认 / 2 独占
        public int suggestedFlagsPreset = DisplayFlags.PRESET_DEFAULT;
        public String suggestion = "";

        public int count(Severity severity) {
            int count = 0;
            for (Item item : items) if (item.severity == severity) count++;
            return count;
        }

        public int passed() {
            int count = 0;
            for (Item item : items) if (item.pass()) count++;
            return count;
        }

        public int failed() {
            return count(Severity.FAIL);
        }

        // 兼容旧调用：纯文本报告（调试用）
        public String toText() {
            StringBuilder builder = new StringBuilder();
            builder.append("TouchTool 兼容性自检 ")
                    .append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date(time)))
                    .append('\n');
            builder.append("设备: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                    .append(" / Android ").append(Build.VERSION.RELEASE)
                    .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
            for (Item item : items) {
                builder.append('[').append(item.severity).append("] ")
                        .append(codeName(item)).append(": ").append(item.detail).append('\n');
            }
            builder.append("结论: ").append(passed()).append(" 项通过 / ").append(failed()).append(" 项失败\n");
            if (!suggestion.isEmpty()) builder.append("建议: ").append(suggestion).append('\n');
            return builder.toString();
        }

        // 结构化报告（E4/TC-E4-01）：自检弹窗、归档文件名 selfcheck_<设备>_<时间>.json
        public String toJson() {
            JsonObject root = new JsonObject();
            root.addProperty("tool", "TouchTool");
            root.addProperty("time", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                    .format(new Date(time)));
            JsonObject device = new JsonObject();
            device.addProperty("manufacturer", Build.MANUFACTURER);
            device.addProperty("brand", Build.BRAND);
            device.addProperty("model", Build.MODEL);
            device.addProperty("product", Build.PRODUCT);
            device.addProperty("release", Build.VERSION.RELEASE);
            device.addProperty("sdk", Build.VERSION.SDK_INT);
            device.addProperty("rom", romTag());
            root.add("device", device);

            JsonArray array = new JsonArray();
            for (Item item : items) {
                JsonObject object = new JsonObject();
                object.addProperty("code", item.code);
                object.addProperty("name", item.name);
                object.addProperty("severity", item.severity.name());
                object.addProperty("detail", item.detail);
                array.add(object);
            }
            root.add("checks", array);

            JsonObject summary = new JsonObject();
            summary.addProperty("pass", count(Severity.PASS));
            summary.addProperty("warn", count(Severity.WARN));
            summary.addProperty("fail", count(Severity.FAIL));
            summary.addProperty("skip", count(Severity.SKIP));
            root.add("summary", summary);
            root.addProperty("suggestedFlagsPreset", suggestedFlagsPreset);
            root.addProperty("suggestion", suggestion);
            return REPORT_GSON.toJson(root);
        }

        private static String codeName(Item item) {
            return item.name + "(" + item.code + ")";
        }
    }

    private CompatibilityCheck() {
    }

    // 一份报告只使用一次连接快照，Root 命令会话与显示助手可能先后就绪。
    record Channel(String name, boolean connected, IDisplayService display) {
        // 不启用时不必等，已选模式只读取现有实例的状态。
        static Channel current() {
            ISuperUser user = SuperUser.getInstance();
            if (user == null || user instanceof SuperUser) return new Channel(null, false, null);
            String name = user instanceof top.bogey.touch_tool.service.super_user.shizuku.ShizukuSuperUser
                    ? "Shizuku" : "Root";
            return new Channel(name, user.isValid(), user.getDisplayService());
        }
    }

    // 只观察已选择的通道，不重复初始化或发起授权。关闭弹窗时停止等待。
    static Channel awaitChannel(Supplier<Channel> current, BooleanSupplier cancelled, long timeoutMs) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (!cancelled.getAsBoolean()) {
            Channel channel = current.get();
            long remaining = deadline - System.nanoTime();
            if (channel.name == null || (channel.connected && channel.display != null) || remaining <= 0) {
                return channel;
            }
            try {
                TimeUnit.NANOSECONDS.sleep(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(50)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return null;
    }

    // 默认入口与设置页使用相同的连接检查。
    public static Report run() {
        return run(() -> false);
    }

    // 后台最多等待 5 秒，未连接按实际状态报告，等待被取消时不建屏、不写报告。
    public static Report run(BooleanSupplier cancelled) {
        Channel channel = awaitChannel(Channel::current, cancelled,
                Looper.myLooper() == Looper.getMainLooper() ? 0 : 5000);
        if (channel == null || cancelled.getAsBoolean()) return null;
        IDisplayService service = channel.display;
        Report report = new Report();
        Context context = MainApplication.getInstance();
        add(report, "android", "Android 版本", () -> Build.VERSION.SDK_INT >= 30
                ? CheckResult.pass("Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")")
                : CheckResult.fail("Android " + Build.VERSION.RELEASE + "，虚拟屏需要 Android 11+"));
        add(report, "a11y", "无障碍服务", () -> {
            MainAccessibilityService accessibility = MainApplication.getInstance().getService();
            return accessibility != null ? CheckResult.pass("已连接") : CheckResult.fail("未连接/未启用");
        });
        add(report, "super_user", "超级用户通道", () -> {
            if (channel.name == null) return CheckResult.fail("未启用");
            return channel.connected ? CheckResult.pass(channel.name + " 已连接")
                    : CheckResult.fail(channel.name + " 未连接，请确认服务已启动并授权后重试。");
        });
        add(report, "display_channel", "虚拟屏能力", () -> {
            if (service == null) return CheckResult.fail("无 Root/Shizuku 显示通道");
            return CheckResult.pass("可用（" + service.getClass().getSimpleName() + "）");
        });
        add(report, "secondary_display", "副屏特性声明", () -> context.getPackageManager()
                .hasSystemFeature(PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS)
                ? CheckResult.pass("已声明")
                : CheckResult.warn("未声明（只作提示，仍可尝试建屏）"));
        add(report, "overlay", "悬浮窗权限", () -> Settings.canDrawOverlays(context)
                ? CheckResult.pass("已授予") : CheckResult.warn("未授予：预览/悬浮窗不可用"));
        if (Build.VERSION.SDK_INT >= 33) {
            add(report, "notification", "通知权限", () -> context.checkSelfPermission(
                    Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                    ? CheckResult.pass("已授予") : CheckResult.warn("未授予"));
        }
        add(report, "launch_entry", "启动入口解析", () -> {
            Intent intent = LaunchEntryResolver.resolve(context, "com.android.settings", null);
            return intent == null ? CheckResult.fail("无法解析 com.android.settings")
                    : CheckResult.pass("com.android.settings 可解析");
        });
        // 接口和服务探测不发送触摸。实际滑动由新建屏上的接收窗口确认。
        add(report, "inject_a11y", "注入通道-无障碍手势", () -> {
            MainAccessibilityService accessibility = MainApplication.getInstance().getService();
            if (accessibility == null) return CheckResult.fail("无障碍服务未连接");
            return CheckResult.pass("服务已连接（按屏手势 API " + (DisplayCapability.isApiSupported() ? "支持" : "降级") + "）");
        });
        add(report, "inject_privileged", "注入通道-特权注入", () -> {
            if (service == null) return CheckResult.skip("无特权通道");
            boolean shizuku = service instanceof top.bogey.touch_tool.service.display.ShizukuDisplayService;
            return CheckResult.pass(shizuku ? "Shizuku 显示服务已连接" : "Root 显示服务已连接");
        });
        add(report, "inject_shell", "注入通道-input -d", () -> {
            if (service == null) return CheckResult.skip("无特权通道");
            try {
                var result = service.runCommand("input --help");
                boolean ok = result != null && result.getResult();
                return ok ? CheckResult.pass("input --help 执行成功") : CheckResult.fail("input 命令不可用");
            } catch (Throwable e) {
                return CheckResult.fail("input 探测异常：" + e.getMessage());
            }
        });
        add(report, "battery_whitelist", "电池优化白名单", () -> {
            try {
                PowerManager powerManager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
                boolean ignoring = powerManager != null
                        && powerManager.isIgnoringBatteryOptimizations(context.getPackageName());
                return ignoring ? CheckResult.pass("已加入") : CheckResult.warn("未加入：长时间挂机可能被系统杀");
            } catch (Throwable e) {
                return CheckResult.warn("无法检测");
            }
        });
        if (cancelled.getAsBoolean()) return null;
        add(report, "display_build", "虚拟屏建屏", () -> displayProbe(report, service));
        if (report.items.stream().noneMatch(item -> "hidden_user_activity".equals(item.code))) {
            addDisplayPolicies(report, 0, -1, -1);
        }
        if (report.items.stream().noneMatch(item -> "display_touch".equals(item.code))) {
            add(report, "display_touch", "虚拟屏滑动实测", () -> CheckResult.skip("未取得测试屏"));
        }
        // 实测首选通道收到完整滑动才能确认定向接口。备用通道与失败原因由实测项说明。
        add(report, "hidden_input_manager", "定向输入接口", () ->
                report.items.stream().anyMatch(item -> "display_touch".equals(item.code) && item.severity == Severity.PASS)
                        ? CheckResult.pass("已通过特权通道向虚拟屏发送滑动。")
                        : CheckResult.skip("未确认特权通道可用，详见「虚拟屏滑动实测」。"));
        if (cancelled.getAsBoolean()) return null;
        add(report, "clipboard", "剪贴板通道", () -> clipboardProbe(service));

        report.suggestedFlagsPreset = suggestFlagsPreset(report);
        report.suggestion = suggestionText(report.suggestedFlagsPreset);
        // E4/§6.11：报告落盘为 selfcheck_<设备>_<时间>.json，同时写 logcat 便于脚本采集
        String json = report.toJson();
        AppLog.d("虚拟屏", "兼容性自检 JSON: " + json);
        try {
            java.io.File dir = new java.io.File(context.getCacheDir(), "selfcheck");
            if (dir.exists() || dir.mkdirs()) {
                String stamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
                        .format(new java.util.Date(report.time));
                java.io.File file = new java.io.File(dir,
                        "selfcheck_" + Build.MODEL + "_" + stamp + ".json");
                try (java.io.FileWriter writer = new java.io.FileWriter(file)) {
                    writer.write(json);
                }
                AppLog.d("虚拟屏", "自检报告已保存：" + file);
            }
        } catch (Throwable e) {
            AppLog.e("虚拟屏", "保存自检报告失败", e);
        }
        return report;
    }

    private static void add(Report report, String code, String name, Probe probe) {
        try {
            CheckResult result = probe.run();
            report.items.add(new Item(code, name, result.severity, result.detail));
        } catch (Throwable e) {
            report.items.add(new Item(code, name, Severity.FAIL, "异常：" + e));
        }
    }

    // 保留原 JSON 检查码。按屏保活只适用于独立显示组，未知结果不推断系统缺少接口。
    static void addDisplayPolicies(Report report, int flags, int keepAwake, int ime) {
        add(report, "hidden_user_activity", "按屏保活", () -> {
            if (flags == 0) return CheckResult.skip("未取得虚拟屏建屏参数");
            if ((flags & DisplayFlags.OWN_DISPLAY_GROUP) == 0) {
                return CheckResult.skip("当前虚拟屏与主屏共用显示组，不单独保活。");
            }
            return switch (keepAwake) {
                case 1 -> CheckResult.pass("正在定期向虚拟屏发送保活请求。");
                case 0 -> CheckResult.warn("按屏保活未运行。若长时间挂机时休眠，请检查「虚拟屏」中的「挂机保活」。");
                default -> CheckResult.skip("显示服务未返回保活状态。");
            };
        });
        add(report, "hidden_ime_policy", "虚拟屏输入法", () -> switch (ime) {
            case 1 -> CheckResult.pass("已确认输入法策略为在虚拟屏显示。");
            case 0 -> CheckResult.warn("系统未将键盘设在虚拟屏，输入文字可改用粘贴。");
            default -> CheckResult.skip(flags == 0 ? "未取得虚拟屏输入法策略"
                    : "无法确认键盘显示位置，输入文字可改用粘贴。");
        });
    }

    // 建屏探针：池里已有在用的屏就复用它（自检不再另建第二块），没有才建一块、测完释放
    private static CheckResult displayProbe(Report report, IDisplayService service) {
        if (service == null) return CheckResult.skip("无显示通道");
        DisplaySessionPool pool = DisplaySessionPool.getInstance();
        DisplaySessionPool.Leased leased = null;
        try {
            DisplayProfile profile = DisplayProfile.fromJson(SettingSaver.TASK_DISPLAY_PROFILE.get());
            int preset = DisplayFlags.clampPreset(SettingSaver.TASK_DISPLAY_FLAGS_PRESET.get());
            leased = pool.acquire(profile, preset, DisplayKeepAlivePolicy.destroy());
            if (leased == null) return CheckResult.fail("建屏失败：屏池已满或特权通道不可用");
            boolean reused = leased.reused;
            DisplaySession session = leased.session;
            // 后面会单独测试 DPI 调整，建屏报告保留滑动实测时的原始密度。
            int initialDpi = session.getDensityDpi();
            String flags = session.getActualFlags() == 0 ? "未知"
                    : String.format("0x%08X", session.getActualFlags());
            addDisplayPolicies(report, session.getActualFlags(),
                    service.getDisplayKeepAwakeState(session.getDisplayId()), session.getImePolicy());
            DisplaySessionPool.Leased probeLease = leased;
            add(report, "display_touch", "虚拟屏滑动实测", () -> DisplayTouchProbe.run(service, probeLease));
            // TC-A1-02：只改 DPI（尺寸不变）也必须真正下发 resizeDisplay。
            // 复用任务正在用的屏时跳过，避免自检改掉任务的尺寸。
            boolean dpiOnly = false;
            if (!reused) {
                dpiOnly = session.resize(session.getWidth(), session.getHeight(),
                        session.getDensityDpi() == 320 ? 240 : 320);
            }
            // TC-E3-01：白名单命令能取到该屏信息（用活动栈 dumpsys，避免 window dumpsys 在部分 ROM 上很慢）
            boolean commandOk = false;
            try {
                CmdResult dump = service.runCommandOnDisplay(session.getDisplayId(),
                        "dumpsys activity activities");
                commandOk = dump != null && dump.getResult();
            } catch (Throwable ignored) {
            }
            return CheckResult.pass((reused ? "复用现有虚拟屏" : "建屏成功")
                    + " displayId=" + session.getDisplayId()
                    + "，参数 " + profile.label() + "，" + session.getWidth() + "×" + session.getHeight()
                    + "@" + initialDpi + "，flags=" + flags
                    + "，DPI-only resize=" + (reused ? "跳过（复用中）" : dpiOnly ? "成功" : "失败")
                    + "，按屏命令=" + (commandOk ? "可用" : "不可用")
                    + "，系统内本应用虚拟屏=" + DisplayBootstrap.countTouchToolDisplays() + " 块");
        } catch (Throwable e) {
            return CheckResult.fail("建屏失败：" + e.getMessage());
        } finally {
            if (leased != null) pool.release(leased);
        }
    }

    private static CheckResult clipboardProbe(IDisplayService service) {
        if (service == null) return CheckResult.skip("无显示通道");
        boolean set = service.setClipboardText("touch_tool_selfcheck");
        String read = service.getClipboardText();
        // Android 13+ 后台进程读剪贴板可能被限制；能设置成功即视为通道可用
        return set
                ? CheckResult.pass("可设置（读回" + (read == null || read.isEmpty() ? "受系统限制" : "=" + read) + "）")
                : CheckResult.fail("不可用（set=false）");
    }

    // 已知 ROM 特征 → 建议预设：建屏失败或厂商常见抢焦点问题时给「兼容」，其余给「默认」
    static int suggestFlagsPreset(Report report) {
        boolean buildFailed = false;
        for (Item item : report.items) {
            if ("display_build".equals(item.code) && item.severity == Severity.FAIL) buildFailed = true;
        }
        if (buildFailed) return DisplayFlags.PRESET_COMPAT;
        String rom = romTag();
        if (rom.contains("huawei") || rom.contains("honor")) return DisplayFlags.PRESET_COMPAT;
        if (rom.contains("xiaomi") && Build.VERSION.SDK_INT >= 34) return DisplayFlags.PRESET_DEFAULT;
        return DisplayFlags.PRESET_DEFAULT;
    }

    private static String suggestionText(int preset) {
        return switch (preset) {
            case DisplayFlags.PRESET_COMPAT -> "建议使用「兼容」flags 预设：当前机型可能在建屏/焦点上有问题，"
                    + "可在本页点「恢复默认 flags」右侧的建议预设一键应用";
            case DisplayFlags.PRESET_EXCLUSIVE -> "建议使用「独占」flags 预设";
            default -> "建议保持「默认」flags 预设；若主屏焦点异常，改选「兼容」";
        };
    }

    static String romTag() {
        String manufacturer = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase(Locale.ROOT);
        String brand = Build.BRAND == null ? "" : Build.BRAND.toLowerCase(Locale.ROOT);
        String product = Build.PRODUCT == null ? "" : Build.PRODUCT.toLowerCase(Locale.ROOT);
        if (manufacturer.contains("xiaomi") || brand.contains("xiaomi") || brand.contains("redmi")
                || brand.contains("poco") || product.contains("hyperos")) return "xiaomi";
        if (manufacturer.contains("huawei") || brand.contains("honor")) return "huawei";
        if (manufacturer.contains("samsung")) return "samsung";
        if (manufacturer.contains("oppo") || manufacturer.contains("realme") || brand.contains("oneplus"))
            return "oppo";
        if (manufacturer.contains("vivo") || brand.contains("iqoo")) return "vivo";
        if (manufacturer.contains("google")) return "google";
        return manufacturer.isEmpty() ? "unknown" : manufacturer;
    }

    private interface Probe {
        CheckResult run() throws Throwable;
    }
}
