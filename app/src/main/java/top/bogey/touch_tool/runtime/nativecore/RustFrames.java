package top.bogey.touch_tool.runtime.nativecore;

/** 子任务和并行调度。入口下标来自当前只读表，票据仅在该运行实例的一次派发中有效。 */
public final class RustFrames {
    private RustFrames() {}

    public static final int ACTION = 0, CALL = 1, ENTER = 2, RETURN = 3, PARALLEL = 4, LEAVE = 5, DONE = 6;
    public static final int SEQUENCE = 7, LOOP = 8, BREAK = 9, REPEAT = 10, COMPLETE = 11, CONDITION = 12;
    public record Event(long ticket, int pc, int kind, int caller, int depth, int steps, int current) {}

    public static RustHandle open(long[] table, int entry) {
        RustCore.require(RustCapabilities.FRAMES | RustCapabilities.CONTROL);
        return new RustHandle(RustCore.call("touch-runtime/frames/open", 8L * table.length, () -> RustBridge.frames(table, entry)));
    }

    // 子实例在父任务对应的并行请求未结束时才可领取，重复或过期分支被拒绝。
    public static RustHandle fork(RustHandle parent, long ticket, int branch) {
        return new RustHandle(RustCore.call("touch-runtime/frames/fork", 0, () -> RustBridge.fork(parent.key(), ticket, branch)));
    }

    public static Event dispatch(RustHandle run, long ticket, int edge) {
        long[] data = new long[6];
        RustCore.call("touch-runtime/frames/dispatch", 48, () -> RustBridge.dispatch(run.key(), ticket, edge, data));
        return new Event(data[0], (int) data[1], (int) data[2], (int) data[3], (int) data[4], (int) data[5], 0);
    }

    // 只有首次进入循环时采集三个输入，后续迭代由原生帧持有现场。
    public static Event control(RustHandle run, long ticket, int edge, int from, int to, int step) {
        long[] data = new long[7];
        RustCore.call("touch-runtime/frames/control", 56, () -> RustBridge.control(run.key(), ticket, edge, from, to, step, data));
        return new Event(data[0], (int) data[1], (int) data[2], (int) data[3], (int) data[4],
                (int) data[5], (int) data[6]);
    }

    public static void cancel(RustHandle run) {
        RustCore.call("touch-runtime/frames/cancel", 0, () -> RustBridge.cancel(run.key()));
    }
}
