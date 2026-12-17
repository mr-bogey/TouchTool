package top.bogey.touch_tool.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;

@RunWith(AndroidJUnit4.class)
public class VisionMatchDeviceTest {
    private static final double[] SCALES = {0.8, 1, 1.2};

    @BeforeClass
    public static void loadNative() {
        System.loadLibrary("native");
    }

    // 固定图案含重复目标、纯色背景和不同大小的色块。
    private static Bitmap scene(int width, int height) {
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.WHITE);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint();
        for (int y = 0; y < height - 128; y += 160) {
            paint.setColor(Color.LTGRAY);
            canvas.drawRect(120, y + 32, width - 20, y + 46, paint);
            paint.setColor(Color.DKGRAY);
            canvas.drawRect(120, y + 64, width / 2, y + 72, paint);
        }
        for (int y : new int[]{32, height - 128}) {
            paint.setColor(Color.RED);
            canvas.drawRect(32, y, 96, y + 64, paint);
            paint.setColor(Color.BLUE);
            canvas.drawRect(56, y + 8, 80, y + 56, paint);
            paint.setColor(Color.GREEN);
            canvas.drawRect(40, y + 32, 64, y + 48, paint);
        }
        return bitmap;
    }

    // 结果包含顺序、区域、原始浮点分数及比例，便于跨版本逐项对照。
    private static String signature(List<MatchResult> results) {
        StringBuilder text = new StringBuilder();
        for (MatchResult result : results) {
            text.append(result.area.toShortString()).append('@').append(result.value)
                    .append('/').append(result.scale).append(' ');
        }
        return text.toString();
    }

    // 仅显式传入 -e visionBench true 时计时，常规测试不设机型相关的耗时门槛。
    private static void measure(String name, Supplier<List<MatchResult>> match) {
        String expected = signature(match.get());
        long[] times = new long[9];
        for (int i = 0; i < times.length; i++) {
            long start = System.nanoTime();
            List<MatchResult> results = match.get();
            times[i] = System.nanoTime() - start;
            assertEquals(expected, signature(results));
        }
        Arrays.sort(times);
        Log.i("VisionBench", name + " medianMs=" + times[4] / 1e6 + " results=" + expected);
    }

    @Test
    public void benchmark() {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("visionBench"))) return;
        Bitmap src = scene(1080, 2400);
        Bitmap template = Bitmap.createBitmap(src, 16, 16, 96, 96);
        measure("single", () -> List.of(DisplayUtil.nativeMatchTemplate(src, template, 2, null, false)));
        measure("all", () -> DisplayUtil.nativeMatchAllTemplate(src, template, 90, 2, null, false));
        measure("edges", () -> List.of(DisplayUtil.nativeMatchTemplate(src, template, 1, SCALES, true)));
        measure("pyramid", () -> DisplayUtil.nativeMatchAllTemplatePyramid(src, template, 85, SCALES, false, 3));
        measure("red", () -> DisplayUtil.nativeMatchColor(src, new int[]{255, 0, 0}, 90));
        measure("green", () -> DisplayUtil.nativeMatchColor(src, new int[]{0, 255, 0}, 90));
        measure("dense", () -> DisplayUtil.nativeFindMultiColors(src,
                new int[]{Color.WHITE, Color.RED, Color.BLUE}, new int[]{1, 0, 25, 8}, 10, 1));
        measure("sparse", () -> DisplayUtil.nativeFindMultiColors(src,
                new int[]{Color.BLUE, Color.GREEN}, new int[]{-16, 24}, 10, 1));
        measure("miss", () -> DisplayUtil.nativeFindMultiColors(src,
                new int[]{Color.WHITE, Color.BLUE, Color.MAGENTA}, new int[]{25, 8, 30, 10}, 10, 50));
    }

    // 可选的实图对比。将 docs/ui/images/src/dialog-app-list.png 放入调试包 cache 目录。
    @Test
    public void screenshotBenchmark() {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("visionScreenshot"))) return;
        File cache = InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir();
        Bitmap src = BitmapFactory.decodeFile(new File(cache, "dialog-app-list.png").getPath());
        assertNotNull("请将 dialog-app-list.png 放入调试包 cache 目录", src);
        Bitmap template = Bitmap.createBitmap(src, 184, 960, 144, 144);
        measure("screenImage", () -> List.of(DisplayUtil.nativeMatchTemplate(src, template, 2, null, false)));
        measure("screenColor", () -> DisplayUtil.nativeMatchColor(src, new int[]{235, 230, 239}, 97));
    }

    // 模板横跨分段边界，背景带固定噪声，非满分结果可检出计算精度变化。
    @Test
    public void crossingBand() {
        int width = 513, height = 1101;
        int[] pixels = new int[width * height];
        Random random = new Random(231);
        for (int i = 0; i < pixels.length; i++) pixels[i] = random.nextInt() | Color.BLACK;
        Bitmap src = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
        int[] sides = {32, 48, 75};
        double[] baseline = {0.99844557, 0.99885195, 0.99983370};
        for (int i = 0; i < sides.length; i++) {
            int side = sides[i];
            int x = width - side, y = 414 - side / 2;
            Bitmap template = Bitmap.createBitmap(src, x, y, side, side).copy(Bitmap.Config.ARGB_8888, true);
            template.setPixel(1, 1, Color.WHITE);
            MatchResult best = DisplayUtil.nativeMatchTemplate(src, template, 1, null, false);
            assertEquals(new Rect(x, y, width, y + side), best.area);
            assertEquals(baseline[i], best.value, 0.00001);
            Log.i("VisionCheck", "side=" + side + " score=" + best.value);
        }
    }

    // 首色恰有 4096 个时用平均差；多一个就要求偏移色的每个通道都在容差内。
    @Test
    public void densityBoundary() {
        Bitmap src = Bitmap.createBitmap(65, 65, Bitmap.Config.ARGB_8888);
        src.eraseColor(Color.BLACK);
        Paint paint = new Paint();
        paint.setColor(Color.WHITE);
        new Canvas(src).drawRect(0, 0, 64, 64, paint);
        int[] colors = {Color.WHITE, Color.rgb(25, 0, 0)};
        int[] offsets = {1, 0};
        List<MatchResult> sparse = DisplayUtil.nativeFindMultiColors(src, colors, offsets, 10, 1);
        assertEquals(new Rect(63, 0, 65, 1), sparse.get(0).area);
        src.setPixel(0, 64, Color.WHITE);
        assertTrue(DisplayUtil.nativeFindMultiColors(src, colors, offsets, 10, 1).isEmpty());
        assertEquals(50, DisplayUtil.nativeFindMultiColors(src, new int[]{Color.WHITE, Color.BLACK},
                offsets, 0, 50).size());
    }

    @Test
    public void templateAndColor() {
        Bitmap src = scene(320, 480);
        Bitmap template = Bitmap.createBitmap(src, 16, 16, 96, 96);
        List<MatchResult> hits = DisplayUtil.nativeMatchAllTemplate(src, template, 90, 2, null, false);
        assertEquals(2, hits.size());
        assertTrue(hits.stream().allMatch(hit -> hit.value > 0.99 && hit.area.left == 16));
        assertFalse(DisplayUtil.nativeMatchColor(src, new int[]{255, 0, 0}, 90).isEmpty());
        assertTrue(DisplayUtil.nativeMatchColor(src, new int[]{255, 0, 255}, 100).isEmpty());
    }

    // 核对纯色、透明掩码和边缘模板，以及原位修改后的重搜。
    @Test
    public void masksAndFreshPixels() {
        Bitmap src = scene(320, 480);
        Bitmap template = Bitmap.createBitmap(src, 16, 16, 96, 96);
        Bitmap transparent = template.copy(Bitmap.Config.ARGB_8888, true);
        transparent.setHasAlpha(true);
        transparent.setPixel(0, 0, Color.TRANSPARENT);
        List<MatchResult> masked = DisplayUtil.nativeMatchAllTemplate(src, transparent, 99, 2, null, false);
        assertEquals(2, masked.size());
        Bitmap flat = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        flat.eraseColor(Color.BLUE);
        assertTrue(DisplayUtil.nativeMatchTemplate(src, flat, 1, null, false).value > 0.99);
        List<MatchResult> edges = DisplayUtil.nativeMatchAllTemplatePyramid(src, template, 80, SCALES, true, 1);
        assertFalse(edges.isEmpty());
        assertEquals(16, edges.get(0).area.left);
        src.eraseColor(Color.BLACK);
        assertTrue(DisplayUtil.nativeMatchAllTemplatePyramid(src, template, 80, SCALES, true, 1).isEmpty());
        assertTrue(DisplayUtil.nativeMatchAllTemplate(src, transparent, 99, 2, null, false).isEmpty());
    }

    @Test
    public void fullAreaKeepsCallerBitmapsAlive() {
        Bitmap original = scene(320, 480);
        Bitmap source = original.copy(Bitmap.Config.ARGB_8888, false);
        original.recycle();
        Bitmap template = Bitmap.createBitmap(source, 24, 24, 48, 48);
        Rect all = new Rect(0, 0, source.getWidth(), source.getHeight());
        try {
            // 整图裁剪可能直接返回不可变输入。依次复用同一张图，覆盖所有匹配入口。
            for (int i = 0; i < 2; i++) {
                assertNotNull(DisplayUtil.matchTemplate(source, template, all, 80));
                assertFalse(source.isRecycled());
                DisplayUtil.matchAllTemplate(source, template, all, 80, 0, false);
                assertFalse(source.isRecycled());
                DisplayUtil.matchAllTemplatePyramid(source, template, all, 80, SCALES, false, 1);
                assertFalse(source.isRecycled());
                DisplayUtil.matchColor(source, Color.BLUE, all, 100);
                assertFalse(source.isRecycled());
                DisplayUtil.matchMultiColors(source, new int[]{Color.BLUE, Color.GREEN},
                        new int[]{-16, 24}, 0, all, 2);
                assertFalse(source.isRecycled());
                assertFalse(template.isRecycled());
            }
        } finally {
            template.recycle();
            source.recycle();
        }
    }

    @Test
    public void offsetBoundsAndOrder() {
        Bitmap src = scene(320, 480);
        List<Rect> hits = DisplayUtil.matchMultiColors(src, new int[]{Color.BLUE, Color.GREEN},
                new int[]{-16, 24}, 0, new Rect(20, 30, 100, 110), 2);
        assertEquals(List.of(new Rect(40, 40, 57, 65), new Rect(41, 40, 58, 65)), hits);
    }
}
