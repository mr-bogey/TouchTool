package top.bogey.touch_tool.ui.setting;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.display.DisplayFlags;
import top.bogey.touch_tool.service.display.DisplayKeepAlivePolicy;
import top.bogey.touch_tool.service.display.DisplayProfile;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.DisplaySessionPool;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.ThreadUtil;

// 一键导出虚拟屏诊断日志：打包 logcat（虚拟屏等 tag）+ 应用内日志 + 设备/建屏参数，
// 生成 TXT 后拉起系统分享面板，可直接保存到文件管理器或发给开发者。
// 后续新增日志 tag 只需要改 LOG_TAGS 一处。
public final class DisplayDiagnosticsExporter {
    private static final String[] LOG_TAGS = {
            "虚拟屏", "SettingDialog", "WindowedDisplay", "AndroidRuntime"
    };
    private static final String CACHE_DIR = "diagnostics";

    private DisplayDiagnosticsExporter() {
    }

    public static void exportAndShare(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Toast.makeText(activity, R.string.display_export_log_running, Toast.LENGTH_SHORT).show();
        ThreadUtil.execute(() -> {
            String report = buildReport(activity);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
                        .format(new Date());
                Uri uri = AppUtil.writeCacheFile(activity, CACHE_DIR,
                        "touch_tool_display_" + stamp + ".txt",
                        report.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                if (uri == null) {
                    Toast.makeText(activity, R.string.display_export_log_failed, Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_STREAM, uri);
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                Intent chooser = Intent.createChooser(send,
                        activity.getString(R.string.display_export_log));
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(chooser);
            });
        });
    }

    private static String buildReport(Activity activity) {
        StringBuilder builder = new StringBuilder(16 * 1024);
        builder.append("TouchTool 虚拟屏诊断报告\n");
        builder.append("生成时间：").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                .format(new Date())).append('\n');
        builder.append("应用版本：").append(versionName(activity)).append('\n');
        builder.append("设备：").append(Build.MANUFACTURER).append(' ').append(Build.BRAND)
                .append(' ').append(Build.MODEL).append('\n');
        builder.append("系统：Android ").append(Build.VERSION.RELEASE)
                .append("（API ").append(Build.VERSION.SDK_INT).append("）\n");
        builder.append("ROM：").append(Build.DISPLAY).append(" / ").append(Build.FINGERPRINT).append('\n');
        builder.append('\n');

        builder.append("=== 虚拟屏设置 ===\n");
        DisplayProfile profile = DisplayProfile.fromJson(SettingSaver.TASK_DISPLAY_PROFILE.get());
        builder.append("建屏参数：").append(profile.label()).append('\n');
        builder.append("flags 预设：").append(DisplayFlags.presetName(
                DisplayFlags.clampPreset(SettingSaver.TASK_DISPLAY_FLAGS_PRESET.get()))).append('\n');
        int lastFlags = DisplaySession.getLastCreatedFlags();
        builder.append("最近建屏 flags：").append(lastFlags == 0 ? "（本次进程尚未建屏）"
                : "0x" + Integer.toHexString(lastFlags)).append('\n');
        builder.append("最近建屏参数：").append(DisplaySession.getLastCreatedProfile()).append('\n');
        for (DisplaySessionPool.Target target : DisplaySessionPool.getInstance().targets()) {
            builder.append("当前取帧：").append(target.session().frameStatus()).append('\n');
        }
        builder.append("屏生命周期：").append(DisplayKeepAlivePolicy.of(
                SettingSaver.TASK_DISPLAY_KEEP_ALIVE_MODE.get(),
                SettingSaver.TASK_DISPLAY_KEEP_ALIVE_MINUTES.get()).label()).append('\n');
        builder.append("系统虚拟屏数量：").append(
                top.bogey.touch_tool.service.display.DisplayBootstrap.countTouchToolDisplays()).append('\n');
        builder.append("主屏占用超时：").append(SettingSaver.TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT.get())
                .append(" 分钟\n");
        builder.append("切走后自动挪回：")
                .append(SettingSaver.TASK_DISPLAY_AUTO_MOVE_BACK.get() ? "开启" : "关闭").append('\n');
        builder.append("小窗自动收进虚拟屏：")
                .append(SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.get() ? "开启" : "关闭")
                .append("；等待 ").append(SettingSaver.TASK_DISPLAY_SMALL_WINDOW_DELAY.get())
                .append(" 秒\n");
        builder.append("实时预览：").append(SettingSaver.TASK_DISPLAY_PREVIEW.get() ? "开启" : "关闭")
                .append("；点击穿透：")
                .append(SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.get() ? "开启" : "关闭")
                .append('\n');
        builder.append("JPEG 录制：").append(SettingSaver.TASK_DISPLAY_RECORD.get() ? "开启" : "关闭").append('\n');
        builder.append("挂机保活：").append(SettingSaver.TASK_DISPLAY_ACTIVITY_KEEP.get())
                .append("（间隔 ").append(SettingSaver.TASK_DISPLAY_ACTIVITY_KEEP_INTERVAL.get())
                .append(" 分钟）\n");
        builder.append('\n');

