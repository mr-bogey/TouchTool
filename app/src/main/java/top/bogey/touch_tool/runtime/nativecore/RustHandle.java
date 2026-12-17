package top.bogey.touch_tool.runtime.nativecore;

import java.util.concurrent.atomic.AtomicLong;

/** 每个实例唯一拥有一个 Rust 登记项。关闭与获取并发时由 Rust 在锁内核验代次。 */
public final class RustHandle implements AutoCloseable {
    private final AtomicLong key;

    RustHandle(long handle) {
        if (handle <= 0) throw new RustError((int) handle, "创建句柄");
        key = new AtomicLong(handle);
    }

    long key() {
        long result = key.get();
        if (result == 0) throw new RustError(RustError.STALE, "句柄已关闭");
        return result;
    }

    // 读取初始化种子，供版本和代次自检。
    public long seed() {
        long id = key();
        return RustCore.call("touch-bridge/read", 0, () -> RustBridge.read(id));
    }

    @Override public void close() {
        long id = key.getAndSet(0);
        if (id == 0) throw new RustError(RustError.STALE, "重复关闭");
        RustCore.call("touch-bridge/close", 0, () -> RustBridge.close(id));
    }
}
