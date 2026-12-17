package top.bogey.touch_tool.utils;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Debug;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.gson.Gson;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.image.*;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.ScreenFrame;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.vision.VisionEngine;
import top.bogey.touch_tool.vision.VisionSequence;
import top.bogey.touch_tool.vision.VisionBatch;
import top.bogey.touch_tool.service.VisionPipeline;
import top.bogey.touch_tool.service.display.DisplayCapability;
import top.bogey.touch_tool.service.display.DisplayContractTest;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.DisplayTestActivity;

// 仅由 tools/bench/vision.py 显式启动。每次只保留一个场景，避免大图影响后续样本。
@RunWith(AndroidJUnit4.class)
public class VisionBaselineDeviceTest {
    private static final long SEED = 20261216L;
    private static final Gson JSON = new Gson();
    private final Bundle args = InstrumentationRegistry.getArguments();
    private final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private BufferedWriter output;

    // 只在 Debug 基准采集底层计时，顺序为模板读取、源图读取、搜索、原图复核。
    private static native void profile(long[] times);
    private static native boolean compareFrame(Bitmap bitmap, int w, int h, boolean gray,
                                               boolean reverse, long[] times);

    // 固定现有卡片的参数，标准原图使用独立 JNI 入口作对照。
    enum Mode {
        reference, standard, balanced, speed, fast2, fast4, gray, edge, pyramid, scales, colors;

        VisionEngine.Options options(int threshold, int limit) {
            int sample = this == fast2 ? 2 : this == fast4 ? 4 : 1;
            return new VisionEngine.Options(threshold, sample, this == scales ?
                    new double[]{0.8, 1, 1.2} : null, this == pyramid ? 4 : 0,
                    this == gray ? 1 : this == edge ? 2 : 0, 0, sample > 1,
                    this == balanced ? 1 : this == speed ? 2 : 0, limit, null);
        }
    }

    // 多点找色只对无掩码的单目标比较，三个点定义完整框，容差固定为 10。
    record Sample(String id, Bitmap screen, Bitmap target, List<Rect> truth, int threshold,
                  boolean mask, int limit) implements AutoCloseable {
        List<MatchResult> match(Mode mode) {
            if (mode == Mode.colors) {
                int x = target.getWidth() - 1, y = target.getHeight() - 1;
                return DisplayUtil.nativeFindMultiColors(screen, new int[]{target.getPixel(0, 0),
                        target.getPixel(x, y), target.getPixel(x / 2, y / 2)},
                        new int[]{x, y, x / 2, y / 2}, 10, 1);
            }
            if (mode == Mode.reference) {
                if (limit > 1) return DisplayUtil.nativeMatchAllTemplate(screen, target, threshold, 1, null, false);
                MatchResult best = DisplayUtil.nativeMatchTemplate(screen, target, 1, null, false);
                return best.area.isEmpty() || best.value < threshold / 100.0 ? List.of() : List.of(best);
            }
            return VisionEngine.search(screen, target, mode.options(threshold, limit), null).hits();
        }

        // 样本位图均由测试独占。
        @Override public void close() {
            screen.recycle();
            target.recycle();
        }
    }

    // 记录原始精度，离线检查完整结果顺序和分数。
    private static List<Object[]> hits(List<MatchResult> matches) {
        List<Object[]> result = new ArrayList<>();
        for (MatchResult m : matches) result.add(new Object[]{m.area.flattenToString(), m.value, m.scale});
        return result;
    }

    // 每条记录独立成行，可定位热状态变化、异常结果和中止点。
    private void write(Object... fields) throws IOException {
        output.write(JSON.toJson(fields));
        output.newLine();
    }

