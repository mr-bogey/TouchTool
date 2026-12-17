package top.bogey.touch_tool.utils.event;

import top.bogey.touch_tool.utils.AppLog;

// 应用级事件总线：单例持有 EventEmitter，监听器超限写应用日志
public class EventBus {
    // 无障碍服务连接/断开（无参数）：服务自愈、悬浮窗刷新等可以订阅，替代散点回调
    public final static String EVENT_ACCESSIBILITY_CONNECTED = "accessibility.connected";
    public final static String EVENT_ACCESSIBILITY_DISCONNECTED = "accessibility.disconnected";

    // 任务生命周期（参数：taskId）：长连接/监听类能力在任务结束时据此释放
    public final static String EVENT_TASK_STARTED = "task.started";
    public final static String EVENT_TASK_FINISHED = "task.finished";

    // shell 流式输出（参数：streamId、是否错误流、行文本）与结束（参数：streamId、退出码）
    public final static String EVENT_SHELL_OUTPUT = "shell.output";
    public final static String EVENT_SHELL_EXIT = "shell.exit";

    // 传感器变化（参数：类型序号、float[] 通道值、精度）
    public final static String EVENT_SENSOR_CHANGED = "sensor.changed";

    // 无障碍界面事件（G8，参数：事件类型、包名、eventTime、displayId）：已按类型节流，订阅方只入队不做重活
    public final static String EVENT_A11Y_EVENT = "a11y.event";

    // 无障碍窗口变化（参数：displayId）：虚拟屏上的窗口列表变了，等待/快照类动作据此刷新
    public final static String EVENT_A11Y_WINDOWS_CHANGED = "a11y.windows.changed";

    private static EventEmitter emitter;

    public static EventEmitter get() {
        synchronized (EventBus.class) {
            if (emitter == null) {
                emitter = new EventEmitter();
                emitter.setWarningHandler((event, count) ->
                        AppLog.e("事件", "事件 " + event + " 的监听器数量达到 " + count + "，请检查是否有重复注册"));
            }
            return emitter;
        }
    }

    public static void emit(String event, Object... args) {
        get().emit(event, args);
    }

    public static void emitSticky(String event, Object... args) {
        get().emitSticky(event, args);
    }
}
