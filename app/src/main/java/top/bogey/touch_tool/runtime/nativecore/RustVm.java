package top.bogey.touch_tool.runtime.nativecore;

/** 执行上下文按批推进。已启动实例允许在关闭新启动入口后继续收尾。 */
public final class RustVm {
    public static final int YIELD = 0, REQUEST = 1, WAIT = 2, END = 3,
            PAUSED = 4, STOPPED = 5, ERROR = 6;
    public static final int CONTINUE = 0, PAUSE = 1, STOP = 2;

    /** 等待事件已计入业务步数。steps、ops 自实例启动起累计，动作下标 -1 表示无。 */
    public record Event(int status, int action, long value, long steps, long ops) {}

    private RustVm() {}

    public static RustHandle start(RustHandle plan, int actionIndex) {
        RustCore.require(RustCapabilities.VM | RustCapabilities.TICKET);
        return new RustHandle(RustCore.call("touch-runtime/start", 0, () -> RustBridge.start(plan.key(), actionIndex)));
    }

    // 同一个实例只允许一个推进方。暂停与停止可以由其他线程异步发送。
    public static Event advance(RustHandle run, int budget) {
        long[] fields = new long[5];
        RustCore.call("touch-runtime/advance", 40L, () -> RustBridge.advance(run.key(), budget, fields));
        return new Event((int) fields[0], (int) fields[1], fields[2], fields[3], fields[4]);
    }

    // 只读取上一批本地计算结果，调度线程在下次推进前完成通知。各行动作、变量、值、循环下标。
    public static long[] trace(RustHandle run) {
        int words = Math.toIntExact(RustCore.call("touch-runtime/traceSize", 0, () -> RustBridge.traceSize(run.key())));
        if (words < 0 || words > 4 * 4096 || words % 4 != 0)
            throw new RustError(RustError.BOUNDS, "计算轨迹长度");
        long[] result = new long[words];
        RustCore.call("touch-runtime/trace", words * 8L, () -> RustBridge.trace(run.key(), result));
        return result;
    }

    // 请求编号等于出让时的累计业务步。即便连续两次等待出口相同，也不能复用旧回调。
    public static void resume(RustHandle run, long requestStep, int nextAction) {
        RustCore.call("touch-runtime/resumeChecked", 0, () -> RustBridge.resumeChecked(run.key(), requestStep, nextAction));
    }

    public static void signal(RustHandle run, int signal) {
        RustCore.call("touch-runtime/signal", 0, () -> RustBridge.signal(run.key(), signal));
    }
}
