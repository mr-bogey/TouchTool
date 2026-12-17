package top.bogey.touch_tool.runtime.nativecore;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** TTCR 外层封包。调用期间传入只读借用，返回数组归调用者独占。 */
public final class RustBuffer {
    static final int MAGIC = 0x52435454;
    static final int HEADER = 16;
    static final int LIMIT = 64 * 1024 * 1024;

    private RustBuffer() {}

    public static byte[] encode(byte[] data) {
        if (data == null || data.length > LIMIT - HEADER) throw new RustError(RustError.BOUNDS, "快照长度");
        return ByteBuffer.allocate(HEADER + data.length).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(MAGIC).putInt(RustCapabilities.VERSION).putInt(HEADER).putInt(data.length)
                .put(data).array();
    }

    // 先在 Java 校验尺寸再分配输出，Rust 收到拷贝后仍独立校验全部字段。
    static int size(byte[] frame) {
        if (frame == null || frame.length < HEADER || frame.length > LIMIT)
            throw new RustError(RustError.BOUNDS, "帧长度");
        ByteBuffer b = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt() != MAGIC || b.getInt() != RustCapabilities.VERSION)
            throw new RustError(RustError.PROTOCOL, "协议版本");
        int offset = b.getInt(), size = b.getInt();
        if (offset < HEADER || size < 0 || size != frame.length - offset)
            throw new RustError(RustError.BOUNDS, "载荷范围");
        return size;
    }
}
