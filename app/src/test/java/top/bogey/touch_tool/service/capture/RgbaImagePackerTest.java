package top.bogey.touch_tool.service.capture;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.ByteBuffer;

// 截图行填充压紧：按行去掉 rowStride 尾部 padding，末行/截断时补 0，参数非法或容量不足返回 0。
public class RgbaImagePackerTest {

    private static ByteBuffer buffer(int... values) {
        ByteBuffer buffer = ByteBuffer.allocate(values.length);
        for (int value : values) {
            buffer.put((byte) value);
        }
        buffer.flip();
        return buffer;
    }

    private static byte[] array(int... values) {
        byte[] bytes = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            bytes[i] = (byte) values[i];
        }
        return bytes;
    }

    @Test
    public void keepsDataWhenRowHasNoPadding() {
        // width=2, height=2, pixelStride=4, rowStride=8（无 padding）
        ByteBuffer src = buffer(1, 2, 3, 4, 5, 6, 7, 8, 11, 12, 13, 14, 15, 16, 17, 18);
        byte[] dst = new byte[16];

        int packed = RgbaImagePacker.pack(src, 2, 2, 4, 8, dst);

        assertEquals(16, packed);
        assertArrayEquals(array(1, 2, 3, 4, 5, 6, 7, 8, 11, 12, 13, 14, 15, 16, 17, 18), dst);
    }

    @Test
    public void removesRowPadding() {
        // width=2, height=2, rowStride=12（每行尾部 4 字节 padding）
        ByteBuffer src = buffer(
                1, 2, 3, 4, 5, 6, 7, 8, 9, 9, 9, 9,
                11, 12, 13, 14, 15, 16, 17, 18, 9, 9, 9, 9);
        byte[] dst = new byte[16];

        int packed = RgbaImagePacker.pack(src, 2, 2, 4, 12, dst);

        assertEquals(16, packed);
        assertArrayEquals(array(1, 2, 3, 4, 5, 6, 7, 8, 11, 12, 13, 14, 15, 16, 17, 18), dst);
    }

    @Test
    public void handlesLastRowWithoutPadding() {
        // 末行不带尾部 padding：row0 12 字节 + row1 8 字节
        ByteBuffer src = buffer(
                1, 2, 3, 4, 5, 6, 7, 8, 9, 9, 9, 9,
                11, 12, 13, 14, 15, 16, 17, 18);
        byte[] dst = new byte[16];

        int packed = RgbaImagePacker.pack(src, 2, 2, 4, 12, dst);

        assertEquals(16, packed);
        assertArrayEquals(array(1, 2, 3, 4, 5, 6, 7, 8, 11, 12, 13, 14, 15, 16, 17, 18), dst);
    }

    @Test
    public void padsTruncatedBufferWithZero() {
        // 只给第一行，第二行缺失：按可用字节复制并补 0，避免旧数据造成花屏
        ByteBuffer src = buffer(1, 2, 3, 4, 5, 6, 7, 8, 9, 9, 9, 9);
        byte[] dst = new byte[16];
        java.util.Arrays.fill(dst, (byte) 0x7F);

        int packed = RgbaImagePacker.pack(src, 2, 2, 4, 12, dst);

        assertEquals(16, packed);
        assertArrayEquals(array(1, 2, 3, 4, 5, 6, 7, 8, 0, 0, 0, 0, 0, 0, 0, 0), dst);
    }

    @Test
    public void rejectsInvalidArgumentsAndSmallDestination() {
        ByteBuffer src = buffer(1, 2, 3, 4, 5, 6, 7, 8);

        assertEquals(0, RgbaImagePacker.pack(null, 2, 1, 4, 8, new byte[8]));
        assertEquals(0, RgbaImagePacker.pack(src, 0, 1, 4, 8, new byte[8]));
        assertEquals(0, RgbaImagePacker.pack(src, 2, 1, 0, 8, new byte[8]));
        assertEquals(0, RgbaImagePacker.pack(src, 2, 1, 4, 0, new byte[8]));
        assertEquals(0, RgbaImagePacker.pack(src, 2, 1, 4, 8, new byte[7]));
    }
}
