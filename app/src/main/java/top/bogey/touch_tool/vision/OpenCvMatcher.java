package top.bogey.touch_tool.vision;

import android.graphics.Bitmap;

import java.util.List;
import java.util.function.BooleanSupplier;

import top.bogey.touch_tool.utils.MatchResult;

// JNI 只接收已归一的源图和模板，不在 Native 中持有任务或位图。
final class OpenCvMatcher {
    private OpenCvMatcher() {}
    private static volatile boolean used;

    // 应用启动后可能尚未加载 Native 库。
    static void trim() {
        if (used) nativeTrim();
    }

    private static native void nativeTrim();

    // 显式翻译智能档位，避免枚举调整影响 Native 协议。
    static List<MatchResult> search(VisionFrame.Region source, Bitmap target, VisionEngine.Options options, BooleanSupplier cancel) {
        int smart = switch (options.mode()) {
            case CUSTOM -> 0;
            case BALANCED -> 1;
            case FAST -> 2;
            case EXACT -> 3;
        };
        used = true;
        return nativeSearch(source.image(), target, options.similarity(), options.downsample(), options.scales(),
                options.levels(), options.algorithm(), options.sensitivity(), options.review(), smart,
                options.limit(), cancel, source.x(), source.y(), source.width(), source.height(),
                options.openCv(), options.lowPower());
    }

    // null 表示没有可比较的模板；空列表表示分数未达标。
    private static native List<MatchResult> nativeSearch(Bitmap src, Bitmap template, int similarity,
            int downsample, double[] scales, int levels, int algorithm, int sensitivity,
            boolean review, int smart, int limit, BooleanSupplier cancel, int x, int y, int width, int height,
            boolean openCv, boolean lowPower);
}
