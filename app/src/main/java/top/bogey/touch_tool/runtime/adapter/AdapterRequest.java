package top.bogey.touch_tool.runtime.adapter;

import java.util.function.Consumer;

/**
 * 一个运行中的一次请求。只有持有该对象的调度线程可以取走结果并恢复 VM。
 * 即使两次运行的业务步号相同，回调也只能写入创建请求时绑定的实例。
 */
public final class AdapterRequest<T> implements AutoCloseable {
    private final String runId;
    private final long step;
    private final Consumer<T> release;
    private T result;
    private boolean ready;
    private boolean closed;

    public AdapterRequest(String runId, long step, Consumer<T> release) {
        this.runId = runId;
        this.step = step;
        this.release = release;
    }

    // 过期或重复结果只交还资源，不允许回调直接调用 JNI。不得在锁内释放外部资源。
    public boolean complete(String owner, long number, T value) {
        synchronized (this) {
            if (runId.equals(owner) && step == number && !closed && !ready) {
                ready = true;
                result = value;
                return true;
            }
        }
        release.accept(value);
        return false;
    }

    // 只接受当前实例当前步骤的一次交接。未完成或取消的请求不能恢复旧的程序位置。
    public synchronized T take() {
        if (closed || !ready) throw new IllegalStateException("动作请求失效");
        T value = result;
        result = null;
        closed = true;
        return value;
    }

    @Override public void close() {
        T discard;
        synchronized (this) {
            if (closed) return;
            closed = true;
            if (!ready) return;
            discard = result;
            result = null;
        }
        release.accept(discard);
    }
}
