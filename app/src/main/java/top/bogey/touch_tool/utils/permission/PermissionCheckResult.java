package top.bogey.touch_tool.utils.permission;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 必要权限自检结果：整体状态码 + 逐项状态 + 缺失清单。
 * 纯逻辑类，不引 Android 类，便于单测与后续复用。
 */
public final class PermissionCheckResult {
    // 整体状态码：0 必要权限均已授予，1 存在未授予的必要权限
    public static final int CODE_OK = 0;
    public static final int CODE_MISSING = 1;

    // 单项状态码：0 已授予，1 未授予
    public static final int STATE_GRANTED = 0;
    public static final int STATE_DENIED = 1;

    // 检测项类型
    public enum Type {
        ACCESSIBILITY, NOTIFICATION, OVERLAY, ALL_FILES, APP_LIST
    }

    // 单项结果：类型、是否已授予、标题与说明（资源 id）
    public record Item(Type type, boolean granted, int titleRes, int descRes) {
        public int state() {
            return granted ? STATE_GRANTED : STATE_DENIED;
        }
    }

    private final List<Item> items;
    private final List<Item> missing;
    private final int code;

    private PermissionCheckResult(List<Item> items) {
        this.items = Collections.unmodifiableList(new ArrayList<>(items));
        List<Item> missingItems = new ArrayList<>();
        for (Item item : items) {
            if (!item.granted()) missingItems.add(item);
        }
        this.missing = Collections.unmodifiableList(missingItems);
        this.code = missingItems.isEmpty() ? CODE_OK : CODE_MISSING;
    }

    public static PermissionCheckResult of(List<Item> items) {
        return new PermissionCheckResult(items);
    }

    public boolean isAllGranted() {
        return code == CODE_OK;
    }

    public int getCode() {
        return code;
    }

    public List<Item> getItems() {
        return items;
    }

    public List<Item> getMissing() {
        return missing;
    }

    public int grantedCount() {
        return items.size() - missing.size();
    }
}
