package top.bogey.touch_tool.runtime.engine;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** 小端顺序写入。所有长度按字节计，文本值额外记录 UTF-16 单元数。 */
final class SnapshotBytes {
    static final int MAX = 64 * 1024 * 1024;
    private byte[] buffer;
    private int size;

    SnapshotBytes(int capacity) {
        buffer = new byte[capacity];
    }

    int size() {
        return size;
    }

    // 使用 long 做加法，避免大字段造成整型溢出。
    private void reserve(long bytes) {
        long end = size + bytes;
        if (end > MAX) throw new IllegalArgumentException("任务快照超过 64 MiB");
        if (end > buffer.length)
            buffer = Arrays.copyOf(buffer, Math.min(MAX, Math.max((int) end, buffer.length * 2)));
    }

    void word(int n) {
        reserve(4);
        buffer[size++] = (byte) n;
        buffer[size++] = (byte) (n >>> 8);
        buffer[size++] = (byte) (n >>> 16);
        buffer[size++] = (byte) (n >>> 24);
    }

    void wide(long n) {
        word((int) n);
        word((int) (n >>> 32));
    }

    // 元数据要求有效 Unicode。ASCII ID 可直接写入，避免为每个 UUID 建临时数组。
    void name(String s) {
        if (s == null || s.isEmpty()) throw new IllegalArgumentException("空标识");
        int n = s.length();
        for (int i = 0; i < n; i++) {
            if (s.charAt(i) < 128) continue;
            if (n > MAX) throw new IllegalArgumentException("标识过长");
            byte[] raw = s.getBytes(StandardCharsets.UTF_8);
            if (!s.equals(new String(raw, StandardCharsets.UTF_8)))
                throw new IllegalArgumentException("非法标识编码");
            word(raw.length);
            append(raw, raw.length);
            return;
        }
        word(n);
        reserve(n);
        for (int i = 0; i < n; i++) buffer[size++] = (byte) s.charAt(i);
    }

    // Java 截取可能产生单独的高、低代理项，不经 UTF-8 中转。
    void text(String s) {
        word(s.length());
        reserve((long) s.length() * 2);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            buffer[size++] = (byte) c;
            buffer[size++] = (byte) (c >>> 8);
        }
    }

    private void append(byte[] data, int count) {
        reserve(count);
        System.arraycopy(data, 0, buffer, size, count);
        size += count;
    }

    // 只在结构和参数都确定后合成一份连续快照。
    static byte[] join(SnapshotBytes... sections) {
        long total = 0;
        for (SnapshotBytes section : sections) total += section.size;
        if (total > MAX) throw new IllegalArgumentException("任务快照超过 64 MiB");
        SnapshotBytes result = new SnapshotBytes((int) total);
        for (SnapshotBytes section : sections) result.append(section.buffer, section.size);
        return result.buffer;
    }
}
