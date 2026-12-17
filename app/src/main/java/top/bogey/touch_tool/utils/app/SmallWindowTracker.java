package top.bogey.touch_tool.utils.app;

import top.bogey.touch_tool.service.display.WindowTaskInfo;

// 小窗状态迁移（P1）：只在「进入 freeform」与「离开 freeform」两个边沿各抛一次事件，
// 停留期间重复查询不会重复触发；纯 Java，方便单测。
public final class SmallWindowTracker {
    public enum Event {
        NONE, ENTER, EXIT
    }

    private String currentPackage;

    public Event update(WindowTaskInfo info) {
        String packageName = freeformPackage(info);
        if (packageName == null) {
            if (currentPackage == null) return Event.NONE;
            currentPackage = null;
            return Event.EXIT;
        }
        if (packageName.equals(currentPackage)) return Event.NONE;
        currentPackage = packageName;
        return Event.ENTER;
    }

    // 服务重连时只建立基线：当前已在小窗也不补触发，避免每次重连都重启任务
    public void reset(WindowTaskInfo info) {
        currentPackage = freeformPackage(info);
    }

    public String getCurrentPackage() {
        return currentPackage;
    }

    public static String freeformPackage(WindowTaskInfo info) {
        if (info == null || !info.isFreeform()) return null;
        String packageName = info.packageName;
        return packageName == null || packageName.isEmpty() ? null : packageName;
    }
}
