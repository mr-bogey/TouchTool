package top.bogey.touch_tool.service.capture;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * 把 ImageReader 的一帧 RGBA 数据按行压紧到目标数组。
 *
 * <p>ImageReader 的 rowStride 可能带行尾 padding（rowStride &gt; width * pixelStride），
 * 逐像素解包再 setPixels 在 1080p 上要循环约 260 万次；这里按行整块搬运、只去掉行尾 padding，
 * 最后交给 Bitmap.copyPixelsFromBuffer 一次性写满，实测可降一个数量级。</p>
 *
 * <p>纯 Java（只用 {@link ByteBuffer}），JVM 单测可直接构造带 padding 的缓冲。</p>
 */
public final class RgbaImagePacker {

    private RgbaImagePacker() {
    }

    /**
     * 把 src 中 width×height 个像素按行压紧写入 dst。
     *
     * @param src         源数据，从当前位置开始读；调用方负责 rewind
     * @param width       像素宽
     * @param height      像素高
     * @param pixelStride 每像素字节数（RGBA_8888 为 4）
     * @param rowStride   每行字节数（含行尾 padding）
     * @param dst         目标数组，长度至少 width * pixelStride * height
     * @return 实际填满的字节数；参数非法或 dst 容量不足返回 0；源数据不足时按可用字节复制、
     * 剩余补 0 后返回完整长度
     */
    public static int pack(ByteBuffer src, int width, int height, int pixelStride, int rowStride, byte[] dst) {
        if (src == null || dst == null) return 0;
        if (width <= 0 || height <= 0 || pixelStride <= 0 || rowStride <= 0) return 0;
        long rowBytesLong = (long) width * pixelStride;
        if (rowBytesLong > Integer.MAX_VALUE) return 0;
        int rowBytes = (int) rowBytesLong;
        long needLong = rowBytesLong * height;
        if (needLong > dst.length || needLong > Integer.MAX_VALUE) return 0;
        int need = (int) needLong;

        int written = 0;
        for (int y = 0; y < height; y++) {
            int remaining = src.remaining();
            if (remaining <= 0) break;
            int len = Math.min(rowStride, remaining);
            int copy = Math.min(len, rowBytes);
            if (copy > 0) {
                src.get(dst, written, copy);
            }
            int start = written;
            written += rowBytes;
            if (copy < rowBytes) {
                // 末行不带 padding 或缓冲被截断：本行剩余补 0，后续行在循环外统一补 0
                Arrays.fill(dst, start + copy, written, (byte) 0);
                break;
            }
            int skip = len - copy;
            if (skip > 0) {
                src.position(src.position() + skip);
            }
        }
        if (written < need) {
            Arrays.fill(dst, written, need, (byte) 0);
            written = need;
        }
        return written;
    }
}
