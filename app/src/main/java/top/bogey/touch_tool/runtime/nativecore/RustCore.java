package top.bogey.touch_tool.runtime.nativecore;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/** 按首次使用加载。构建时可省略原生库，加载失败或能力不足时不进入原生执行。 */
public final class RustCore {
    public static volatile boolean RUST_CORE = true;
    public static volatile boolean DIAGNOSTICS = false;
    private static final AtomicLong CALLS = new AtomicLong();
    private static final AtomicLong BYTES = new AtomicLong();
    private static final AtomicLong TIME = new AtomicLong();
    private static final RustCapabilities NONE = new RustCapabilities(0, 0);

    private RustCore() {}

    private static class Loader {
        static final RustCapabilities CAPABILITIES = load("touch_core");
    }

    // 只把协议与功能自检通过的库公布给调用者。
    static RustCapabilities load(String name) {
        try {
            System.loadLibrary(name);
            RustCapabilities result = new RustCapabilities((int) RustBridge.version(), RustBridge.features());
            if (!result.supports(RustCapabilities.HANDLES | RustCapabilities.ARRAYS | RustCapabilities.SNAPSHOTS)
                    || RustBridge.ping(42) != (Long.rotateLeft(42, 11) ^ 0x544352)) return NONE;
            try (RustHandle probe = new RustHandle(RustBridge.create(42))) {
                return probe.seed() == 42 ? result : NONE;
            }
        } catch (LinkageError | SecurityException | RustError e) {
            return NONE;
        }
    }

    public static RustCapabilities capabilities() {
        return RUST_CORE ? Loader.CAPABILITIES : NONE;
    }

    public static boolean isAvailable() { return capabilities().supports(0); }

    static void require(long feature) {
        if (!capabilities().supports(feature)) throw new RustError(RustError.UNAVAILABLE, "原生能力不可用");
    }

    // 关闭新调用不影响已取得句柄的收尾。诊断关闭时不读时钟、不更新全局计数。
    static long call(String operation, long bytes, LongSupplier function) {
        boolean trace = DIAGNOSTICS;
        long start = trace ? System.nanoTime() : 0;
        try {
            return RustError.check(function.getAsLong(), operation);
        } finally {
            if (trace) {
                TIME.addAndGet(System.nanoTime() - start);
                BYTES.addAndGet(bytes);
                CALLS.incrementAndGet();
            }
        }
    }

    /** 仅统计 Rust 分配器请求的字节数。峰值、分配、释放、次数均从库加载时累计。 */
    public record Allocations(long liveBytes, long peakBytes, long allocatedBytes, long freedBytes, long allocs) {}

    // 不将采样本身计入业务 JNI 诊断。常规构建不启用分配器挂钩，以负数表示无数据。
    public static Allocations allocations() {
        if (!capabilities().supports(RustCapabilities.ALLOCATIONS))
            return new Allocations(-1, -1, -1, -1, -1);
        long[] result = new long[5];
        RustError.check(RustBridge.allocations(result), "读取分配统计");
        return new Allocations(result[0], result[1], result[2], result[3], result[4]);
    }

    public static long jniCalls() { return CALLS.get(); }
    public static long transferBytes() { return BYTES.get(); }
    public static long jniNanos() { return TIME.get(); }
    public static long activeHandles() {
        return Loader.CAPABILITIES.supports(RustCapabilities.HANDLES)
                ? RustError.check(RustBridge.live(), "统计存活句柄") : 0;
    }

    public static RustHandle open(long seed) {
        require(RustCapabilities.HANDLES);
        return new RustHandle(call("touch-bridge/create", 0, () -> RustBridge.create(seed)));
    }

    public static long[] copy(long[] values) {
        if (values == null) return null;
        require(RustCapabilities.ARRAYS);
        if (values.length > RustBuffer.LIMIT / 8) throw new RustError(RustError.BOUNDS, "批量长度");
        long[] result = new long[values.length];
        call("touch-bridge/copyLongs", 16L * values.length, () -> RustBridge.copyLongs(values, result));
        return result;
    }

    public static byte[] decode(byte[] frame) {
        require(RustCapabilities.SNAPSHOTS);
        byte[] data = new byte[RustBuffer.size(frame)];
        call("touch-bridge/copyFrame", (long) frame.length + data.length, () -> RustBridge.copyFrame(frame, data));
        return data;
    }

    public static String echo(String text) {
        if (text == null) return null;
        return new String(decode(RustBuffer.encode(text.getBytes(StandardCharsets.UTF_8))), StandardCharsets.UTF_8);
    }
}
