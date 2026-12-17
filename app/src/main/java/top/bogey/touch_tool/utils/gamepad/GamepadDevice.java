package top.bogey.touch_tool.utils.gamepad;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

/**
 * 手柄设备快照。descriptor 是系统给的稳定标识（同一只柄重连后不变），运行时才换成 deviceId。
 * 只做数据载体，不持有 InputDevice 引用，避免把系统对象带进任务线程。
 */
public record GamepadDevice(int id, String descriptor, String name) {

    public String displayName() {
        return name == null || name.isEmpty() ? "" : name;
    }

    // 同一只柄：优先比 descriptor（descriptor 缺失时退回名称）
    public boolean sameDevice(@Nullable GamepadDevice other) {
        if (other == null) return false;
        if (descriptor != null && !descriptor.isEmpty() && other.descriptor != null && !other.descriptor.isEmpty()) {
            return Objects.equals(descriptor, other.descriptor);
        }
        return Objects.equals(name, other.name);
    }

    @NonNull
    @Override
    public String toString() {
        return displayName() + "#" + id;
    }
}
