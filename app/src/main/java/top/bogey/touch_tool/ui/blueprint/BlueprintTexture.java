package top.bogey.touch_tool.ui.blueprint;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Picture;
import android.os.Build;

import java.util.ArrayList;

/** 短时复用同一模板的显示像素。不同位置和执行状态始终按动作分别绘制。 */
final class BlueprintTexture {
    static final int MIN_LAYERS = 8;
    // LRU 持有的绘制命令与活跃节点不完全重合，已分配图像单独按画布统一计费。
    static final class Pool {
        static final int LIMIT = 8 * 1024 * 1024;
        private final ArrayList<BlueprintTexture> entries = new ArrayList<>();
        private final Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
        private int bytes;

        int bytes() {
            return bytes;
        }

        void clear() {
            for (BlueprintTexture entry : entries) {
                entry.image = null;
                entry.retired = true;
            }
            entries.clear();
            bytes = 0;
        }
    }

    private final Pool pool;
    private int active;
    private Bitmap image;
    private int allocation;
    private float scale;
    private boolean retired;

    BlueprintTexture(Pool pool) {
        this.pool = pool;
    }

    void attach() {
        active++;
    }

    // 最后一个引用离开即释放。显示列表可能尚在渲染线程中使用该位图，不主动 recycle。
    void detach() {
        if (--active == 0 && image != null) {
            pool.bytes -= allocation;
            pool.entries.remove(this);
            image = null;
        }
    }

    int bytes() {
        return pool.bytes();
    }

    boolean matches(float target) {
        return image != null && scale == target;
    }

    // 只在首次使用的倍率录制，并使用与窗口相同的硬件栅格路径。超预算或变焦时仍绘制矢量。
    boolean draw(Canvas canvas, BlueprintRenderer.Stamp stamp, float target) {
        if (Build.VERSION.SDK_INT < 28 || retired || target < .2f || target > 1 || active < MIN_LAYERS) return false;
        if (image == null) {
            int w = (int) Math.ceil(stamp.width() * target);
            int h = (int) Math.ceil(stamp.height() * target);
            if (4L * w * h + pool.bytes > Pool.LIMIT) return false;
            Picture picture = new Picture();
            Canvas recording = picture.beginRecording(w, h);
            try {
                recording.scale(target, target);
                stamp.drawContent(recording);
            } finally {
                picture.endRecording();
            }
            Bitmap result;
            try {
                result = Bitmap.createBitmap(picture, w, h, Bitmap.Config.HARDWARE);
            } catch (RuntimeException | OutOfMemoryError e) {
                // 部分设备不支持硬件纹理分配。当前模板不再重试，保留完整绘制。
                retired = true;
                return false;
            }
            allocation = result == null ? 0 : Math.max(4 * w * h, result.getAllocationByteCount());
            if (result == null || pool.bytes + allocation > Pool.LIMIT) {
                retired = true;
                return false;
            }
            result.setDensity(Bitmap.DENSITY_NONE);
            pool.entries.add(this);
            pool.bytes += allocation;
            image = result;
            scale = target;
        }
        if (scale != target) return false;
        int save = canvas.save();
        canvas.scale(1 / scale, 1 / scale);
        canvas.drawBitmap(image, 0, 0, pool.filter);
        canvas.restoreToCount(save);
        return true;
    }
}