        builder.append("=== logcat（最近 4000 行，虚拟屏相关 tag） ===\n");
        ISuperUser superUser = SuperUser.getInstance();
        if (superUser != null && superUser.isValid()) {
            CmdResult result = superUser.runCommand(logcatCommand(), 20);
            String filtered = result != null && result.getResult() ? result.getOutput() : null;
            if (filtered != null && !filtered.isEmpty()) {
                builder.append(filtered).append('\n');
            } else {
                builder.append("（按 tag 过滤为空：部分 ROM 默认屏蔽第三方 logcat，")
                        .append("小米需在开发者选项打开「日志记录器」；尝试 grep 兜底）\n");
                CmdResult grep = superUser.runCommand(
                        "logcat -d -v threadtime -t 4000 | grep -E '"
                                + String.join("|", LOG_TAGS) + "'", 20);
                if (grep != null && grep.getResult() && grep.getOutput() != null
                        && !grep.getOutput().isEmpty()) {
                    builder.append(grep.getOutput()).append('\n');
                } else {
                    builder.append("（grep 兜底仍为空；下面只附系统日志尾部 200 行，")
                            .append("通常不含应用日志，请优先开启 ROM 的日志记录开关）\n");
                    CmdResult all = superUser.runCommand("logcat -d -v threadtime -t 200", 20);
                    if (all != null && all.getResult() && all.getOutput() != null
                            && !all.getOutput().isEmpty()) {
                        builder.append(all.getOutput()).append('\n');
                    } else {
                        builder.append("（系统 logcat 也为空或读取失败）\n");
                    }
                }
            }
        } else {
            builder.append("（Root/Shizuku 未连接，跳过系统 logcat；请看下方应用内日志）\n");
        }
        builder.append('\n');

        builder.append("=== 应用内日志（最近 ").append(AppLog.MAX_COUNT).append(" 条，新→旧） ===\n");
        for (AppLog.Entry entry : AppLog.getLogs()) {
            builder.append(entry.time()).append(" [").append(entry.category()).append("] ")
                    .append(entry.tag()).append(": ").append(entry.message()).append('\n');
        }
        return builder.toString();
    }

    private static String logcatCommand() {
        // -s 只写一次，后面跟全部 tag；AndroidRuntime 只要 E 级别
        return "logcat -d -v threadtime -t 4000 -s "
                + String.join(" ", LOG_TAGS).replace("AndroidRuntime", "AndroidRuntime:E");
    }

    private static String versionName(Activity activity) {
        try {
            android.content.pm.PackageInfo info = activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0);
            return info.versionName + " (" + androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info) + ")";
        } catch (Throwable e) {
            return "未知";
        }
    }
}