    // 电池温度单位 0.1 摄氏度；CPU 为进程累计毫秒，PSS 为采样值。
    private void environment(String label) throws Exception {
        Intent battery = app.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        write("env", label, System.currentTimeMillis(), Build.MODEL, Build.VERSION.SDK_INT,
                battery == null ? null : battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1),
                Build.VERSION.SDK_INT >= 29 ? app.getSystemService(PowerManager.class).getCurrentThermalStatus() : -1,
                Process.getElapsedCpuTime(), Debug.getPss(), Debug.getNativeHeapAllocatedSize(),
                app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName, SEED,
                Debug.getRuntimeStat("art.gc.gc-count"), Debug.getRuntimeStat("art.gc.gc-time"));
        output.flush();
    }

    // 确定性像素图案，含多色结构和随机背景，未命中样本不绘制模板。
    static Sample scene(int width, int height, int side, boolean missing, boolean mask) {
        Random rng = new Random(SEED + width + side);
        Bitmap screen = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) row[x] = 0xff000000 | rng.nextInt() & 0x7f7f7f;
            screen.setPixels(row, 0, width, 0, y, width, 1);
        }
        Bitmap target = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(target);
        c.drawColor(Color.WHITE);
        android.graphics.Paint paint = new android.graphics.Paint();
        paint.setColor(Color.BLUE);
        c.drawRect(2, 2, side * 0.4f, side - 3, paint);
        paint.setColor(Color.RED);
        c.drawRect(side * 0.45f, side / 3f, side - 2, side - 4, paint);
        if (mask) for (int i = 0; i < side; i++) target.setPixel(i, i, Color.TRANSPARENT);
        int x = (width - side) / 2 + 1, y = (height - side) / 2 + 1;
        if (!missing) new Canvas(screen).drawBitmap(target, x, y, null);
        return new Sample(width + "x" + height + "-" + side + (missing ? "-miss" : "-hit")
                + (mask ? "-alpha" : ""), screen, target, missing ? List.of() :
                List.of(new Rect(x, y, x + side, y + side)), 90, mask, 1);
    }

    // 逐轮交错执行，各轮倒换起点。计时不含写文件、校验和 JNI 计时开关。
    private void benchmark(Sample sample, int count, Mode... modes) throws Exception {
        int rounds = args.getString("visionSuite").equals("smoke") ? 1 : 3;
        if (rounds == 1) count = 3;
        String[] signatures = new String[modes.length];
        for (int r = 0; r < rounds; r++) {
            environment(sample.id + "-" + r);
            long[] times = new long[4];
            for (int i = -(rounds == 1 ? 1 : 20); i < count; i++) {
                for (int k = 0; k < modes.length; k++) {
                    int j = Math.floorMod(k + i + r, modes.length);
                    Mode mode = modes[j];
                    boolean trace = mode != Mode.colors;
                    if (trace) profile(null);
                    long start = SystemClock.elapsedRealtimeNanos();
                    List<MatchResult> matches = sample.match(mode);
                    long elapsed = SystemClock.elapsedRealtimeNanos() - start;
                    if (trace) profile(times);
                    String sig = JSON.toJson(hits(matches));
                    if (signatures[j] == null) {
                        signatures[j] = sig;
                        write("result", sample.id, mode, sample.truth, hits(matches));
                    }
                    assertEquals(sample.id + "/" + mode, signatures[j], sig);
                    if (i >= 0) write("time", sample.id, mode, r, elapsed, trace ? times : null);
                }
            }
        }
        output.flush();
    }

    // 全屏和区域分别测试，避免把面积缩小计作算法提速。
    private void performance(boolean full) throws Exception {
        for (boolean miss : new boolean[]{false, true}) {
            try (Sample s = scene(full ? 1080 : 320, full ? 2400 : 224, full ? 96 : 48, miss, false)) {
                if (full) benchmark(s, 100, Mode.reference, Mode.balanced, Mode.speed);
                else benchmark(s, 100, Mode.values());
            }
        }
        if (full) return;
        try (Sample s = scene(320, 224, 48, false, true)) {
            benchmark(s, 100, Mode.reference, Mode.standard, Mode.balanced, Mode.fast2);
        }
        try (Sample s = scene(112, 88, 16, false, false)) {
            benchmark(s, 1000, Mode.reference, Mode.standard);
        }
        try (Sample s = scene(320, 224, 144, false, false)) {
            benchmark(s, 100, Mode.reference, Mode.balanced, Mode.speed);
        }
    }

    private static native boolean measureIntegral(Bitmap image, Bitmap target, int order, boolean verify, long[] result);

    // 验证窗口统计和点积逐项相等，分开记录构建、已建表查询和完整成本。
    private void integral() throws Exception {
        for (int[] size : new int[][]{{127, 83, 17}, {151, 105, 48}, {1440, 3200, 32}}) {
            try (var sample = scene(size[0], size[1], size[2], false, false)) {
                String name = sample.id;
                long[] ns = new long[8];
                for (int r = 0; r < 3; r++) {
                    environment(name + "-" + r);
                    for (int i = -20; i < 100; i++) {
                        assertTrue(name, measureIntegral(sample.screen, sample.target, r+i+20, i == -20, ns));
                        if (i == -20) write("integral", name, r, Arrays.copyOfRange(ns, 3, 8));
                        if (i < 0) continue;
                        write("time", name, "direct", r, ns[0], null);
                        write("time", name, "total", r, ns[1], null);
                        write("time", name, "query", r, ns[2], null);
                        write("time", name, "build", r, ns[1]-ns[2], null);
                    }
                }
            }
        }
    }

    private static native boolean measureBounds(Bitmap image, Bitmap target, int threshold, int order,
                                                boolean audit, long[] times);

    // 同一组输入逐级叠加分块上界，先穷举再复算每个被拒绝窗口。
    private void bounds() throws Exception {
        String[] modes = {"direct", "grid2", "grid4", "grid8"};
        for (String kind : List.of("odd", "negative", "duplicate", "soft", "strict", "cross")) {
            int width = kind.equals("cross") ? 537 : 69;
            int side = kind.equals("odd") ? 17 : 32;
            int threshold = kind.equals("strict") ? 100 : kind.equals("soft") ? 60 : 90;
            try (var sample = scene(width, kind.equals("cross") ? 34 : 53, side, kind.equals("negative"), false)) {
                if (kind.equals("duplicate") || kind.equals("cross")) {
                    sample.screen.eraseColor(Color.BLACK);
                    Canvas canvas = new Canvas(sample.screen);
                    canvas.drawBitmap(sample.target, width-side, 0, null);
                    canvas.drawBitmap(sample.target, 0, 1, null);
                }
                long[] ns = new long[12];
                for (int r = 0; r < 3; r++) {
                    environment(kind + "-" + r);
                    for (int i = -20; i < 100; ++i) {
                        assertTrue(kind, measureBounds(sample.screen, sample.target, threshold, i+20+r, i == -20, ns));
                        if (i == -20) write("bounds", kind, r, Arrays.copyOfRange(ns, 4, 12));
                        if (i >= 0) for (int k = 0; k < 4; k++) write("time", kind, modes[k], r, ns[k], null);
                    }
                }
            }
        }
    }

    private static native int verifyStrict(long[] totals);
    private static native boolean measureStrict(Bitmap screen, Bitmap target, int threshold, int order, long[] ns);

    // 统计每轮确定排除和回退，保留完整参考作交错计时和结果校验。
    private void strict() throws Exception {
        long[] totals = new long[4];
        assertEquals("严格浮点差例", -1, verifyStrict(totals));
        write("strict", "verified", 10000, totals);
        for (String kind : List.of("hit", "miss", "near", "low", "large")) {
            int side = kind.equals("large") ? 64 : 17;
            try (var sample = scene(95, 73, side, kind.equals("miss") || kind.equals("large"), false)) {
                if (kind.equals("near")) sample.target.setPixel(0, 0, Color.rgb(254, 255, 255));
                if (kind.equals("low")) {
                    sample.target.eraseColor(Color.GRAY);
                    sample.target.setPixel(0, 0, Color.GRAY+1);
                }
                long[] ns = new long[6];
                for (int r = 0; r < 3; r++) {
                    environment(kind + "-" + r);
                    for (int i = -20; i < 100; ++i) {
                        assertTrue(kind, measureStrict(sample.screen, sample.target, 90, r+i+20, ns));
                        if (i == -20) write("strict", kind, r, Arrays.copyOfRange(ns, 2, 6));
                        if (i >= 0) {
                            write("time", kind, "original", r, ns[0], null);
                            write("time", kind, "guard", r, ns[1], null);
                        }
                    }
                }
            }
        }
    }

    private static native int firstFeature(Bitmap image);
    private static native boolean measureFeatures(Bitmap source, Bitmap target, int percent, int order, boolean audit, long[] data);
    private static final String[] FEATURE_MODES = {"manual", "rgb4", "rgb8", "rgb16", "rgb32", "rgb64",
            "gray4", "gray8", "gray16", "gray32", "gray64", "reverse16"};

    // 计算参考搜索时间，若需回退则记入对应档位，复用同一帧的测量结果。
    private void featureSample(Sample sample, boolean repeated) throws Exception {
        long[] data = new long[122];
        int rounds = repeated ? 3 : 1;
        for (int r = 0; r < rounds; r++) {
            if (repeated) environment(sample.id + "-" + r);
            for (int i = repeated ? -20 : 0; i < (repeated ? 100 : 1); ++i) {
                long start = SystemClock.elapsedRealtimeNanos();
                var ref = sample.match(sample.threshold == 100 ? Mode.standard : Mode.reference);
                long reference = SystemClock.elapsedRealtimeNanos()-start;
                boolean measured = measureFeatures(sample.screen, sample.target, sample.threshold, i+20+r, i <= 0, data);
                if (!measured) {
                    for (int y = 0; y < sample.target.getHeight(); ++y)
                        for (int x = 0; x < sample.target.getWidth(); ++x)
                            if (Color.alpha(sample.target.getPixel(x, y)) > 127) fail(sample.id);
                    write("featurecase", sample.id, sample.truth, hits(ref), null, reference);
                    return;
                }
                if (i == 0) write(repeated ? "features" : "featurecase", sample.id, sample.truth, hits(ref), data, reference);
                if (i < 0 || !repeated) continue;
                write("time", sample.id, "reference", r, reference, null);
                write("time", sample.id, "extract", r, data[0], null);
                for (int k = 0; k < FEATURE_MODES.length; k++) {
                    int offset = 2 + 10*k;
                    write("time", sample.id, FEATURE_MODES[k], r, data[offset], null);
                    write("time", sample.id, FEATURE_MODES[k]+"-fallback", r,
                            data[offset] + (data[offset+3] == 1 ? reference : 0), null);
                }
            }
        }
    }

    // 同一位置施加光效、局部遮挡、文字、压缩或单点变化，参考与候选都使用原尺寸。
    private void features() throws Exception {
        for (String name : List.of("normal", "highlight", "cover", "text", "jpeg", "key", "absent")) {
            try (Sample sample = scene(160, 112, 32, name.equals("absent"), false)) {
                var screen = sample.screen;
                if (!sample.truth.isEmpty()) {
                    Rect r = sample.truth.get(0);
                    Canvas canvas = new Canvas(screen);
                    android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                    paint.setColor(Color.YELLOW);
                    switch (name) {
                        case "highlight" -> {
                            paint.setAlpha(40);
                            canvas.drawRect(r, paint);
                        }
                        case "cover" -> canvas.drawRect(r.left+2, r.top+3, r.left+9, r.top+10, paint);
                        case "text" -> {
                            paint.setTextSize(16);
                            paint.setColor(Color.BLACK);
                            new Canvas(sample.target).drawText("A5", 4, 21, paint);
                            canvas.drawText("A5", r.left+4.25f, r.top+21, paint);
                        }
                        case "jpeg" -> {
                            var stream = new java.io.ByteArrayOutputStream();
                            screen.compress(Bitmap.CompressFormat.JPEG, 80, stream);
                            byte[] bytes = stream.toByteArray();
                            Bitmap copy = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                            canvas.drawBitmap(copy, 0, 0, null);
                            copy.recycle();
                        }
                        case "key" -> {
                            int pos = firstFeature(sample.target);
                            assertTrue(pos >= 0);
                            int x = pos % r.width(), y = pos / r.width();
                            screen.setPixel(r.left+x, r.top+y, sample.target.getPixel(x, y) ^ 0x00ffffff);
                        }
                    }
                }
                featureSample(new Sample(name, screen, sample.target, sample.truth, 90, false, 1), true);
            }
        }
    }

    private static native int verifyThreads();
    private static native boolean measureThreads(Bitmap screen, Bitmap target, int order, long[] ns);

    // 两个请求使用独立图片，共享模板缓存和工作线程，按一对请求的总时间比较。
    private void parallelRequests() throws Exception {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try (var a = scene(713, 541, 17, true, true);
             var b = scene(713, 541, 17, true, true)) {
            for (int r = 0; r < 3; ++r) {
                environment("pair-" + r);
                for (int i = -20; i < 100; ++i) {
                    for (int j = 0; j < 2; ++j) {
                        boolean parallel = (i+j+r)%2 == 0;
                        long start = SystemClock.elapsedRealtimeNanos();
                        boolean ok;
                        if (parallel) {
                            var left = pool.submit(() -> a.match(Mode.standard));
                            var right = pool.submit(() -> b.match(Mode.standard));
                            ok = left.get().isEmpty() & right.get().isEmpty();
                        } else {
                            ok = a.match(Mode.standard).isEmpty() & b.match(Mode.standard).isEmpty();
                        }
                        long elapsed = SystemClock.elapsedRealtimeNanos() - start;
                        assertTrue(ok);
                        if (i >= 0) write("time", "pair", parallel ? "concurrent" : "serial", r, elapsed, null);
                    }
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // 对照动态领块、条带重叠、回退和线程池竞争，纳秒表不含共用的位图转换。
    private void threads() throws Exception {
        assertEquals(0, verifyThreads());
        parallelRequests();
        String[] modes = {"opencv", "one", "two", "four", "adaptive", "hybrid", "previous"};
        for (String kind : List.of("solid", "mask", "cross", "sparse", "dense", "small", "screen")) {
            boolean solid = kind.equals("solid") || kind.equals("small");
            boolean large = !kind.equals("small");
            boolean full = kind.equals("screen");
            try (var sample = scene(full ? 720 : large ? 369 : 113,
                    full ? 1600 : large ? 271 : 89, 17, true, !solid)) {
                if (solid) sample.target.eraseColor(Color.WHITE);
                if (kind.equals("cross"))
                    new Canvas(sample.screen).drawBitmap(sample.target, 352, 122, null);
                if (kind.equals("sparse"))
                    for (int y = 0; y < 17; ++y) for (int x = 0; x < 17; ++x)
                        if ((x+y)%7 != 0) sample.target.setPixel(x, y, Color.TRANSPARENT);
                if (kind.equals("dense")) {
                    sample.screen.eraseColor(Color.rgb(204, 204, 204));
                    sample.target.eraseColor(Color.WHITE);
                    sample.target.setPixel(0, 0, Color.TRANSPARENT);
                }
                long[] ns = new long[11];
                for (int r = 0; r < 3; r++) {
                    environment(kind + "-" + r);
                    for (int i = -20; i < 100; ++i) {
                        assertTrue(kind + Arrays.toString(ns), measureThreads(sample.screen, sample.target, i+20+r, ns));
                        if (i == -20) write("threads", kind, r, Arrays.copyOfRange(ns, 7, 11));
                        if (i >= 0) for (int k = full ? 1 : 0; k < 7; k++) write("time", kind, modes[k], r, ns[k], null);
                    }
                }
            }
        }
    }

    // 逐帧交错对照完整搜索。固定场景每轮 1000 次，其他场景每轮 100 帧。
    // 使用卡片真实针脚输出，不把测试读数耗时计入卡片。
    private static Pin field(Action card, int title) {
        return card.getPins().stream().filter(pin -> pin.getTitleId() == title).findFirst().orElseThrow();
    }

    // 固定同一张输入，交错比较原 JNI、统一入口、蓝图查找以及关闭跨帧复用的对照。
    private void cards() throws Exception {
        String[] names = {"jni", "engine", "card", "cardOpenCV"};
        for (String name : List.of("112x88-fixed", "changing", "absent")) {
            boolean miss = name.equals("absent");
            try (var sample = scene(112, 88, 16, miss, false)) {
                var task = new Task();
                var run = new TaskRunnable(task, null) {
                    @Override public ScreenFrame acquireVisionFrame() { return ScreenFrame.borrowed(sample.screen); }
                };
                var cards = new FindImageAction[]{new FindImageAction(), new FindImageAction()};
                for (var card : cards) {
                    task.addAction(card);
                    field(card, R.string.find_image_action_template).getValue(PinImage.class).setImage(sample.target);
                    field(card, R.string.find_image_action_similarity).getValue(PinInteger.class).setValue(90);
                }
                field(cards[1], R.string.vision_engine).getValue(PinSingleSelect.class).setIndex(1);
                var params = cards[0].imageOptions().resolve(run, ImageMatchPins.Mode.SMART);
                assertEquals(3, params.smart());
                int count = name.startsWith("112") ? 1000 : 100;
                for (int round = 0; round < 3; round++) {
                    environment(name + "-" + round);
                    for (int turn = -20; turn < count; turn++) {
                        if (name.equals("changing")) sample.screen.setPixel(0, 0, turn % 2 == 0 ? Color.BLACK : Color.WHITE);
                        int[] scores = new int[4];
                        for (int j = 0; j < 4; j++) {
                            int k = (turn + 20 + round + j) % 4;
                            long start = System.nanoTime();
                            List<MatchResult> list = k == 0 ? sample.match(Mode.reference) :
                                    k == 1 ? VisionEngine.search(sample.screen, sample.target, params, null).hits() : null;
                            boolean hit = list == null ? cards[k-2].find(run) : !list.isEmpty();
                            long ns = System.nanoTime() - start;
                            assertEquals(name, !miss, hit);
                            if (hit) {
                                Rect box = list == null ? field(cards[k-2], R.string.pin_area).getValue(PinArea.class).getValue()
                                        : list.get(0).area;
                                assertEquals(name, sample.truth.get(0), box);
                                scores[k] = list == null ? field(cards[k-2], R.string.find_image_action_result_similarity)
                                        .getValue(PinInteger.class).intValue() : (int) (list.get(0).value * 100);
                            }
                            if (turn >= 0) write("time", name, names[k], round, ns, null);
                        }
                        for (int k = 1; k < 4; k++) assertEquals(name, scores[0], scores[k]);
                    }
                }
                write("verified", name, 3 * count);
            }
        }
    }

    private void sequence() throws Exception {
        String[] modes = {"full", "exact", "local"};
        for (String kind : List.of("112x88-fixed", "move", "jump", "gone", "better", "patch", "animation")) {
            try (var sample = scene(112, 88, 16, true, false)) {
                Canvas canvas = new Canvas(sample.screen);
                long[] ns = new long[3];
                var options = VisionEngine.Options.reference(90, 1, null);
                for (int r = 0; r < 3; ++r) {
                    var exact = new VisionSequence();
                    var local = new VisionSequence();
                    environment(kind + "-" + r);
                    int expectedHits = 0, localDifferent = 0;
                    for (int i = -20; i < (kind.startsWith("112x88") ? 1000 : 100); ++i) {
                        int tick = i+20;
                        boolean missing = kind.equals("gone") && tick%10 < 4;
                        boolean twin = kind.equals("better") && tick%2 == 1;
                        boolean tracking = kind.equals("move") || kind.equals("jump") || kind.equals("gone");
                        int x = kind.equals("jump") ? (tick%2 == 0 ? 0 : 96) : kind.equals("move") ?
                                90-Math.abs((tick/10*55 + tick%10*(tick%10+1)/2)%180-90) : 24;
                        if (i == -20 || tracking || kind.equals("better") || kind.equals("animation")) {
                            sample.screen.eraseColor(kind.equals("animation") ?
                                    Color.rgb(tick%120, (tick*31)%128, (tick*7)%128) : Color.BLACK);
                            if (!missing) canvas.drawBitmap(sample.target, x, 29, null);
                            if (kind.equals("better")) {
                                sample.screen.setPixel(x+1, 30, Color.GRAY);
                                if (twin) canvas.drawBitmap(sample.target, 93, 62, null);
                            }
                        }
                        if (kind.equals("patch")) sample.screen.setPixel(111, 87, i%2 == 0 ? Color.RED : Color.BLUE);
                        var request = new VisionEngine.Request(sample.screen, sample.target, options, null, null);
                        VisionEngine.Outcome[] hits = new VisionEngine.Outcome[3];
                        for (int j = 0; j < 3; ++j) {
                            int k = (tick+r+j)%3;
                            long start = SystemClock.elapsedRealtimeNanos();
                            hits[k] = k == 0 ? VisionEngine.search(request) :
                                    (k == 1 ? exact : local).search(this, 0, 0, k == 2, request);
                            ns[k] = SystemClock.elapsedRealtimeNanos()-start;
                        }
                        assertEquals(kind, missing, hits[0].first() == null);
                        assertEquals(kind, missing, hits[1].first() == null);
                        assertEquals(kind, missing, hits[2].first() == null);
                        if (!missing) {
                            var best = hits[0].first();
                            assertEquals(kind, twin ? new Rect(93,62,109,78) : new Rect(x,29,x+16,45), best.area);
                            assertEquals(kind, best.area, hits[1].first().area);
                            assertEquals(kind, best.value, hits[1].first().value, 0);
                            assertEquals(kind, best.scale, hits[1].first().scale, 0);
                            if (!best.area.equals(hits[2].first().area)) {
                                assertTrue(kind, twin);
                                assertEquals(new Rect(24,29,40,45), hits[2].first().area);
                                if (i >= 0) ++localDifferent;
                            }
                            if (i >= 0) ++expectedHits;
                        }
                        if (i >= 0) for (int k = 0; k < 3; ++k) write("time", kind, modes[k], r, ns[k], null);
                    }
                    write("sequence", kind, r, expectedHits, localDifferent);
                }
            }
        }
    }

    // 固定测试页逐模板取独立快照，与一帧逐个搜索和同帧批量逐框逐分核对。
    private List<VisionBatch.Hit> runBatch(DisplaySession session, List<VisionBatch.Item> items, int mode) {
        Bitmap shared = mode == 0 ? null : session.awaitTaskFrame(1000).bitmap();
        try {
            if (mode == 2)
                return VisionBatch.search(shared, items, VisionBatch.Policy.EACH, items.size(), null).hits();
            var results = new ArrayList<VisionBatch.Hit>();
            for (int index = 0; index < items.size(); ++index) {
                var item = items.get(index);
                Bitmap frame = shared == null ? session.awaitTaskFrame(1000).bitmap() : shared;
                try {
                    var outcome = VisionEngine.search(frame, item.template(), item.options(), null);
                    for (var hit : outcome.hits()) results.add(new VisionBatch.Hit(index, hit));
                } finally {
                    if (shared == null) frame.recycle();
                }
            }
            return results;
        } finally {
            if (shared != null) shared.recycle();
        }
    }

    private void batch() throws Exception {
        DisplaySession session = null;
        var ins = InstrumentationRegistry.getInstrumentation();
        String start = "am start -W -n " + ins.getContext().getPackageName() + "/" + DisplayTestActivity.class.getName();
        try {
            DisplayContractTest.connectRequestedChannel();
            var service = DisplayCapability.displayService();
            assertNotNull(service);
            // 调试包覆盖安装后等待特权服务绑定稳定。
            SystemClock.sleep(500);
            session = DisplaySession.create(service, 360, 720, 160);
            session.addConsumer(this);
            var launch = service.runCommandOnDisplay(session.getDisplayId(), start + " --ez blue true");
            assertTrue(String.valueOf(launch.getOutput()), launch.getResult());
            SystemClock.sleep(800);
            Bitmap first = session.awaitTaskFrame(1000).bitmap();
            int x = first.getWidth()/2, y = first.getHeight()/2;
            assertEquals(Color.BLUE, first.getPixel(x,y));
            first.recycle();
            String[] modes = {"independent", "shared", "batch"};
            for (int count : new int[]{1, 5, 10, 20, 50, 100}) {
                for (String kind : List.of("none", "single", "many")) {
                    String name = kind + "-" + count;
                    var items = new ArrayList<VisionBatch.Item>();
                    var indices = new ArrayList<Integer>();
                    for (int i = 0; i < count; ++i) {
                        boolean present = kind.equals("single") && i == count-1 || kind.equals("many") && (i%5 == 0 || count == 5 && i == 4);
                        Bitmap t = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
                        t.eraseColor(present ? Color.rgb(i%12, 0, 255) : Color.rgb(255, i, 0));
                        if (present) indices.add(i);
                        var options = VisionEngine.Options.reference(90+i%5, 1, new Rect(x-32, y-32, x+32, y+32));
                        items.add(new VisionBatch.Item(t, options, 0));
                    }
                    try {
                        var expected = runBatch(session, items, 1);
                        assertEquals(indices.size(), expected.size());
                        for (int j = 0; j < expected.size(); ++j) {
                            assertEquals((int)indices.get(j), expected.get(j).index());
                            assertTrue(items.get(indices.get(j)).options().area().contains(expected.get(j).match().area));
                        }
                        for (int r = 0; r < 3; ++r) {
                            environment(name+"-"+r);
                            write("batch", name, r, indices);
                            for (int i = -20; i < 100; ++i) {
                                for (int k = 0; k < 3; ++k) {
                                    int mode = (i+20+r+k)%3;
                                    long begin = SystemClock.elapsedRealtimeNanos();
                                    var actual = runBatch(session, items, mode);
                                    long ns = SystemClock.elapsedRealtimeNanos()-begin;
                                    assertEquals(name, expected.size(), actual.size());
                                    for (int j = 0; j < actual.size(); ++j) {
                                        var hit = actual.get(j);
                                        var ref = expected.get(j);
                                        assertEquals(ref.index(), hit.index());
                                        assertEquals(ref.match().area, hit.match().area);
                                        assertEquals(ref.match().value, hit.match().value, 0);
                                        assertEquals(ref.match().scale, hit.match().scale, 0);
                                    }
                                    if (i >= 0) write("time", name, modes[mode], r, ns, null);
                                }
                            }
                        }
                    } finally {
                        for (var item : items) item.template().recycle();
                    }
                }
            }
        } finally {
            if (session != null) session.release();
            DisplayContractTest.restoreMode();
        }
    }

    private static native boolean readPlane(java.nio.ByteBuffer pixels, int width, int height,
                                            int stride, Bitmap reference, boolean reverse, long[] ns);

    // 真机上让 Surface 输出带行填充的图案，持有 Image 时直接读 RGBA；释放后不保留地址。
    private void plane() throws Exception {
        int w = 721, h = 405;
        try (var reader = android.media.ImageReader.newInstance(w,h,android.graphics.PixelFormat.RGBA_8888,2);
             var scene = scene(w,h,32,false,false)) {
            var surface = reader.getSurface();
            Canvas canvas = surface.lockCanvas(null);
            try { canvas.drawBitmap(scene.screen,0,0,null); }
            finally { surface.unlockCanvasAndPost(canvas); }
            try (var image = reader.acquireLatestImage()) {
                assertNotNull(image);
                var plane = image.getPlanes()[0];
                int stride = plane.getRowStride();
                assertEquals(4,plane.getPixelStride());
                var pixels = plane.getBuffer();
                byte[] bytes = new byte[w*h*4];
                Bitmap copy = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
                long[] ns = new long[2];
                try {
                    for (int r = 0; r < 3; ++r) {
                        environment("plane-"+r);
                        write("plane", r, w, h, stride);
                        for (int i = -20; i < 100; ++i) {
                            long start = SystemClock.elapsedRealtimeNanos();
                            pixels.rewind();
                            int n = top.bogey.touch_tool.service.capture.RgbaImagePacker.pack(pixels,w,h,4,stride,bytes);
                            copy.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(bytes));
                            long pack = SystemClock.elapsedRealtimeNanos()-start;
                            assertEquals(bytes.length,n);
                            pixels.rewind();
                            assertTrue(readPlane(pixels,w,h,stride,copy,(i+r)%2==0,ns));
                            if (i == -20) assertTrue(scene.screen.sameAs(copy));
                            if (i >= 0) {
                                write("time","plane","copy",r,ns[0]+pack,null);
                                write("time","plane","direct",r,ns[1],null);
                            }
                        }
                    }
                } finally { copy.recycle(); }
            }
        }
    }

    private static native boolean measureCorrelation(Bitmap screen, Bitmap target, int order, long[] ns, double[] info);

    // 同帧逐窗口比较，覆盖近常量输入、退化窗口、重复目标和严格阈值。
    private void correlation() throws Exception {
        String[] modes = {"opencv", "scalar", "neon"};
        for (String kind : List.of("odd", "textured", "absent", "duplicate", "low", "flat", "constant-window")) {
            int side = kind.equals("textured") ? 32 : 17;
            try (var sample = scene(side + 26, side + 13, side, kind.equals("absent"), false)) {
                switch (kind) {
                    case "duplicate" -> {
                        sample.screen.eraseColor(Color.BLACK);
                        Canvas canvas = new Canvas(sample.screen);
                        canvas.drawBitmap(sample.target, 0, 0, null);
                        canvas.drawBitmap(sample.target, 26, 13, null);
                    }
                    case "low" -> {
                        sample.screen.eraseColor(Color.GRAY);
                        sample.target.eraseColor(Color.GRAY);
                        sample.target.setPixel(7, 8, Color.GRAY + 1);
                        new Canvas(sample.screen).drawBitmap(sample.target, 4, 7, null);
                    }
                    case "flat" -> sample.target.eraseColor(Color.GREEN);
                    case "constant-window" -> sample.screen.eraseColor(Color.WHITE);
                }
                long[] ns = new long[3];
                double[] info = new double[11];
                for (int r = 0; r < 3; r++) {
                    environment(kind + "-" + r);
                    for (int i = -20; i < 100; i++) {
                        boolean ok = measureCorrelation(sample.screen, sample.target, (i+21+r)%3, ns, info);
                        if (!ok) fail(kind + Arrays.toString(info));
                        if (i == -20) write("correlation", kind, r, info);
                        if (i >= 0) for (int k = 0; k < ns.length; k++)
                            write("time", kind, modes[k], r, ns[k], null);
                    }
                }
            }
        }
    }

    // 测实际统一入口，覆盖连续命中、连续未命中及目标重现。
    private void routedSsd() throws Exception {
        for (boolean masked : new boolean[]{true, false}) {
            for (boolean miss : new boolean[]{true, false}) {
                String name = (masked ? "masked" : "solid") + (miss ? "-miss" : "-hit");
                try (var sample = scene(160, 112, 24, miss, masked)) {
                    if (!masked) {
                        sample.target.eraseColor(Color.WHITE);
                        if (!miss) new Canvas(sample.screen).drawBitmap(sample.target, 69, 45, null);
                    }
                    for (int r = 0; r < 3; r++) {
                        environment(name + "-" + r);
                        for (int i = -20; i < 100; ++i) {
                            String previous = null;
                            for (int k = 0; k < 2; ++k) {
                                Mode mode = ((r+i+k)&1) == 0 ? Mode.reference : Mode.standard;
                                long start = SystemClock.elapsedRealtimeNanos();
                                var actual = sample.match(mode);
                                long ns = SystemClock.elapsedRealtimeNanos() - start;
                                assertEquals(name, miss, actual.isEmpty());
                                if (!miss) assertEquals(sample.truth.get(0), actual.get(0).area);
                                String sig = JSON.toJson(hits(actual));
                                if (previous != null) assertEquals(name, previous, sig);
                                previous = sig;
                                if (i >= 0) write("time", name, mode, r, ns, null);
                            }
                        }
                    }
                    if (miss) {
                        new Canvas(sample.screen).drawBitmap(sample.target, 119, 67, null);
                        var actual = sample.match(Mode.standard);
                        assertEquals(new Rect(119, 67, 143, 91), actual.get(0).area);
                        assertEquals(JSON.toJson(hits(sample.match(Mode.reference))), JSON.toJson(hits(actual)));
                    }
                }
            }
        }
    }

    private static native int verifySsd();
    private static native boolean measureSsd(Bitmap screen, Bitmap target, int threshold, boolean reverse,
                                             boolean check, long[] result);

    // 以直接写入的像素和位置作真值，透明度保留在模板中，避免叠加画布的混色误差。
    private void ssd() throws Exception {
        assertEquals("整数穷举差例编号", -1, verifySsd());
        write("verified", "ssd", 10000);
        for (String kind : List.of("solid", "gradient", "alpha10", "alpha50", "alpha90", "irregular")) {
            for (boolean miss : new boolean[]{false, true}) {
                try (var sample = scene(160, 112, 24, true, false)) {
                    String name = kind + (miss ? "-miss" : "-hit");
                    var target = sample.target;
                    Random random = new Random(SEED);
                    int x0 = sample.screen.getWidth() - 24, y0 = sample.screen.getHeight() - 24;
                    for (int y = 0; y < 24; y++) {
                        for (int x = 0; x < 24; x++) {
                            int color = kind.equals("solid") ? Color.rgb(214, 213, 209)
                                    : Color.rgb(180+x*3, 201+y*2, 255-x*2);
                            if (kind.startsWith("alpha") && (x + y*24) % 10 >= kind.charAt(5)-'0')
                                color = Color.TRANSPARENT;
                            if (kind.equals("irregular")) {
                                if (random.nextInt(3) == 0) color = Color.argb(127, 80, 75, 72);
                                else if (x % 4 == 0) color = Color.argb(128, 240, 240, 240);
                            }
                            target.setPixel(x, y, color);
                        }
                    }
                    if (!miss) {
                        // 直接复制底层预乘像素，模板与来源采用相同位图格式。
                        android.graphics.Paint paint = new android.graphics.Paint();
                        paint.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC));
                        new Canvas(sample.screen).drawBitmap(target, x0, y0, paint);
                    }
                    long[] result = new long[14];
                    for (int r = 0; r < 3; r++) {
                        environment(name + "-" + r);
                        for (int i = -20; i < 100; i++) {
                            assertTrue(name, measureSsd(sample.screen, target, 95, ((r+i)&1) == 0, i == -20, result));
                            assertEquals(name, miss ? -1 : x0, result[8]);
                            assertEquals(name, miss ? -1 : y0, result[9]);
                            if (i == -20) write("ssd", name, r, Arrays.copyOfRange(result, 2, 10), Arrays.copyOfRange(result, 11, 14));
                            if (i < 0) continue;
                            write("time", name, "original", r, result[0], null);
                            write("time", name, "exact", r, result[1], null);
                            write("time", name, "guarded", r, result[10], null);
                        }
                    }
                }
            }
        }
    }

    private static native boolean compareMulti(Bitmap screen, boolean reverse, long[] times);

    // 多点稀疏、密集和非整宽场景，逐个比较全部有序命中框。
    private void kernelColors() throws Exception {
        for (boolean dense : new boolean[]{false, true}) {
            String name = dense ? "dense" : "sparse";
            try (var sample = scene(641, 359, 48, false, false)) {
                if (dense) {
                    sample.screen.eraseColor(Color.WHITE);
                    new Canvas(sample.screen).drawBitmap(sample.target, 280, 170, null);
                }
                long[] times = new long[2];
                for (int r = 0; r < 3; r++) {
                    environment(name + "-" + r);
                    for (int i = -20; i < 1000; ++i) {
                        assertTrue(name, compareMulti(sample.screen, ((i + r) & 1) == 0, times));
                        if (i >= 0) {
                            write("time", name, "original", r, times[0], null);
                            write("time", name, "neon", r, times[1], null);
                        }
                    }
                }
            }
        }
    }

    private static native void bypassCache(boolean bypass);

    // 配对计时不改变搜索策略或帧处理，每次核对完整分数与坐标。
    private void pairedCache() throws Exception {
        try {
            for (boolean miss : new boolean[]{false, true}) {
                try (var sample = scene(320, 224, 48, miss, false)) {
                    for (Mode mode : List.of(Mode.edge, Mode.scales, Mode.pyramid)) {
                        String name = mode.name() + (miss ? "-miss" : "-hit");
                        for (int r = 0; r < 3; r++) {
                            environment(name + "-" + r);
                            for (int i = -20; i < 100; ++i) {
                                String previous = null;
                                for (int k = 0; k < 2; ++k) {
                                    boolean bypass = ((r + i + k) & 1) == 0;
                                    bypassCache(bypass);
                                    long start = SystemClock.elapsedRealtimeNanos();
                                    var found = sample.match(mode);
                                    long ns = SystemClock.elapsedRealtimeNanos() - start;
                                    String actual = JSON.toJson(hits(found));
                                    if (previous != null) assertEquals(name, previous, actual);
                                    previous = actual;
                                    if (i >= 0) write("time", name, bypass ? "original" : "cache", r, ns, null);
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            bypassCache(false);
        }
    }

    public static native boolean comparePattern(Bitmap target, boolean reverse, long[] times);

    // 轮换只有末像素不同的模板，避免低估相似图校验的开销。
    private void templates() throws Exception {
        // 先走生产入口，确保内存回收逻辑已登记 Native 库可用。
        try (var init = scene(64, 64, 16, false, false)) {
            assertFalse(init.match(Mode.standard).isEmpty());
        }
        for (int count : new int[]{1, 10, 100}) templateGroup(count, 128, false);
        templateGroup(1, 128, true);
        templateGroup(100, 256, false);
    }

    private void templateGroup(int count, int side, boolean cold) throws Exception {
        String name = "template-" + side + "-" + count + (cold ? "-cold" : "");
        Bitmap[] targets = new Bitmap[count];
        long[] times = new long[4], versions = new long[count];
        try (var sample = scene(side + 4, side + 4, side, false, true)) {
            for (int k = 0; k < count; k++) {
                targets[k] = sample.target.copy(Bitmap.Config.ARGB_8888, true);
                targets[k].setPixel(side - 1, side - 1, Color.rgb(k, 7, 28));
            }
            for (int r = 0; r < 3; r++) {
                VisionEngine.trim();
                Arrays.fill(versions, 0L);
                environment(name + "-" + r);
                int warmup = Math.max(20, count);
                long peak = 0;
                int hits = 0;
                for (int i = -warmup; i < 1000; i++) {
                    if (cold) VisionEngine.trim();
                    int current = Math.floorMod(i, count);
                    assertTrue(name, comparePattern(targets[current], ((r + i) & 1) == 0, times));
                    assertTrue(times[3] > 0 && times[3] <= 32L * 1024 * 1024);
                    peak = Math.max(times[3], peak);
                    if (i >= 0) {
                        if (times[2] != 0 && versions[current] == times[2]) hits++;
                        write("time", name, "original", r, times[0], null);
                        write("time", name, "cache", r, times[1], null);
                    }
                    versions[current] = times[2];
                }
                write("cache", name, r, hits, peak);
                if (side == 256) assertTrue(name, hits > 0 && hits < 1000);
                else assertEquals(name, cold ? 0 : 1000, hits);
            }
        } finally {
            for (Bitmap item : targets) if (item != null) item.recycle();
            VisionEngine.trim();
        }
    }

    // 小、中区域对比裁剪开销，大帧验证行跨度。两条路径使用相同原图算法、阈值与位置。
    private void regions() throws Exception {
        // 交替横竖尺寸，单独测色彩转换；逐像素比对不计入转换耗时。
        for (int width : new int[]{1440, 3200}) {
            int height = width == 1440 ? 3200 : 1440;
            try (var sample = scene(width, height, 32, false, false)) {
                for (boolean gray : new boolean[]{false, true}) {
                    String name = width + "x" + height + (gray ? "-gray" : "-bgr");
                    long[] times = new long[2];
                    for (int r = 0; r < 3; r++) {
                        environment(name + "-" + r);
                        for (int i = -20; i < 100; i++) {
                            assertTrue(name, compareFrame(sample.screen, width, height, gray,
                                    ((r + i) & 1) == 0, times));
                            if (i >= 0) {
                                write("time", name, "old", r, times[0], null);
                                write("time", name, "direct", r, times[1], null);
                            }
                        }
                    }
                }
            }
        }
        try (var sample = scene(480, 320, 32, false, false)) {
            regionPair(sample, 153, 101, 100);
            regionPair(sample, 339, 227, 100);
        }
        try (var sample = scene(1440, 3200, 32, false, false)) {
            regionPair(sample, 113, 89, 1000);
        }
    }

    private void regionPair(Sample sample, int w, int h, int count) throws Exception {
        int x = (sample.screen.getWidth() - w) / 2, y = (sample.screen.getHeight() - h) / 2;
        Rect bounds = new Rect(x, y, x + w, y + h);
        String name = w + "x" + h + "-roi";
        var options = VisionEngine.Options.reference(90, 1, bounds);
        var whole = VisionEngine.Options.reference(90, 1, null);
        String signature = null;
        for (int r = 0; r < 3; r++) {
            environment(name + "-" + r);
            for (int i = -20; i < count; i++) {
                for (int j = 0; j < 2; j++) {
                    boolean copy = ((r + i + j) & 1) == 0;
                    long start = SystemClock.elapsedRealtimeNanos();
                    Bitmap screen = copy ? crop(sample.screen, bounds) : sample.screen;
                    MatchResult hit = VisionEngine.search(screen, sample.target, copy ? whole : options, null).first();
                    if (copy) {
                        screen.recycle();
                        if (hit != null) hit.area.offset(x, y);
                    }
                    long ns = SystemClock.elapsedRealtimeNanos() - start;
                    assertNotNull(name, hit);
                    assertEquals(sample.truth.get(0), hit.area);
                    String actual = JSON.toJson(hits(List.of(hit)));
                    if (signature == null) signature = actual;
                    assertEquals(name, signature, actual);
                    if (i >= 0) write("time", name, copy ? "crop" : "roi", r, ns, null);
                }
            }
        }
    }

    // 用同一输入的五种请求组成真实批次，按输入索引和有序结果逐项对照独立请求。
    private void checkBatch(Sample sample, List<MatchResult> standard) {
        var options = Mode.standard.options(sample.threshold, sample.limit);
        var items = List.of(new VisionBatch.Item(sample.target, options, 0),
                new VisionBatch.Item(sample.target, Mode.standard.options(95, 1), 0),
                new VisionBatch.Item(sample.target, Mode.gray.options(90, 1), 0),
                new VisionBatch.Item(sample.target, Mode.fast2.options(90, 1), 0),
                new VisionBatch.Item(sample.target, options, 0));
        var result = VisionBatch.search(sample.screen, items, VisionBatch.Policy.EACH, 500, null);
        assertFalse(result.cancelled());
        int pos = 0;
        for (int i = 0; i < items.size(); i++) {
            var expected = i == 0 || i == 4 ? standard :
                    VisionEngine.search(sample.screen, sample.target, items.get(i).options(), null).hits();
            for (var ref : expected) {
                var actual = result.hits().get(pos++);
                assertEquals(sample.id, i, actual.index());
                assertEquals(sample.id, ref.area, actual.match().area);
                assertEquals(sample.id, ref.value, actual.match().value, 0);
                assertEquals(sample.id, ref.scale, actual.match().scale, 0);
            }
        }
        assertEquals(sample.id, pos, result.hits().size());
    }

    // 标注和预测分别写入报告，不能用参考算法的命中框替代真值。
    private void compare(Sample sample) throws IOException {
        try (sample) {
            write("truth", sample.id, sample.truth, sample.threshold, sample.limit);
            for (Mode mode : Mode.values()) {
                if (mode == Mode.colors && (sample.mask || sample.limit > 1)) continue;
                long start = SystemClock.elapsedRealtimeNanos();
                List<MatchResult> matches = sample.match(mode);
                long ns = SystemClock.elapsedRealtimeNanos() - start;
                // 新增满分命中必须在 Java 侧独立核对原图裁剪，禁止用相近分数直接补满分。
                if (mode == Mode.standard) {
                    // 新卡默认智能精度优先，必须与标准档逐项一致。
                    var precise = new VisionEngine.Options(sample.threshold, 1, new double[]{1}, 0, 0, 0,
                            false, 3, sample.limit, null);
                    assertEquals(sample.id, JSON.toJson(hits(matches)), JSON.toJson(hits(
                            VisionEngine.search(sample.screen, sample.target, precise, null).hits())));
                    checkBatch(sample, matches);
                    var request = new VisionEngine.Request(sample.screen, sample.target,
                            mode.options(sample.threshold, sample.limit), null, null);
                    var sequence = new VisionSequence();
                    for (int i = 0; i < 2; ++i) {
                        var result = sequence.search(this, 0, 0, false, request);
                        assertEquals(sample.id, JSON.toJson(hits(matches)), JSON.toJson(hits(result.hits())));
                    }
                }
                if (mode == Mode.standard && sample.threshold == 100 && !matches.isEmpty()) {
                    for (var match : matches) {
                        Bitmap patch = crop(sample.screen, match.area);
                        try {
                            assertTrue(sample.id, sample.target.sameAs(patch));
                        } finally {
                            patch.recycle();
                        }
                    }
                }
                write("prediction", sample.id, mode, hits(matches), ns);
                if (mode == Mode.reference && sample.threshold == 100 && matches.isEmpty()) {
                    var raw = DisplayUtil.nativeMatchTemplate(sample.screen, sample.target, 1, null, false);
                    write("threshold", sample.id, raw.area.flattenToString(), raw.value);
                }
            }
        }
    }

    // 由种子独立生成各例。目标位置、缺失和重复次数由生成器决定。
    private void generated() throws Exception {
        String[] groups = {"corner", "noise", "alpha", "absent", "duplicate", "light", "flat", "thin", "threshold", "transparent"};
        int[] thresholds = {60, 70, 80, 85, 90, 95, 98, 100};
        for (int i = 0; i < 10000; i++) {
            int group = i % groups.length;
            Random random = new Random(SEED + i);
            int w = 8 + random.nextInt(12), h = group == 7 ? 32 : 8 + random.nextInt(12);
            int width = 2 * w + 7 + random.nextInt(5), height = h + 13;
            Bitmap screen = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Bitmap target = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            screen.eraseColor(Color.rgb(18, 27, 42));
            int threshold = group == 8 ? thresholds[(i / 10) % thresholds.length] : 90;
            int left = random.nextBoolean() ? 0 : width - w, top = random.nextBoolean() ? 0 : height - h;
            boolean absent = group == 3 || group == 9;
            List<Rect> truth = new ArrayList<>();
            if (!absent) truth.add(new Rect(left, top, left + w, top + h));
            if (group == 4) {
                int other = width - w - left;
                truth.add(new Rect(other, top, other + w, top + h));
            }
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int color = group == 6 ? Color.rgb(235, 175, 72) :
                            Color.rgb(random.nextInt(210), random.nextInt(210), random.nextInt(210));
                    if (group == 9 || (group == 2 && random.nextBoolean())) color = Color.TRANSPARENT;
                    target.setPixel(x, y, color);
                    if (color == Color.TRANSPARENT) continue;
                    if (group == 5) color += 0x202020;
                    if (group == 1 && random.nextInt(12) == 0) color ^= 0x003f3f3f;
                    for (Rect r : truth) screen.setPixel(r.left + x, r.top + y, color);
                }
            }
            var sample = new Sample(groups[group] + "-" + i, screen, target, truth, threshold,
                    group == 2 || group == 9, group == 4 ? 100 : 1);
            if ("featureGen".equals(args.getString("visionSuite"))) {
                try (sample) { featureSample(sample, false); }
            } else compare(sample);
            if (i % 500 == 499) environment("generated-" + (i + 1));
        }
    }

    // 外部真机素材只放在调试包缓存。每个来源只解码一次，按清单取搜索区域和模板。
    private void corpus() throws Exception {
        int threshold = "repeat100".equals(args.getString("visionSuite")) ? 100 : 90;
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(new File(app.getCacheDir(), "vision-input.zip"));
             var reader = new java.io.InputStreamReader(zip.getInputStream(zip.getEntry("manifest.json")),
                     java.nio.charset.StandardCharsets.UTF_8)) {
            for (Source source : JSON.fromJson(reader, Source[].class)) {
                try (var stream = zip.getInputStream(zip.getEntry(source.name))) {
                    Bitmap bitmap = android.graphics.BitmapFactory.decodeStream(stream);
                    assertNotNull(source.name, bitmap);
                    for (Label label : source.labels) {
                        Rect roi = Rect.unflattenFromString(label.region);
                        Bitmap screen = crop(bitmap, roi);
                        Bitmap target = crop(bitmap, Rect.unflattenFromString(label.target));
                        List<Rect> truth = new ArrayList<>();
                        for (String box : label.boxes) {
                            Rect rect = Rect.unflattenFromString(box);
                            rect.offset(-roi.left, -roi.top);
                            truth.add(rect);
                        }
                        var sample = new Sample(label.id, screen, target, truth, threshold, hasMask(target), truth.size() > 1 ? 100 : 1);
                        if ("featureReal".equals(args.getString("visionSuite"))) {
                            try (sample) { featureSample(sample, false); }
                        } else compare(sample);
                    }
                    bitmap.recycle();
                }
                output.flush();
            }
        }
    }

    // 含透明像素的图片不使用没有掩码语义的多点找色对照。
    private static boolean hasMask(Bitmap bitmap) {
        if (!bitmap.hasAlpha()) return false;
        int[] row = new int[bitmap.getWidth()];
        for (int i = 0; i < bitmap.getHeight(); i++) {
            bitmap.getPixels(row, 0, row.length, 0, i, row.length, 1);
            for (int color : row) if (Color.alpha(color) != 255) return true;
        }
        return false;
    }

    // 整图裁剪可能返回自身，外层原图由来源管理。
    private static Bitmap crop(Bitmap source, Rect area) {
        Bitmap bitmap = Bitmap.createBitmap(source, area.left, area.top, area.width(), area.height());
        return bitmap == source ? source.copy(Bitmap.Config.ARGB_8888, false) : bitmap;
    }

    private record Source(String name, Label[] labels) {}
    private record Label(String id, String region, String target, String[] boxes) {}

    // 返回匹配结束时间；独立颜色真值和单次完整搜索均必须通过。
    private long checkFrame(Bitmap frame, Bitmap target, int color) {
        int x = frame.getWidth()/2, y = frame.getHeight()/2;
        var options = VisionEngine.Options.reference(98, 1, new Rect(x-12,y-12,x+12,y+12));
        var hit = VisionEngine.search(frame,target,options,null).first();
        long end = SystemClock.elapsedRealtimeNanos();
        assertEquals(color, frame.getPixel(x,y));
        assertNotNull(hit);
        assertEquals(options.area(), hit.area);
        return end;
    }

    // 同时启动目标显示器各自的生产者，消费线程依次取主屏和副屏的最新租约。
    private void measurePipeline(VisionPipeline main, VisionPipeline secondary, int id, boolean projection)
            throws Exception {
        Bitmap red = Bitmap.createBitmap(24,24,Bitmap.Config.ARGB_8888);
        Bitmap blue = Bitmap.createBitmap(24,24,Bitmap.Config.ARGB_8888);
        red.eraseColor(Color.RED);
        blue.eraseColor(Color.BLUE);
        long[] previous = {-1,-1};
        try {
            for (int r = 0; r < 3; ++r) {
                environment("pipeline-"+r);
                for (int i = -20; i < 100; ++i) {
                    for (int k = 0; k < (secondary == null ? 1 : 2); ++k) {
                        var pipe = k == 0 ? main : secondary;
                        long start = SystemClock.elapsedRealtimeNanos();
                        try (var frame = pipe.next(5000)) {
                            long got = SystemClock.elapsedRealtimeNanos();
                            assertNotNull("取帧超时",frame);
                            assertEquals(k == 0 ? 0 : id, frame.display());
                            assertTrue(frame.version() >= previous[k]);
                            if (k == 0 && !projection) assertTrue("无障碍回退旧帧",frame.version() > previous[k]);
                            previous[k] = frame.version();
                            long end = checkFrame(frame.bitmap(), k == 0 ? red : blue, k == 0 ? Color.RED : Color.BLUE);
                            if (i >= 0) write("time", "pipeline", k == 1 ? "virtual" : projection ?
                                    "projection" : "accessibility", r, end-start, null,
                                    frame.captureNs(), got-start, end-got, frame.ageMs(), frame.version(),
                                    frame.display(), frame.session(), frame.rotation(), pipe.dropped());
                            if (i == -20) write("pipe", k, r, end-start, frame.captureNs(), frame.ageMs());
                        }
                    }
                }
            }
        } finally {
            red.recycle();
            blue.recycle();
        }
    }

    // 只对已验证为测试页的独立副屏注入点击，随后检查旧颜色消失和方向变更。
    private void changePage(DisplaySession session, VisionPipeline secondary, android.app.UiAutomation automation)
            throws Exception {
        int display = session.getDisplayId();
        assertTrue(display > 0);
        long version;
        try (var before = secondary.next(1000)) {
            assertNotNull(before);
            version = before.version();
            assertEquals(Color.BLUE, before.bitmap().getPixel(360,800));
        }
        secondary.beforeInteraction();
        long start = SystemClock.uptimeMillis();
        shell(automation, "input -d " + display + " tap 360 800");
        long deadline = start + 4000;
        int old = 0;
        boolean visible = false;
        while (SystemClock.uptimeMillis() < deadline) {
            try (var newer = secondary.next(500)) {
                if (newer == null) continue;
                assertTrue(newer.version() > version);
                if (newer.bitmap().getPixel(360,800) != Color.WHITE) { ++old; continue; }
                visible = true;
                write("pipe", "tap", SystemClock.uptimeMillis()-start, old, newer.version(), version);
                break;
            }
        }
        assertTrue("点击后未见白色测试页", visible);
        secondary.beforeInteraction();
        assertTrue(session.applyRotationLock(1));
        deadline = SystemClock.uptimeMillis() + 5000;
        while (SystemClock.uptimeMillis() < deadline) {
            try (var rotated = secondary.next(500)) {
                if (rotated == null || rotated.bitmap().getWidth() != 1600) continue;
                assertEquals(Color.WHITE, rotated.bitmap().getPixel(800,360));
                write("pipe", "rotate", rotated.rotation(), rotated.bitmap().getWidth(),
                        rotated.bitmap().getHeight(), rotated.version());
                return;
            }
        }
        fail("副屏未转到横屏");
    }

    // 录屏只在用户批准系统弹窗后采集；测试页只保存时序和判断结果，不写出像素。
    private void pipeline(boolean projection) throws Exception {
        var ins = InstrumentationRegistry.getInstrumentation();
        var automation = ins.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        String start = "am start -W -n " + ins.getContext().getPackageName() + "/" + DisplayTestActivity.class.getName();
        DisplaySession session = null;
        boolean requested = false;
        top.bogey.touch_tool.ui.MainActivity foreground = null;
        shell(automation, start);
        long deadline = SystemClock.uptimeMillis()+15000;
        while (MainApplication.getInstance().getService() == null && SystemClock.uptimeMillis() < deadline)
            SystemClock.sleep(100);
        var access = MainApplication.getInstance().getService();
        assertNotNull(access);
        try {
            if (projection) {
                assertFalse(access.isCaptureEnabled());
                // 让授权请求和纯色测试页同属一个前台任务，支持系统的单应用共享。
                String name = top.bogey.touch_tool.ui.MainActivity.class.getName();
                var monitor = ins.addMonitor(name, null, false);
                shell(automation, "am start -W -n " + ins.getTargetContext().getPackageName() + "/" + name);
                var activity = (top.bogey.touch_tool.ui.MainActivity) ins.waitForMonitorWithTimeout(monitor, 10000);
                assertNotNull("未启动前台测试任务", activity);
                ins.waitForIdleSync();
                foreground = activity;
                var done = new java.util.concurrent.CountDownLatch(1);
                requested = true;
                ins.runOnMainSync(() -> {
                    var view = new android.view.View(activity);
                    view.setBackgroundColor(Color.RED);
                    activity.addContentView(view,new android.view.ViewGroup.LayoutParams(-1,-1));
                    activity.launchCapture((code, data) -> {
                        if (code == android.app.Activity.RESULT_OK) access.bindCapture(true, data);
                        done.countDown();
                    });
                });
                assertTrue("等待 Android 录屏授权超时", done.await(600, java.util.concurrent.TimeUnit.SECONDS));
                long binding = SystemClock.uptimeMillis()+5000;
                while (!access.isCaptureEnabled() && SystemClock.uptimeMillis() < binding) SystemClock.sleep(50);
                assertTrue("未取得录屏授权",access.isCaptureEnabled());
            } else {
                // 无障碍启动也会初始化特权通道，避免两个初始化请求覆盖同一连接回调。
                SystemClock.sleep(1000);
                DisplayContractTest.connectRequestedChannel();
                var service = DisplayCapability.displayService();
                assertNotNull(service);
                SystemClock.sleep(500);
                session = DisplaySession.create(service, 720, 1600, 320);
                session.addConsumer(this);
                var launch = service.runCommandOnDisplay(session.getDisplayId(),
                        start + " --activity-multiple-task --ez blue true --ez touches true");
                assertTrue(String.valueOf(launch.getOutput()), launch.getResult());
            }
            SystemClock.sleep(900);
            if (projection) {
                Bitmap target = Bitmap.createBitmap(24,24,Bitmap.Config.ARGB_8888);
                target.eraseColor(Color.RED);
                try {
                    for (int r = 0; r < 3; ++r) {
                        environment("projection-"+r);
                        for (int i = -20; i < 100; ++i) {
                            long begin = SystemClock.elapsedRealtimeNanos();
                            try (var frame = access.acquireScreenFrame()) {
                                assertEquals(top.bogey.touch_tool.service.ScreenFrame.Channel.PROJECTION, frame.channel());
                                long end = checkFrame(frame.bitmap(),target,Color.RED);
                                if (i >= 0) write("time","serial","projection",r,end-begin,null);
                            }
                            SystemClock.sleep(16);
                        }
                    }
                } finally {
                    target.recycle();
                }
            }
            try (var main = VisionPipeline.main(access, projection, projection ? 16 : 1);
                 var side = projection ? null : VisionPipeline.virtual(session, 16)) {
                if (!projection) changePage(session, side, automation);
                if (!projection) {
                    var service = DisplayCapability.displayService();
                    assertTrue(session.applyRotationLock(0));
                    service.runCommandOnDisplay(session.getDisplayId(),start + " --ez blue true");
                    SystemClock.sleep(1000);
                }
                measurePipeline(main, side, projection ? -1 : session.getDisplayId(), projection);
            }
        } finally {
            if (requested) ins.runOnMainSync(access::stopCapture);
            if (foreground != null) ins.runOnMainSync(foreground::finish);
            if (session != null) session.release();
            if (!projection) DisplayContractTest.restoreMode();
            shell(automation, start + " --ez finishProbe true");
        }
    }

    // 只打开测试包的单色页，在中心窗口复核颜色，不写入任何设备截图。
    private void capture(boolean virtual) throws Exception {
        var ins = InstrumentationRegistry.getInstrumentation();
        var automation = ins.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        String start = "am start -W -n " + ins.getContext().getPackageName() + "/" + DisplayTestActivity.class.getName();
        DisplaySession session = null;
        Bitmap target = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
        target.eraseColor(virtual ? Color.BLUE : Color.RED);
        try {
            if (virtual) {
                DisplayContractTest.connectRequestedChannel();
                var service = DisplayCapability.displayService();
                assertNotNull("需要已授权的显示通道", service);
                session = DisplaySession.create(service, 720, 1600, 320);
                session.addConsumer(this);
                var launch = service.runCommandOnDisplay(session.getDisplayId(), start + " --ez blue true");
                assertTrue(String.valueOf(launch.getOutput()), launch.getResult());
            } else {
                shell(automation, start);
                long deadline = SystemClock.uptimeMillis() + 10000;
                while (MainApplication.getInstance().getService() == null && SystemClock.uptimeMillis() < deadline)
                    SystemClock.sleep(100);
                assertNotNull("未连接无障碍服务", MainApplication.getInstance().getService());
            }
            SystemClock.sleep(800);
            String channel = virtual ? "virtual" : "accessibility";
            Bitmap previous = null;
            for (int r = 0; r < 3; r++) {
                environment(channel + "-" + r);
                for (int i = -20; i < 100; i++) {
                    long startNs = SystemClock.elapsedRealtimeNanos();
                    try (var lease = virtual ? null : MainApplication.getInstance().getService().acquireAccessibilityFrame()) {
                        Bitmap screen;
                        if (virtual) {
                            var frame = session.awaitTaskFrame(1000);
                            assertNotNull(frame);
                            screen = frame.bitmap();
                        } else {
                            screen = lease.bitmap();
                        }
                        long gotNs = SystemClock.elapsedRealtimeNanos();
                        assertNotNull(screen);
                        int x = screen.getWidth() / 2, y = screen.getHeight() / 2;
                        var options = new VisionEngine.Options(98, 1, null, 0, 0, 0, false, 0, 1,
                                new Rect(x - 12, y - 12, x + 12, y + 12));
                        var hit = VisionEngine.search(screen, target, options, null).first();
                        long endNs = SystemClock.elapsedRealtimeNanos();
                        if (i == -20) {
                            Bitmap patch = crop(screen, options.area());
                            var raw = java.nio.ByteBuffer.allocate(patch.getByteCount());
                            patch.copyPixelsToBuffer(raw);
                            var best = DisplayUtil.nativeMatchTemplate(patch, target, 1, null, false);
                            write("color", channel, screen.getColorSpace().getName(),
                                    Integer.toHexString(screen.getPixel(x, y)), Arrays.copyOf(raw.array(), 4), best.value);
                            patch.recycle();
                        }
                        assertEquals("测试页不可见", virtual ? Color.BLUE : Color.RED, screen.getPixel(x, y));
                        if (hit != null) assertEquals(options.area(), hit.area);
                        // 在同一帧做独立的 sRGB 对照。保留实际卡片路径的漏检，不将对照时间计入原路径。
                        long controlStart = SystemClock.elapsedRealtimeNanos();
                        Bitmap rgb = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
                        new Canvas(rgb).drawBitmap(screen, options.area(), new Rect(0, 0, 24, 24), null);
                        var control = VisionEngine.search(rgb, target, Mode.standard.options(98, 1), null).first();
                        long controlNs = SystemClock.elapsedRealtimeNanos() - controlStart;
                        rgb.recycle();
                        assertNotNull("同帧 sRGB 对照未命中", control);
                        if (i >= 0) write("time", screen.getWidth() + "x" + screen.getHeight(), channel, r,
                                endNs - startNs, new long[]{gotNs - startNs, endNs - gotNs}, screen == previous,
                                hit != null, controlNs, control.value);
                        previous = screen;
                        if (virtual) screen.recycle();
                    }
                }
            }
        } finally {
            target.recycle();
            if (virtual) {
                if (session != null) session.release();
                DisplayContractTest.restoreMode();
            } else {
                shell(automation, start + " --ez finishProbe true");
            }
        }
    }

    // 等待测试页启动命令完成。
    private static void shell(android.app.UiAutomation automation, String cmd) throws IOException {
        try (var in = new android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(cmd))) {
            byte[] buf = new byte[512];
            while (in.read(buf) != -1) { /* 读至命令结束 */ }
        }
    }

    // 阈值 100 涵盖两个像素完全相同的目标和一个改过角落像素的干扰项。
    private void perfect() throws Exception {
        boolean balanced = "perfectBalanced".equals(args.getString("visionSuite"));
        for (int threshold : new int[]{99,100}) {
            for (boolean empty : new boolean[]{false,true}) {
                String name = "multiple-" + threshold + (empty ? "-miss" : "-hit");
                try (var s = scene(320,224,48,true,false)) {
                    Rect left = new Rect(0,0,48,48), right = new Rect(272,176,320,224);
                    var canvas = new Canvas(s.screen);
                    if (!empty) {
                        canvas.drawBitmap(s.target,0,0,null);
                        canvas.drawBitmap(s.target,272,176,null);
                    }
                    canvas.drawBitmap(s.target,120,80,null);
                    s.screen.setPixel(167,127,Color.BLACK);
                    var options = balanced ? Mode.balanced.options(threshold,100)
                            : VisionEngine.Options.reference(threshold,100,null);
                    var ref = options.withEngine(null,true);
                    String[] first = new String[2];
                    for (int round=0;round<3;round++) {
                        environment(name+"-"+round);
                        for (int index=-20;index<100;index++) {
                            for (int j=0;j<2;j++) {
                                int k = (index+round+j)&1;
                                String mode = k==0 ? "reference" : (balanced ? "balanced" : "standard");
                                long begin = System.nanoTime();
                                var result = VisionEngine.search(s.screen,s.target,k==0 ? ref : options,null);
                                long ns = System.nanoTime()-begin;
                                String actual = JSON.toJson(hits(result.hits()));
                                if (first[k]==null) {
                                    first[k]=actual;
                                    var truth = new ArrayList<Rect>();
                                    if (!empty) { truth.add(left); truth.add(right); }
                                    if (threshold==99) truth.add(new Rect(120,80,168,128));
                                    write("result",name,mode,truth,hits(result.hits()));
                                }
                                assertEquals(name,first[k],actual);
                                if (threshold==99 && first[1-k]!=null) assertEquals(first[1-k],actual);
                                if (threshold==100 && k==1) {
                                    assertEquals(empty?0:2,result.hits().size());
                                    if (!empty) {
                                        assertEquals(left,result.hits().get(0).area);
                                        assertEquals(right,result.hits().get(1).area);
                                    }
                                }
                                if (index>=0) write("time",name,mode,round,ns,null);
                            }
                        }
                    }
                }
            }
        }
    }

    // 分辨率、模板边长和区域全交叉。阈值、位置、目标个数循环分布，独立标注所有目标。
    private void matrix(boolean all) throws Exception {
        int[] sides = {8,16,24,32,48,64,96,128,256,512};
        int[] scores = {60,70,80,85,90,95,98,100};
        int index = 0;
        for (int[] size : new int[][]{{720,1600},{1080,2400},{1220,2712},{1440,3200}}) {
            for (int side : sides) {
                environment("matrix-"+size[0]+"-"+side);
                try (var sample = scene(size[0],size[1],side,true,false)) {
                    Bitmap src = sample.screen;
                    Canvas canvas = new Canvas(src);
                    var rng = new Random(SEED + size[0] + side);
                    for (int percent : new int[]{100,50,25,10,0}) {
                        int threshold = scores[index % scores.length];
                        int position = (index/5 + index%5) % 4;
                        int kind = (index/10 + index%5) % 3;
                        if (all) {
                            for (int score : scores) for (int pos=0;pos<4;pos++) for (int type=0;type<3;type++)
                                matrixCase(sample, canvas, rng, size, side, percent, score, pos, type);
                        } else {
                            matrixCase(sample, canvas, rng, size, side, percent, threshold, position, kind);
                        }
                        index++;
                    }
                }
            }
        }
    }

    // 每个组合重新建立真值与缓存，失败记录带完整参数。
    private void matrixCase(Sample sample, Canvas canvas, Random rng, int[] size, int side,
                            int percent, int threshold, int position, int kind) throws Exception {
        Bitmap src = sample.screen;
        int w = percent == 0 ? side + 16 : (int) (size[0] * Math.sqrt(percent/100.0));
        int h = percent == 0 ? side + 16 : (int) (size[1] * Math.sqrt(percent/100.0));
        int x = (size[0]-w)/2, y = (size[1]-h)/2;
        Rect roi = new Rect(x,y,x+w,y+h);
        String id = "matrix/" + size[0] + "x" + size[1] + "/" + side + "/" + percent +
                "/" + threshold + "/" + position + "/" + kind;
        // 保留模板大于 ROI 的输入。多目标挤不下时仍放一个目标并核对实际数量。
        var truth = new ArrayList<Rect>();
        src.eraseColor(Color.rgb(25,36,19));
        if (w >= side && h >= side && kind != 2) {
            int left = x + switch (position) {
                case 0 -> 0;
                case 1 -> (w-side)/2;
                case 2 -> w-side;
                default -> rng.nextInt(w-side+1);
            };
            int top = y + switch (position) {
                case 0 -> 0;
                case 1 -> (h-side)/2;
                case 2 -> h-side;
                default -> rng.nextInt(h-side+1);
            };
            truth.add(new Rect(left,top,left+side,top+side));
            if (kind == 1) {
                int other = top-y >= side ? y : y+h-side;
                if (Math.abs(other-top) >= side) truth.add(new Rect(x,other,x+side,other+side));
            }
            for (var box : truth) canvas.drawBitmap(sample.target,box.left,box.top,null);
        }
        int limit = kind == 1 ? 100 : 1;
        var exact = new VisionEngine.Options(threshold,1,new double[]{1},0,0,0,false,3,limit,roi);
        write("truth",id,truth,threshold,limit);
        VisionEngine.trim();
        for (int phase=0;phase<3;phase++) {
            String mode = phase == 0 ? "reference" : phase == 1 ? "cold" : "warm";
            var opts = exact.withEngine(roi,phase==0);
            long begin = System.nanoTime();
            var result = VisionEngine.search(src,sample.target,opts,null);
            long elapsed = System.nanoTime()-begin;
            write("prediction",id,mode,hits(result.hits()),elapsed);
            if (phase > 0 && threshold == 100) {
                for (var hit : result.hits()) {
                    Bitmap found = crop(src,hit.area);
                    try {
                        assertTrue(id,sample.target.sameAs(found));
                    } finally {
                        found.recycle();
                    }
                }
            }
        }
    }

    // 仅显式指定的测试组会落盘，结束标记用于拒绝残缺报告。
    @Test public void run() throws Exception {
        String suite = args.getString("visionSuite");
        if (suite == null) return;
        System.loadLibrary("native");
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(new File(app.getCacheDir(), "vision-result.jsonl")))) {
            output = writer;
            environment("start");
            switch (suite) {
                case "perfect", "perfectBalanced" -> perfect();
                case "matrix", "matrixAll" -> matrix(suite.equals("matrixAll"));
                case "smoke", "bench" -> performance(false);
                case "full" -> performance(true);
                case "regions" -> regions();
                case "templates" -> templates();
                case "paired" -> pairedCache();
                case "multi" -> kernelColors();
                case "ssd" -> ssd();
                case "routed" -> routedSsd();
                case "correlation" -> correlation();
                case "plane" -> plane();
                case "cards" -> cards();
                case "batch" -> batch();
                case "pipeline", "projection" -> pipeline(suite.equals("projection"));
                case "sequence" -> sequence();
                case "threads" -> threads();
                case "features" -> features();
                case "strict" -> strict();
                case "bounds" -> bounds();
                case "integral" -> integral();
                case "generated", "featureGen" -> generated();
                case "virtual", "main" -> capture(suite.equals("virtual"));
                case "corpus", "holdout", "featureReal", "repeat100" -> corpus();
                default -> fail("未知测试组 " + suite);
            }
            environment("end");
        }
    }
}
