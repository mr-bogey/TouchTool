package top.bogey.touch_tool.runtime.engine;

import java.util.concurrent.atomic.AtomicLong;

/** 进程累计值，压测在样本两端取差。活跃数快照表示当前借用的实例，已缓存计划单独统计。 */
public final class EngineDiagnostics {
    private EngineDiagnostics() { }

    public enum Path { JAVA, JAVA_FALLBACK, RUST_VM, RUST_COMPUTE, RUST_FRAMES }

    public record Snapshot(long planHits, long compiles, long activeRuns, long javaRuns, long nativeRuns,
                           long fallbacks, long cachedBytes, long prepareNanos, long compileNanos,
                           long steps, long ops, long errors) { }

    static final AtomicLong HITS = new AtomicLong();
    static final AtomicLong COMPILES = new AtomicLong();
    static final AtomicLong ACTIVE = new AtomicLong();
    static final AtomicLong JAVA = new AtomicLong();
    static final AtomicLong NATIVE = new AtomicLong();
    static final AtomicLong FALLBACK = new AtomicLong();
    static final AtomicLong PREPARE_NS = new AtomicLong();
    static final AtomicLong COMPILE_NS = new AtomicLong();
    static final AtomicLong STEPS = new AtomicLong();
    static final AtomicLong OPS = new AtomicLong();
    static final AtomicLong ERRORS = new AtomicLong();

    // 只记录静态原因、动作类型及标识。不要把异常堆栈或任务值保存在全局诊断字段中。
    static volatile String fallback = "";

    public static String lastFallback() { return fallback; }

    public static Snapshot snapshot() {
        return new Snapshot(HITS.get(), COMPILES.get(), ACTIVE.get(), JAVA.get(), NATIVE.get(),
                FALLBACK.get(), EngineOptions.cachedBytes(), PREPARE_NS.get(), COMPILE_NS.get(),
                STEPS.get(), OPS.get(), ERRORS.get());
    }
}
