package top.bogey.touch_tool.runtime.adapter;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.app.MoveAppDisplayAction;
import top.bogey.touch_tool.bean.action.file.CopyFileAction;
import top.bogey.touch_tool.bean.action.image.CropImageAction;
import top.bogey.touch_tool.bean.action.network.WebSocketCloseAction;
import top.bogey.touch_tool.bean.action.normal.LoggerAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.point.TouchAction;
import top.bogey.touch_tool.bean.action.string.ReadScreenTextAction;
import top.bogey.touch_tool.bean.action.system.SendToastAction;
import top.bogey.touch_tool.bean.action.task.SwitchTaskAction;
import top.bogey.touch_tool.bean.pin.Pin;

/** 仅收录已拆分为独立业务方法的卡片。其它卡片继续由完整 Java 任务处理。 */
public enum ActionAdapters {
    SYSTEM_MESSAGE(ActionType.SEND_TOAST, SendToastAction.class, 4),
    EXPLICIT_LOG(ActionType.LOG, LoggerAction.class, 7),
    ACCESSIBILITY(ActionType.TOUCH, TouchAction.class, 5),
    DISPLAY(ActionType.MOVE_APP_DISPLAY, MoveAppDisplayAction.class, 6),
    FILE(ActionType.COPY_FILE, CopyFileAction.class, 4),
    NETWORK(ActionType.WS_CLOSE, WebSocketCloseAction.class, 5),
    TASK(ActionType.SWITCH_TASK, SwitchTaskAction.class, 4),
    IMAGE(ActionType.CROP_IMAGE, CropImageAction.class, 6),
    SCREEN_TEXT(ActionType.READ_SCREEN_TEXT, ReadScreenTextAction.class, 3);

    private static final ActionAdapters[] TABLE = new ActionAdapters[ActionType.values().length];
    static {
        for (ActionAdapters adapter : values()) TABLE[adapter.type.ordinal()] = adapter;
    }

    public final ActionType type;
    public final Class<? extends BusinessAction> implementation;
    public final int pins;

    ActionAdapters(ActionType type, Class<? extends BusinessAction> implementation, int pins) {
        this.type = type;
        this.implementation = implementation;
        this.pins = pins;
    }

    // 版本不匹配、派生业务及动态输入均保留旧路径，不按子类兼容关系放行。
    public static ActionAdapters find(Action action) {
        ActionAdapters adapter = TABLE[action.getType().ordinal()];
        return adapter != null && action.getClass() == adapter.implementation ? adapter : null;
    }

    // 仅已登记的出口可以跨边界推进。此阶段只迁移执行连线，数据依赖仍属于整任务兼容路径。
    public Pin invalidPin(ExecuteAction action) {
        if (action.getPins().size() != pins || action.getInPin() != action.getPins().get(0)
                || action.getOutPin() != action.getPins().get(1)) return action.getInPin();
        for (int i = 2; i < pins; i++) {
            Pin pin = action.getPins().get(i);
            if (this == DISPLAY && i == 5) {
                if (!pin.isOut() || !pin.isVertical()) return pin;
            } else if (pin.isLinked() || pin.isVertical()) return pin;
        }
        return null;
    }
}
