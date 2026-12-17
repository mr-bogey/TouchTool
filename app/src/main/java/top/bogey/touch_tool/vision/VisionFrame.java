package top.bogey.touch_tool.vision;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Build;

import top.bogey.touch_tool.utils.DisplayUtil;

// 同色域帧直接借用原图。色域不同只转换需要的矩形，借用期间工作位图不在池中。
final class VisionFrame implements AutoCloseable {
    private static final int MAX_BYTES = 20 * 1024 * 1024;
    private static Bitmap idle;
    private static int generation;
    private final Bitmap source;
    private final boolean ownSource;
    private final boolean convert;
    private Bitmap scratch;
    private int epoch;

    VisionFrame(Bitmap input, boolean normalize) {
        source = DisplayUtil.ensureArgb8888(input);
        ownSource = source != input;
        convert = normalize && source != null && Build.VERSION.SDK_INT >= 26 && source.getColorSpace() != null
                && !source.getColorSpace().isSrgb();
    }

    // 两边同为 P3 时保留原始数值，避免双重转换改变细节和临界分数。
    static boolean needsNormalization(Bitmap image, Bitmap template) {
        return Build.VERSION.SDK_INT >= 26 &&
                !java.util.Objects.equals(image.getColorSpace(), template.getColorSpace());
    }

    // 返回数据及数据中的实际起点。命中坐标仍由调用方按原始区域还原。
    record Region(Bitmap image, int x, int y, int width, int height) {}

    Region region(Rect bounds) {
        if (source == null || source.isRecycled()) return null;
        int w = bounds.width(), h = bounds.height();
        if (!convert) return new Region(source, bounds.left, bounds.top, w, h);
        if (scratch == null || scratch.getWidth() != w || scratch.getHeight() != h) {
            releaseScratch();
            synchronized (VisionFrame.class) {
                epoch = generation;
                if (idle != null && idle.getWidth() == w && idle.getHeight() == h) {
                    scratch = idle;
                    idle = null;
                }
            }
            if (scratch == null) scratch = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        }
        // 透明像素不得与上次留下的内容混合。Canvas 会将来源色域转换到 sRGB。
        if (source.hasAlpha()) scratch.eraseColor(0);
        new Canvas(scratch).drawBitmap(source, bounds, new Rect(0, 0, w, h), null);
        return new Region(scratch, 0, 0, w, h);
    }

    // 内存回收后，旧代在途帧不再放回池。
    static synchronized void trim() {
        generation++;
        if (idle != null) idle.recycle();
        idle = null;
    }

    private void releaseScratch() {
        if (scratch == null) return;
        synchronized (VisionFrame.class) {
            if (epoch == generation && scratch.getAllocationByteCount() <= MAX_BYTES) {
                if (idle != null) idle.recycle();
                idle = scratch;
            } else {
                scratch.recycle();
            }
            scratch = null;
        }
    }

    // 只释放本帧创建的副本，外部截图可能还有其他并发读者。
    @Override public void close() {
        releaseScratch();
        if (ownSource && source != null) source.recycle();
    }
}
