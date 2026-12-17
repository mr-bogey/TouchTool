package top.bogey.touch_tool.runtime.nativecore;

/** 唯一 JNI 入口。原生方法使用标准静态符号，保留包名和方法名。 */
final class RustBridge {
    private RustBridge() {}

    static native long version();
    static native long features();
    static native long ping(long value);
    static native long create(long seed);
    static native long read(long handle);
    static native long close(long handle);
    static native long live();
    static native long compile(byte[] frame, long[] diagnostic);
    static native long retainedBytes(long plan);
    static native long start(long plan, int action);
    static native long advance(long run, int budget, long[] event);
    static native long resumeChecked(long run, long requestStep, int nextAction);
    static native long signal(long run, int command);
    static native long frames(long[] table, int entry);
    static native long fork(long parent, long ticket, int branch);
    static native long cancel(long run);
    static native long dispatch(long run, long ticket, int edge, long[] out);
    static native long control(long run, long ticket, int edge, int from, int to, int step, long[] out);
    static native long traceSize(long run);
    static native long trace(long run, long[] output);
    static native long copyFrame(byte[] frame, byte[] output);
    static native long copyLongs(long[] input, long[] output);
    // 仅 -Pr0Benchmark=true 时包含原生实现。
    static native long allocations(long[] output);
    static native long measure(int op, int n, long[] input, long[] out);
}
