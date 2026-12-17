package top.bogey.touch_tool.utils.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

// 应用启动入口解析：getLaunchIntentForPackage 失败时回退到 MAIN/LAUNCHER 查询，并尽量避开跳板页
public final class LaunchEntryResolver {
    private static final String[] TRAMPOLINE_WORDS = {"splash", "trampoline", "welcome", "loading"};

    private LaunchEntryResolver() {
    }

    public static Intent resolve(Context context, String packageName, String activityClass) {
        if (context == null || packageName == null || packageName.isEmpty()) return null;
        if (activityClass != null && !activityClass.isEmpty()) {
            Intent explicit = new Intent(Intent.ACTION_MAIN);
            explicit.setClassName(packageName, activityClass);
            explicit.addCategory(Intent.CATEGORY_LAUNCHER);
            explicit.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            return explicit;
        }
        PackageManager packageManager = context.getPackageManager();
        Intent launch = packageManager.getLaunchIntentForPackage(packageName);
        if (launch != null) {
            launch.addCategory(Intent.CATEGORY_LAUNCHER);
            return launch;
        }
        Intent query = new Intent(Intent.ACTION_MAIN);
        query.addCategory(Intent.CATEGORY_LAUNCHER);
        query.setPackage(packageName);
        List<ResolveInfo> candidates = new ArrayList<>(packageManager.queryIntentActivities(query, 0));
        if (candidates.isEmpty()) return null;
        Collections.sort(candidates, (left, right) -> Integer.compare(right.priority, left.priority));
        ResolveInfo chosen = candidates.get(0);
        for (ResolveInfo candidate : candidates) {
            if (!isTrampoline(candidate)) {
                chosen = candidate;
                break;
            }
        }
        Intent explicit = new Intent(Intent.ACTION_MAIN);
        explicit.setClassName(chosen.activityInfo.packageName, chosen.activityInfo.name);
        explicit.addCategory(Intent.CATEGORY_LAUNCHER);
        explicit.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return explicit;
    }

    private static boolean isTrampoline(ResolveInfo info) {
        if (info == null || info.activityInfo == null || info.activityInfo.name == null) return false;
        String name = info.activityInfo.name.toLowerCase(Locale.ROOT);
        for (String word : TRAMPOLINE_WORDS) {
            if (name.contains(word)) return true;
        }
        return false;
    }
}
