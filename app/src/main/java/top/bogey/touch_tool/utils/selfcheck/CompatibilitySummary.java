package top.bogey.touch_tool.utils.selfcheck;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck.Item;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck.Report;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck.Severity;

// 自检概览只调整展示顺序和用语，原始报告保留探测顺序和技术细节。
public final class CompatibilitySummary {
    private CompatibilitySummary() {
    }

    // 同等级按原检测顺序展示，跳过项不能计为通过。
    public static List<Item> ordered(Report report) {
        List<Item> rows = new ArrayList<>(report.items.size());
        for (Severity level : new Severity[]{Severity.FAIL, Severity.WARN, Severity.SKIP, Severity.PASS}) {
            for (Item item : report.items) {
                if (item.severity == level) rows.add(item);
            }
        }
        return rows;
    }

    // 用用户能看到的能力命名，接口名称仍可在原文中查看。
    public static String title(Item item) {
        return switch (item.code) {
            case "hidden_ime_policy" -> "虚拟屏输入法";
            case "hidden_user_activity" -> "按屏保活";
            case "hidden_input_manager" -> "定向输入接口";
            case "inject_a11y" -> "无障碍手势";
            case "inject_privileged" -> "特权输入";
            case "inject_shell" -> "输入命令检测";
            case "launch_entry" -> "系统设置启动入口";
            case "display_build" -> "虚拟屏创建";
            default -> item.name;
        };
    }

    // 简化常见的探测结果，异常和未识别的原因按原文保留。
    public static String detail(Item item) {
        if (item.severity == Severity.WARN) {
            return switch (item.code) {
                case "notification" -> "未授予。如需接收通知，请在系统的应用通知设置中允许通知。";
                case "battery_whitelist" -> item.detail.startsWith("未加入")
                        ? "系统可能中断长时间运行的任务。可在「应用设置」中选择「忽略电量限制」。" : item.detail;
                case "overlay" -> "未授予悬浮窗权限，无法显示预览和悬浮窗。";
                default -> item.detail;
            };
        }
        if (item.severity == Severity.PASS) {
            return switch (item.code) {
                case "launch_entry" -> "已找到系统设置的启动入口";
                case "inject_shell" -> "已读取输入命令帮助";
                case "clipboard" -> item.detail.contains("受系统限制")
                        ? "可写入，系统限制了读取" : "可写入，已读取到内容";
                case "inject_privileged" -> item.detail.startsWith("Shizuku")
                        ? "Shizuku 显示服务已连接" : "Root 显示服务已连接";
                case "display_build" -> item.detail.replace(" displayId=", "，屏幕编号 ")
                        .replaceFirst("，flags=[^，]*", "")
                        .replace("，DPI-only resize=", "。单独调整像素密度")
                        .replace("，按屏命令=", "，按屏命令").replace("，系统内本应用虚拟屏=", "。本应用虚拟屏 ");
                default -> item.detail.replace("RootSuperUser", "Root").replace("ShizukuSuperUser", "Shizuku")
                        .replace("RootDisplayService", "Root").replace("ShizukuDisplayService", "Shizuku");
            };
        }
        return item.detail;
    }
}
