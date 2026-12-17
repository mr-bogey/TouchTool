package top.bogey.touch_tool.utils.gamepad;

/**
 * 归一化后的一次手柄事件快照：任务分发与卡片取值都用它，避免执行时读到后续事件。
 */
public record GamepadEvent(GamepadDevice device, GamepadButton button, Kind kind, Source source,
                           float value, long holdMs, long time) {

    public int triggerType() {
        return kind.ordinal();
    }

    public enum Kind {
        PRESS, RELEASE, LONG_PRESS
    }

    public enum Source {
        KEY, HAT, TRIGGER, STICK
    }
}
