package top.bogey.touch_tool.ui.blueprint.picker;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;

import java.util.Collections;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.vision.VisionEngine;
import top.bogey.touch_tool.utils.MatchResult;

// 预览仅保留缩略图和屏幕坐标，不把整张截图带回主线程。
record ImagePreviewResult(VisionEngine.Outcome outcome, Bitmap thumbnail, String details) {
    // 预览持有截图租约，使用与卡片相同的色域转换和原始区域坐标。
    static ImagePreviewResult search(Bitmap screen, Bitmap target, VisionEngine.Options params,
                                     Rect area, float density) {
        return measure(screen, target, params, area, density, 1, 0, () -> false, ignored -> {});
    }

    // 次数为零时只比较同一帧两种引擎。每轮都走实际搜索，绕过连续帧结果复用。
    static ImagePreviewResult measure(Bitmap screen, Bitmap target, VisionEngine.Options params, Rect area,
                                      float density, int count, long captureNs,
                                      java.util.function.BooleanSupplier cancel, java.util.function.IntConsumer progress) {
        if (screen == null || screen.isRecycled()) return failure(R.string.vision_preview_capture_error);
        Rect bounds = new Rect(0, 0, screen.getWidth(), screen.getHeight());
        if (area != null && !area.isEmpty() && !bounds.intersect(area)) {
            return failure(R.string.vision_invalid_area);
        }
        var local = params.withEngine(bounds, params.openCv());
        var request = new VisionEngine.Request(screen, target, local, null, cancel);
        long[] parts = new long[4];
        long[] times = new long[Math.max(count, 1)];
        VisionEngine.Outcome result = null;
        int changed = 0;
        for (int index = 0; index < times.length; index++) {
            if (cancel.getAsBoolean()) return failure(R.string.cancel);
            if (index == 0) VisionEngine.profile(null);
            VisionEngine.Outcome next;
            try {
                long start = System.nanoTime();
                next = VisionEngine.search(request);
                times[index] = System.nanoTime() - start;
            } finally {
                if (index == 0) VisionEngine.profile(parts);
            }
            if (result == null) result = next;
            else if (!same(result, next)) changed++;
            if ((index + 1) % 10 == 0) progress.accept(index + 1);
        }
        if (cancel.getAsBoolean()) return failure(R.string.cancel);
        String details = describe(local.openCv(), result, times[0]);
        if (count == 0) {
            long start = System.nanoTime();
            var other = VisionEngine.search(new VisionEngine.Request(screen, target,
                    local.withEngine(bounds, !local.openCv()), null, cancel));
            details += "\n" + describe(!local.openCv(), other, System.nanoTime() - start)
                    + (same(result, other) ? " · 一致" : " · 有差异");
        } else if (count > 1) {
            java.util.Arrays.sort(times);
            details += String.format(java.util.Locale.ROOT, "\n%d 次 · P50 %.2f / P95 %.2f ms · 差异 %d",
                    count, times[(count - 1) / 2] / 1e6, times[(count * 95 - 1) / 100] / 1e6, changed);
        } else {
            details += String.format(java.util.Locale.ROOT,
                    "\n截图 %.2f · 模板 %.2f · 源图 %.2f\n搜索 %.2f · 复核 %.2f ms",
                    captureNs / 1e6, parts[0] / 1e6, parts[1] / 1e6, parts[2] / 1e6, parts[3] / 1e6);
        }
        MatchResult best = result.first();
        Bitmap preview = best == null ? null : thumbnail(screen, bounds, best.area, density);
        return new ImagePreviewResult(result, preview, details);
    }

    // 比较所有返回项，包括多目标的顺序和比例。
    private static boolean same(VisionEngine.Outcome a, VisionEngine.Outcome b) {
        if (a.hits().size() != b.hits().size() || !a.reason().equals(b.reason())) return false;
        for (int i = 0; i < a.hits().size(); i++) {
            var x = a.hits().get(i);
            var y = b.hits().get(i);
            if (!x.area.equals(y.area) || x.value != y.value || x.scale != y.scale) return false;
        }
        return true;
    }

    // 两条对照结果均给出坐标和原始匹配分。
    private static String describe(boolean raw, VisionEngine.Outcome result, long nanos) {
        var best = result.first();
        String label = best == null ? result.reason() : String.format(java.util.Locale.ROOT, "(%d,%d) %.2f%%",
                best.area.centerX(), best.area.centerY(), best.value * 100);
        return String.format(java.util.Locale.ROOT, "%s · %s · %.2f ms", raw ? "OpenCV" : "TouchVision", label, nanos / 1e6);
    }

    // 截图和区域错误尚未进入识别阶段，不计耗时。
    static ImagePreviewResult failure(int message) {
        return new ImagePreviewResult(new VisionEngine.Outcome(Collections.emptyList(), 0,
                MainApplication.getInstance().getString(message)), null, "");
    }

    // 直接缩绘到预览尺寸，红框按缩略图像素描边，贴边命中也能看清。
    private static Bitmap thumbnail(Bitmap frame, Rect bounds, Rect hit, float density) {
        int padding = Math.round(16 * density);
        Rect crop = new Rect(hit);
        crop.inset(-padding, -padding);
        if (!crop.intersect(bounds)) return null;
        float scale = Math.min(1f, Math.min(112 * density / crop.width(), 76 * density / crop.height()));
        int width = Math.max(1, Math.round(crop.width() * scale));
        int height = Math.max(1, Math.round(crop.height() * scale));
        Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        image.setDensity(Bitmap.DENSITY_NONE);
        Canvas canvas = new Canvas(image);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        canvas.drawBitmap(frame, crop, new Rect(0, 0, width, height), paint);
        float sx = (float) width / crop.width(), sy = (float) height / crop.height();
        RectF box = new RectF((hit.left - crop.left) * sx, (hit.top - crop.top) * sy,
                (hit.right - crop.left) * sx, (hit.bottom - crop.top) * sy);
        paint.setColor(Color.RED);
        paint.setStrokeWidth(Math.max(2f, density));
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawRect(box, paint);
        return image;
    }
}
