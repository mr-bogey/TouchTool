package top.bogey.touch_tool.vision;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Objects;

import top.bogey.touch_tool.utils.MatchResult;

// 一条连续识别序列属于一张运行中的卡。复用前仍须获取当前帧并逐行比较全部有效像素。
public final class VisionSequence {
    private WeakReference<Object> owner = new WeakReference<>(null);
    private static final java.util.concurrent.atomic.AtomicLong interaction = new java.util.concurrent.atomic.AtomicLong();
    private long generation;
    private long token;

    // 图片点击后所有识图序列都必须依据新画面建立历史。
    public static void afterClick() {
        interaction.incrementAndGet();
    }

    private Key key;
    private VisionEngine.Outcome saved;
    private Rect last;
    private int dx, dy;

    private static native long observe(Bitmap image, Bitmap target, int x, int y, int w, int h,
                                       long token, int[] changes);

    private record Key(int display, int rotation, boolean local, int width, int height, Rect bounds,
                       Object sourceColor, Object targetColor, int flags, VisionEngine.Options options) {
        // 参数快照中的数组按值比较，不能使用 record 默认的引用相等。
        boolean same(Key other) {
            if (other == null) return false;
            var a = options;
            var b = other.options;
            return display == other.display && rotation == other.rotation && local == other.local &&
                    width == other.width && height == other.height && bounds.equals(other.bounds) &&
                    Objects.equals(sourceColor, other.sourceColor) && Objects.equals(targetColor, other.targetColor) &&
                    a.openCv() == b.openCv() && a.lowPower() == b.lowPower() && flags == other.flags && a.similarity() == b.similarity() && a.limit() == b.limit() &&
                    a.algorithm() == b.algorithm() && a.downsample() == b.downsample() && a.smart() == b.smart() &&
                    a.review() == b.review() && a.levels() == b.levels() && a.sensitivity() == b.sensitivity() &&
                    Arrays.equals(a.scales(), b.scales());
        }
    }

    // 点击、任务切换、丢帧或取消都不能继续使用历史。
    public synchronized void reset() {
        token = 0;
        key = null;
        saved = null;
        last = null;
        dx = dy = 0;
        owner.clear();
    }

    // 仅支持可直接锁像素的软位图，其他来源仍走普通匹配。
    private static boolean supported(Bitmap image) {
        return image != null && !image.isRecycled() && image.getConfig() == Bitmap.Config.ARGB_8888;
    }

    private static Object color(Bitmap image) {
        return Build.VERSION.SDK_INT >= 26 ? image.getColorSpace() : null;
    }

    private static int flags(Bitmap image) {
        return (image.hasAlpha() ? 1 : 0) | (image.isPremultiplied() ? 2 : 0);
    }

    // 返回独立结果对象，防止外部修改 Rect 污染缓存。
    private static VisionEngine.Outcome copy(VisionEngine.Outcome value, long start) {
        var results = new ArrayList<MatchResult>(value.hits().size());
        for (var hit : value.hits()) {
            var r = hit.area;
            results.add(new MatchResult(hit.value, r.left, r.top, r.width(), r.height(), hit.scale));
        }
        return new VisionEngine.Outcome(results, (int) (SystemClock.elapsedRealtime()-start), value.reason());
    }

    // 只在显式位置优先时使用移动预测。截断异常跳跃，保留上一帧的位置。
    private Rect predicted() {
        if (last == null) return null;
        Rect area = new Rect(last);
        area.offset(Math.max(-last.width(), Math.min(last.width(), dx)),
                Math.max(-last.height(), Math.min(last.height(), dy)));
        area.union(last);
        return area;
    }

    public synchronized VisionEngine.Outcome search(Object session, int display, int rotation, boolean local,
                                                     VisionEngine.Request request) {
        long start = SystemClock.elapsedRealtime();
        Bitmap image = request.image(), target = request.template();
        var o = request.options();
        if (request.cancelled()) {
            reset();
            return VisionEngine.cancelled(start);
        }
        if (session == null || !supported(image) || !supported(target) || request.preferred() != null ||
                image == target) {
            reset();
            return VisionEngine.search(request);
        }
        Rect bounds = new Rect(0, 0, image.getWidth(), image.getHeight());
        if (o.area() != null && !o.area().isEmpty() && !bounds.intersect(o.area())) {
            reset();
            return VisionEngine.search(request);
        }
        var snapshot = new VisionEngine.Options(o.similarity(), o.downsample(), o.scales(), o.levels(),
                o.algorithm(), o.sensitivity(), o.review(), o.smart(), o.limit(), bounds, o.openCv(), o.lowPower());
        Key current = new Key(display, rotation, local, image.getWidth(), image.getHeight(), bounds,
                color(image), color(target), flags(image)*4 + flags(target), snapshot);
        long epoch = interaction.get();
        if (epoch != generation || session != owner.get() || !current.same(key)) reset();
        int[] state = new int[5];
        long next = observe(image, target, bounds.left, bounds.top, bounds.width(), bounds.height(), token, state);
        if (state[0] == 0) reset();
        if (request.cancelled()) {
            reset();
            return VisionEngine.cancelled(start);
        }
        if (state[0] == 1 && !local && saved != null && epoch == interaction.get())
            return copy(saved, start);

        // 像素只要有变化，全局最佳就回到完整搜索，避免遗漏新出现的更优目标。
        Rect preferred = local ? predicted() : null;
        Rect changes = null;
        if (preferred != null && state[0] == 2 && o.scales() == null && o.levels() == 0) {
            changes = new Rect(state[1], state[2], state[3], state[4]);
            changes.offset(bounds.left, bounds.top);
            changes.inset(1-target.getWidth(), 1-target.getHeight());
        }
        token = 0;
        var result = VisionEngine.search(new VisionEngine.Request(image, target, o, preferred, request.cancel()), changes);
        if (request.cancelled()) {
            reset();
            return VisionEngine.cancelled(start);
        }
        if (next == 0 || epoch != interaction.get()) {
            reset();
            return result;
        }
        if (local) {
            Rect hit = result.first() == null ? null : result.first().area;
            dx = last != null && hit != null ? hit.left-last.left : 0;
            dy = last != null && hit != null ? hit.top-last.top : 0;
            last = hit == null ? null : new Rect(hit);
        } else saved = copy(result, start);
        generation = epoch;
        token = next;
        owner = new WeakReference<>(session);
        key = current;
        return new VisionEngine.Outcome(result.hits(), (int) (SystemClock.elapsedRealtime()-start), result.reason());
    }
}
