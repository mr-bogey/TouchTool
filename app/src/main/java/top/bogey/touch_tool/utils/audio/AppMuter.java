package top.bogey.touch_tool.utils.audio;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.utils.AppLog;

// 只恢复本工具接管的 PLAY_AUDIO。写入前同步保存原值，进程退出后在通道重连时重试。
public final class AppMuter {
    private static final String PREFS = "app_muter";
    private static final String KEY_LEDGER = "ledger";
    private static final String[] SYSTEM_PACKAGES = {
            "android", "com.android.systemui", "com.android.settings", "com.android.shell"
    };

    private static final Map<String, String> ORIGINALS = new HashMap<>();
    private static final Set<String> ACTIVE = new HashSet<>();
    private static boolean loaded;

    private AppMuter() {}

    // 旧账本第三列是进程内引用计数，进程重启后一律视为待恢复。
    private static boolean load() {
        if (loaded) return true;
        SharedPreferences preferences = prefs();
        if (preferences == null) return false;
        String ledger = preferences.getString(KEY_LEDGER, "");
        if (ledger != null) {
            for (String line : ledger.split("\n")) {
                String[] parts = line.split("\\|", 3);
                if (parts.length >= 2 && valid(parts[0]) && validMode(parts[1])) {
                    ORIGINALS.put(parts[0], parts[1]);
                }
            }
        }
        loaded = true;
        return true;
    }

    // 同一包重复上报只接管一次。用户原本就禁音时不写入系统。
    public static synchronized void mute(String packageName) {
        if (!valid(packageName) || !load() || ACTIVE.contains(packageName)) return;
        String original = query(packageName);
        if (original == null) {
            AppLog.e("静音", "无法读取声音状态：" + packageName);
            return;
        }
        if ("ignore".equals(original)) {
            if (ORIGINALS.containsKey(packageName)) ACTIVE.add(packageName);
            return;
        }
        ORIGINALS.put(packageName, original);
        if (!persist()) {
            AppLog.e("静音", "无法保存声音原值，跳过静音：" + packageName);
            return;
        }
        if (setMode(packageName, "ignore")) {
            ACTIVE.add(packageName);
            AppLog.d("静音", "已静音 " + packageName);
        } else {
            AppLog.e("静音", "设置静音失败：" + packageName);
            restore(packageName);
        }
    }

    // 只撤销仍为 ignore 的状态，避免覆盖用户随后做出的修改。
    public static synchronized void restore(String packageName) {
        if (!load()) return;
        ACTIVE.remove(packageName);
        String original = ORIGINALS.get(packageName);
        if (original == null) return;
        String current = query(packageName);
        if (current == null || ("ignore".equals(current) && !setMode(packageName, original))) {
            AppLog.e("静音", "恢复 " + packageName + " 失败，保留账本待重试");
            return;
        }
        ORIGINALS.remove(packageName);
        persist();
        AppLog.d("静音", "已恢复 " + packageName + "（" + original + "）");
    }

    // 特权重连可能与新任务重叠，不撤销运行中任务的静音。
    public static synchronized void recover() {
        if (!load()) return;
        for (String name : new HashSet<>(ORIGINALS.keySet())) {
            if (!ACTIVE.contains(name)) restore(name);
        }
    }

    private static boolean setMode(String packageName, String mode) {
        CmdResult result = run("appops set " + packageName + " PLAY_AUDIO " + mode);
        return result != null && result.getResult();
    }

    private static boolean validMode(String mode) {
        return "allow".equals(mode) || "default".equals(mode) || "ignore".equals(mode);
    }

    private static boolean valid(String packageName) {
        if (packageName == null || !packageName.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")) return false;
        Context context = MainApplication.getInstance();
        if (context != null && packageName.equals(context.getPackageName())) return false;
        for (String system : SYSTEM_PACKAGES) {
            if (system.equals(packageName)) return false;
        }
        return true;
    }

    private static String query(String packageName) {
        CmdResult result = run("appops get " + packageName + " PLAY_AUDIO");
        if (result == null || !result.getResult() || result.getOutput() == null) return null;
        String output = result.getOutput();
        int index = output.indexOf("PLAY_AUDIO:");
        if (index < 0) {
            // 没有显式操作时 appops 输出 “No operations. Default mode: allow”
            int mode = output.indexOf("Default mode:");
            if (mode < 0) return null;
            String value = output.substring(mode + "Default mode:".length()).trim().toLowerCase(java.util.Locale.ROOT);
            // 部分 ROM 的 PLAY_AUDIO 默认模式是 allow，显式 default 并不等价。
            return validMode(value) ? value : null;
        }
        String value = output.substring(index + "PLAY_AUDIO:".length()).trim();
        int end = value.indexOf(';');
        if (end > 0) value = value.substring(0, end).trim();
        int space = value.indexOf(' ');
        if (space > 0) value = value.substring(0, space);
        if (value.isEmpty()) return null;
        return validMode(value) ? value : null;
    }

    private static CmdResult run(String command) {
        try {
            top.bogey.touch_tool.service.super_user.ISuperUser instance = SuperUser.getInstance();
            return instance == null ? null : instance.runCommand(command);
        } catch (Throwable e) {
            AppLog.e("静音", "appops 命令失败", e);
            return null;
        }
    }

    // 确认账本已落盘后才允许修改 AppOps。
    private static boolean persist() {
        SharedPreferences preferences = prefs();
        if (preferences == null) return false;
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, String> entry : ORIGINALS.entrySet()) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(entry.getKey()).append('|').append(entry.getValue());
        }
        return preferences.edit().putString(KEY_LEDGER, builder.toString()).commit();
    }

    private static SharedPreferences prefs() {
        Context context = MainApplication.getInstance();
        return context == null ? null : context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
