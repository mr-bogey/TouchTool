package top.bogey.touch_tool.runtime.nativecore;

/** 快照载荷为 TTD1，外层 TTCR 只在 JNI 边界生成。 */
public final class RustCompiler {
    private RustCompiler() {}

    // 失败只返回表内位置和问题类别，不把任务正文写进错误日志。
    public static RustHandle compile(byte[] payload) {
        RustCore.require(RustCapabilities.COMPILER);
        byte[] frame = RustBuffer.encode(payload);
        long[] diagnostic = {-1, -1, 0};
        try {
            long id = RustCore.call("touch-compiler/compile", frame.length + 24L, () -> RustBridge.compile(frame, diagnostic));
            return new RustHandle(id);
        } catch (RustError error) {
            if (diagnostic[2] == 0) throw error;
            throw new RustError(error.code(), "计划编译 action=" + diagnostic[0]
                    + " pin=" + diagnostic[1] + " reason=" + diagnostic[2], (int) diagnostic[0], (int) diagnostic[1]);
        }
    }

    // 计划自身和持有的数据，用于 Java 侧缓存淘汰。
    public static long retainedBytes(RustHandle plan) {
        return RustCore.call("touch-compiler/retainedBytes", 0, () -> RustBridge.retainedBytes(plan.key()));
    }
}
