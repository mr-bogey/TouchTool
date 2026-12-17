package top.bogey.touch_tool.vision;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;

import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.utils.MatchResult;

// 卡片与试识别共用同一份已解析参数。区域和结果均以来源图片左上角为原点。
public final class VisionEngine {
    private VisionEngine() {}

    // 内存紧张时仅清理空闲工作区。
    public static void trim() {
        VisionFrame.trim();
        OpenCvMatcher.trim();
    }

    // 独立参数模式保留显式算法和策略，智能三档统一映射到当前 OpenCV 实现。
    public enum Mode {
        CUSTOM, BALANCED, FAST, EXACT;

        public static Mode fromPreference(int value) {
            return switch (value) {
                case 1 -> BALANCED;
                case 2 -> FAST;
                case 3 -> EXACT;
                default -> CUSTOM;
            };
        }
    }

    public record Options(int similarity, int downsample, double[] scales, int levels, int algorithm,
                          int sensitivity, boolean review, int smart, int limit, Rect area, boolean openCv, boolean lowPower) {
        // 普通调用默认启用混合引擎和自适应调度。
        public Options(int similarity, int downsample, double[] scales, int levels, int algorithm,
                       int sensitivity, boolean review, int smart, int limit, Rect area) {
            this(similarity, downsample, scales, levels, algorithm, sensitivity, review, smart, limit, area, false, false);
        }

        // 同帧比较保留全部参数，仅切换底层引擎及预览区域。
        public Options withEngine(Rect bounds, boolean raw) {
            return new Options(similarity, downsample, scales, levels, algorithm, sensitivity, review,
                    smart, limit, bounds, raw, lowPower);
        }

        public Options {
            similarity = Math.max(0, Math.min(100, similarity));
            limit = Math.max(1, Math.min(100, limit));
            scales = scales == null ? null : scales.clone();
            area = area == null ? null : new Rect(area);
        }

        // 参考搜索保留区域、阈值和数量，强制按原图彩色完整搜索。
        public static Options reference(int similarity, int limit, Rect area) {
            return new Options(similarity, 1, null, 0, 0, 0, false, 0, limit, area);
        }

        public Mode mode() {
            return Mode.fromPreference(smart);
        }
    }

    // 只在调用线程读取位图，不持有跨次调用的引用。preferred 非空表示明确要求位置优先。
    public record Request(Bitmap image, Bitmap template, Options options, Rect preferred, BooleanSupplier cancel) {
        public Request {
            if (options == null) throw new IllegalArgumentException("缺少识别参数");
            preferred = preferred == null ? null : new Rect(preferred);
        }

        boolean cancelled() {
            return cancel != null && cancel.getAsBoolean();
        }
    }

    public record Outcome(List<MatchResult> hits, int elapsed, String reason) {
        public MatchResult first() {
            return hits.isEmpty() ? null : hits.get(0);
        }
    }

    // 在预览工作线程开启或取回本轮模板、源图、搜索、复核计时。
    public static native void profile(long[] output);

    // 不依赖任务的预览和测试复用同一入口。
    public static Outcome search(Bitmap image, Bitmap template, Options options, Rect preferred) {
        return search(new Request(image, template, options, preferred, null));
    }

    // 仅显式位置优先且只取一个结果时先试局部。取消后丢弃中间结果。
    public static Outcome search(Request request) {
        return search(request, null);
    }

    // 位置优先先搜预测窗口，再搜覆盖变化像素的完整模板区域，最后回退全范围。
    static Outcome search(Request request, Rect changed) {
        long start = SystemClock.elapsedRealtime();
        Bitmap image = request.image();
        Bitmap template = request.template();
        Options options = request.options();
        Rect preferred = request.preferred();
        if (request.cancelled()) return outcome(null, start, R.string.cancel);
        if (image == null || image.isRecycled() || template == null || template.isRecycled()) {
            return outcome(null, start, R.string.vision_missing);
        }
        Rect bounds = new Rect(0, 0, image.getWidth(), image.getHeight());
        Rect area = options.area();
        if (area != null && !area.isEmpty() && !bounds.intersect(area)) {
            return outcome(null, start, R.string.vision_invalid_area);
        }

        boolean normalize = VisionFrame.needsNormalization(image, template);
        try (VisionFrame src = new VisionFrame(image, normalize);
             VisionFrame pattern = new VisionFrame(template, normalize)) {
            var target = pattern.region(new Rect(0, 0, template.getWidth(), template.getHeight()));
            if (target == null) return outcome(null, start, R.string.vision_missing);
            if (preferred != null && options.limit() == 1) {
                Rect roi = new Rect(preferred);
                roi.inset(-roi.width() / 2, -roi.height() / 2);
                if (roi.intersect(bounds) && !roi.equals(bounds)) {
                    List<MatchResult> local = searchArea(src, target.image(), request, roi);
                    if (request.cancelled()) return outcome(null, start, R.string.cancel);
                    if (local != null && !local.isEmpty()) return outcome(local, start, 0);
                    if (changed != null && changed.intersect(bounds) && !changed.equals(bounds) && !roi.contains(changed)) {
                        local = searchArea(src, target.image(), request, changed);
                        if (request.cancelled()) return outcome(null, start, R.string.cancel);
                        if (local != null && !local.isEmpty()) return outcome(local, start, 0);
                    }
                }
            }
            List<MatchResult> hits = searchArea(src, target.image(), request, bounds);
            if (request.cancelled()) return outcome(null, start, R.string.cancel);
            return outcome(hits, start, hits == null ? R.string.vision_invalid_size
                    : hits.isEmpty() ? R.string.vision_miss : 0);
        }
    }

    // Native 结果相对搜索区域，按原始交集坐标还原一次。
    private static List<MatchResult> searchArea(VisionFrame src, Bitmap target, Request request, Rect bounds) {
        var region = src.region(bounds);
        if (region == null) return null;
        List<MatchResult> hits = OpenCvMatcher.search(region, target, request.options(), request.cancel());
        if (hits != null) {
            for (MatchResult hit : hits) hit.area.offset(bounds.left, bounds.top);
        }
        return hits;
    }

    // 连续识别等待或比较帧期间取消也返回相同的空结果。
    static Outcome cancelled(long start) {
        return outcome(null, start, R.string.cancel);
    }

    // 耗时仅包含本次识别和复核，不包含获取截图及卡片的轮询间隔。
    private static Outcome outcome(List<MatchResult> hits, long start, int reason) {
        return new Outcome(hits == null ? Collections.emptyList() : hits,
                (int) (SystemClock.elapsedRealtime() - start),
                reason == 0 ? "" : MainApplication.getInstance().getString(reason));
    }
}
