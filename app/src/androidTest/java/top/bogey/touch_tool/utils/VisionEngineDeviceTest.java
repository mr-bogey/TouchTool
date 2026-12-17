package top.bogey.touch_tool.utils;

import static org.junit.Assert.*;

import android.graphics.Rect;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ColorSpace;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.vision.VisionEngine;
import top.bogey.touch_tool.vision.VisionSequence;
import top.bogey.touch_tool.vision.VisionBatch;
import java.util.List;

// 接口契约与实际 JNI 一起验证。
@RunWith(AndroidJUnit4.class)
public class VisionEngineDeviceTest {
    @BeforeClass public static void load() {
        System.loadLibrary("native");
    }

    private static native double[] templateStats(Bitmap target);

    // 同内容共享，颜色和掩码原位变化均失效。读取前后核对有效段与 BGR 统计。
    @Test public void versionAndMask() {
        try (var init = VisionBaselineDeviceTest.scene(64, 64, 16, false, false)) {
            assertFalse(init.match(VisionBaselineDeviceTest.Mode.standard).isEmpty());
        }
        Bitmap target = Bitmap.createBitmap(11, 9, Bitmap.Config.ARGB_8888);
        target.setPixel(1, 1, Color.RED);
        target.setPixel(2, 1, Color.BLUE);
        target.setPixel(4, 1, Color.GREEN);
        target.setPixel(1, 2, Color.RED);
        Bitmap other = target.copy(Bitmap.Config.ARGB_8888, false);
        try {
            double[] base = templateStats(target);
            assertArrayEquals(base, templateStats(other), 0);
            assertArrayEquals(new double[]{base[0], base[1], 4, 3, 255, 255, 510, 65025, 65025, 130050,
                    63.75, 63.75, 127.5, 12192.1875, 12192.1875, 16256.25}, base, 0);
            target.setPixel(4, 1, Color.RED);
            double[] changed = templateStats(target);
            assertNotEquals(base[0], changed[0], 0);
            assertEquals(765, changed[6], 0);
            target.setPixel(4, 1, Color.TRANSPARENT);
            assertEquals(3, templateStats(target)[2], 0);
            target.eraseColor(Color.TRANSPARENT);
            assertNull(templateStats(target));
            assertArrayEquals(base, templateStats(other), 0);
            VisionEngine.trim();
            assertNotEquals(base[0], templateStats(other)[0], 0);
        } finally {
            other.recycle();
            target.recycle();
        }
    }

    // 重复访问新图触发真正的 LRU 淘汰。重新请求首张时必须重建，结果保持一致。
    @Test public void evictedTemplate() {
        try (var sample = VisionBaselineDeviceTest.scene(278, 278, 256, false, true)) {
            VisionEngine.trim();
            var target = sample.target();
            var mode = VisionBaselineDeviceTest.Mode.standard;
            var first = sample.match(mode).get(0);
            double[] original = templateStats(target);
            int color = target.getPixel(0, 0);
            for (int i = 0; i < 80; i++) {
                target.setPixel(0, 0, Color.rgb(i, 33, 91));
                templateStats(target);
                assertTrue(templateStats(target)[0] > 0);
            }
            target.setPixel(0, 0, color);
            templateStats(target);
            double[] rebuilt = templateStats(target);
            assertTrue(rebuilt[0] > original[0]);
            for (int i = 2; i < original.length; i++) assertEquals(original[i], rebuilt[i], 0);
            var last = sample.match(mode).get(0);
            assertEquals(first.area, last.area);
            assertEquals(first.value, last.value, 0);
        }
    }

    // 校验已缓存的多尺度、金字塔和边缘图不会污染原图。
    @Test public void transformations() {
        for (boolean masked : new boolean[]{true, false}) {
            try (var scene = VisionBaselineDeviceTest.scene(213, 171, 65, false, masked)) {
                for (var mode : VisionBaselineDeviceTest.Mode.values()) {
                    if (mode == VisionBaselineDeviceTest.Mode.colors) continue;
                    VisionEngine.trim();
                    var cold = scene.match(mode);
                    var hot = scene.match(mode);
                    assertEquals(cold.size(), hot.size());
                    for (int i = 0; i < cold.size(); ++i) {
                        assertEquals(cold.get(i).area, hot.get(i).area);
                        assertEquals(cold.get(i).value, hot.get(i).value, 0);
                        assertEquals(cold.get(i).scale, hot.get(i).scale, 0);
                    }
                }
                scene.target().eraseColor(Color.BLACK);
                assertTrue(scene.match(VisionBaselineDeviceTest.Mode.standard).isEmpty());
            }
        }
    }

    // 直接比较正式入口与独立 OpenCV 入口。纯色同分、临界分数、掩码及工作量回退均检查。
    @Test public void ssdGuard() {
        Bitmap src = Bitmap.createBitmap(139, 103, Bitmap.Config.ARGB_8888);
        Bitmap target = Bitmap.createBitmap(21, 17, Bitmap.Config.ARGB_8888);
        try {
            for (int percent : new int[]{89, 90, 95, 98, 99, 100}) {
                for (int delta : new int[]{80, 80, 0, 2, 3, 5, 6, 12, 13, 25, 26, 80}) {
                    for (boolean masked : new boolean[]{false, true}) {
                        target.eraseColor(Color.BLACK);
                        src.eraseColor(Color.rgb(delta, delta, delta));
                        if (masked) target.setPixel(11, 5, Color.TRANSPARENT);
                        var expected = DisplayUtil.nativeMatchTemplate(src, target, 1, null, false);
                        var actual = VisionEngine.search(src, target,
                                VisionEngine.Options.reference(percent, 1, null), null).first();
                        String id = percent + "/" + delta + "/" + masked;
                        if (expected.area.isEmpty() || expected.value < percent / 100.0) assertNull(id, actual);
                        else {
                            assertNotNull(id, actual);
                            assertEquals(id, expected.area, actual.area);
                            assertEquals(id, expected.value, actual.value, 0);
                        }
                    }
                }
            }
        } finally {
            target.recycle();
            src.recycle();
        }
    }

    // 迟到帧不能覆盖新结果，通道独立，缓存重读不得刷新时间戳。
    @Test public void frameOrdering() {
        var cache = new top.bogey.touch_tool.service.ScreenFrame.Cache(
                top.bogey.touch_tool.service.ScreenFrame.Channel.ACCESSIBILITY);
        var first = Bitmap.createBitmap(13, 17, Bitmap.Config.ARGB_8888);
        var late = Bitmap.createBitmap(13, 17, Bitmap.Config.ARGB_8888);
        try (var current = cache.publish(first, 101); var old = cache.publish(late, 99);
             var fallback = cache.publish(null, 104)) {
            assertTrue(late.isRecycled());
            assertSame(first, old.bitmap());
            assertSame(first, fallback.bitmap());
            assertEquals(101, fallback.startedAt());
            assertEquals(current.version(), fallback.version());
            assertEquals(top.bogey.touch_tool.service.ScreenFrame.Channel.ACCESSIBILITY, old.channel());
        } finally {
            cache.clear();
        }
        assertTrue(first.isRecycled());
    }

    // 两个读者交错退出、缓存替换及重复关闭均不得提前释放。
    @Test public void frameLifetime() {
        var cache = new top.bogey.touch_tool.service.ScreenFrame.Cache();
        Bitmap first = Bitmap.createBitmap(21, 23, Bitmap.Config.ARGB_8888);
        Bitmap second = Bitmap.createBitmap(22, 24, Bitmap.Config.ARGB_8888);
        try (var a = cache.publish(first); var b = cache.acquire(); var c = cache.publish(second)) {
            cache.clear();
            a.close();
            a.close();
            assertFalse(b.bitmap().isRecycled());
            assertFalse(c.bitmap().isRecycled());
            b.close();
            assertTrue(first.isRecycled());
        }
        assertTrue(second.isRecycled());
    }

    // 广色域纯红和 sRGB 纯红应一致；交换模板色域后也必须命中。
    @Test public void wideGamut() {
        org.junit.Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 26);
        Bitmap p3 = Bitmap.createBitmap(63, 45, Bitmap.Config.ARGB_8888, true,
                ColorSpace.get(ColorSpace.Named.DISPLAY_P3));
        Bitmap rgb = Bitmap.createBitmap(63, 45, Bitmap.Config.ARGB_8888);
        try {
            p3.eraseColor(Color.RED);
            rgb.eraseColor(Color.RED);
            var options = VisionEngine.Options.reference(98, 1, null);
            assertNotNull(VisionEngine.search(p3, rgb, options, null).first());
            assertNotNull(VisionEngine.search(rgb, p3, options, null).first());
            p3.eraseColor(Color.TRANSPARENT);
            assertNull(VisionEngine.search(rgb, p3, options, null).first());
        } finally {
            p3.recycle();
            rgb.recycle();
        }
    }

    // 多线程交错读奇数宽度、有行跨距的同一来源，同时触发内存回收。
    @Test public void concurrentRegions() throws Exception {
        var workers = Executors.newFixedThreadPool(4);
        try (var scene = VisionBaselineDeviceTest.scene(321, 241, 32, false, false)) {
            Future<?>[] jobs = new Future<?>[4];
            for (int i = 0; i < jobs.length; i++) {
                int index = i;
                jobs[i] = workers.submit(() -> {
                    for (int j = 0; j < 100; j++) {
                        if (index == 0 && j % 10 == 0) VisionEngine.trim();
                        int x = index % 2 == 0 ? 117 : 0;
                        var options = new VisionEngine.Options(98, 1, null, 0, index / 2, 0, false, 0,
                                1, new Rect(x, 69, x + 91, 164));
                        var hit = VisionEngine.search(scene.screen(), scene.target(), options, null).first();
                        if (x == 0) assertNull(hit);
                        else assertEquals(scene.truth().get(0), hit.area);
                    }
                });
            }
            for (var job : jobs) job.get();
            scene.screen().eraseColor(Color.BLACK);
            assertNull(VisionEngine.search(scene.screen(), scene.target(),
                    VisionEngine.Options.reference(90, 1, null), null).first());
        } finally {
            workers.shutdownNow();
        }
    }

    // 区域取交集、坐标仅偏移一次，外部修改参数不会改变已创建的搜索。
    @Test public void clippedRegion() {
        try (var scene = VisionBaselineDeviceTest.scene(192, 128, 32, false, false)) {
            Rect area = new Rect(50, 33, 800, 130);
            var options = VisionEngine.Options.reference(95, 1, area);
            area.setEmpty();
            assertEquals(50, options.area().left);
            var result = VisionEngine.search(scene.screen(), scene.target(), options, null);
            assertEquals(scene.truth().get(0), result.first().area);
            assertEquals("", result.reason());
            assertFalse(scene.screen().isRecycled());
            assertFalse(scene.target().isRecycled());
        }
    }

    // 区域、比例和方式交错切换，所有结果与同帧逐个搜索完全一致。
    @Test public void batchIsolation() {
        try (var sample = VisionBaselineDeviceTest.scene(208, 171, 36, false, false)) {
            var source = sample.screen();
            var target = sample.target();
            var items = new java.util.ArrayList<VisionBatch.Item>();
            for (int pass = 0; pass < 2; ++pass) {
                for (var mode : List.of(VisionBaselineDeviceTest.Mode.standard, VisionBaselineDeviceTest.Mode.gray,
                        VisionBaselineDeviceTest.Mode.pyramid, VisionBaselineDeviceTest.Mode.fast2,
                        VisionBaselineDeviceTest.Mode.edge, VisionBaselineDeviceTest.Mode.scales)) {
                    for (int i = 0; i < 2; ++i) items.add(new VisionBatch.Item(target, mode.options(90+i,1), 0));
                }
                items.add(new VisionBatch.Item(target, VisionEngine.Options.reference(98,1,
                        new Rect(1, 4, 58, 66)), 0));
            }
            var batch = VisionBatch.search(source, items, VisionBatch.Policy.EACH, items.size(), null);
            int matched = 0;
            for (int i = 0; i < items.size(); i++) {
                var ref = VisionEngine.search(source,target,items.get(i).options(),null).first();
                if (ref == null) continue;
                var hit = batch.hits().get(matched++);
                assertEquals(i, hit.index());
                assertEquals(ref.area, hit.match().area);
                assertEquals(ref.value, hit.match().value, 0);
                assertEquals(ref.scale, hit.match().scale, 0);
            }
            assertEquals(matched, batch.hits().size());
            var first = items.get(0);
            var top = new VisionBatch.Item(target, first.options(), 4);
            var ordered = List.of(first, top, items.get(items.size()-1));
            for (var policy : List.of(VisionBatch.Policy.ANY, VisionBatch.Policy.BEST))
                assertEquals(1, VisionBatch.search(source, ordered, policy, 2, null).hits().get(0).index());
            assertTrue(VisionBatch.search(source, ordered, VisionBatch.Policy.ALL, 1, null).hits().isEmpty());
            assertEquals(1, VisionBatch.search(source, ordered, VisionBatch.Policy.EACH, 1, null).hits().size());
            AtomicInteger polls = new AtomicInteger();
            var cancelled = VisionBatch.search(source, ordered, VisionBatch.Policy.EACH, 3,
                    () -> polls.incrementAndGet() > 4);
            assertTrue(cancelled.cancelled());
            assertTrue(cancelled.hits().isEmpty());
            source.eraseColor(Color.BLACK);
            assertTrue(VisionBatch.search(source, ordered, VisionBatch.Policy.EACH, 3, null).hits().isEmpty());
        }
    }

    // 切换对照引擎或调度后，旧的局部位置不能盖过其他位置的更高分。
    @Test public void sequenceSeparatesEngineAndPower() {
        for (boolean raw : new boolean[]{false,true}) {
            try (var sample = VisionBaselineDeviceTest.scene(112,88,16,true,false)) {
                var seq = new VisionSequence();
                var options = VisionEngine.Options.reference(90,1,null);
                var canvas = new android.graphics.Canvas(sample.screen());
                canvas.drawBitmap(sample.target(),70,10,null);
                sample.screen().setPixel(71,11,Color.GRAY);
                var first = new VisionEngine.Request(sample.screen(),sample.target(),options,null,null);
                assertEquals(70,seq.search(this,0,0,true,first).first().area.left);
                canvas.drawBitmap(sample.target(),2,51,null);
                assertEquals(70,seq.search(this,0,0,true,first).first().area.left);
                var changed = new VisionEngine.Options(90,1,null,0,0,0,false,0,1,null,raw,!raw);
                var next = new VisionEngine.Request(sample.screen(),sample.target(),changed,null,null);
                assertEquals(2,seq.search(this,0,0,true,next).first().area.left);
            }
        }
    }

    // 同一对象原位改像素、点击、旋转和会话切换后，不能把上一次的结果当作当前答案。
    @Test public void sequenceInvalidation() {
        try (var sample = VisionBaselineDeviceTest.scene(112, 88, 16, false, false)) {
            var seq = new VisionSequence();
            var opts = VisionEngine.Options.reference(90, 1, null);
            var request = new VisionEngine.Request(sample.screen(), sample.target(), opts, null, null);
            var original = new Rect(sample.truth().get(0));
            seq.search(this, 0, 0, false, request).first().area.setEmpty();
            assertEquals(original, seq.search(this, 0, 0, false, request).first().area);
            sample.screen().eraseColor(Color.BLACK);
            assertNull(seq.search(this, 0, 0, false, request).first());
            var canvas = new android.graphics.Canvas(sample.screen());
            canvas.drawBitmap(sample.target(), 70, 10, null);
            sample.screen().setPixel(71,11, Color.GRAY);
            assertEquals(70, seq.search(this, 0, 0, true, request).first().area.left);
            canvas.drawBitmap(sample.target(), 2, 51, null);
            assertEquals(70, seq.search(this, 0, 0, true, request).first().area.left);
            VisionSequence.afterClick();
            assertEquals(2, seq.search(this, 0, 0, true, request).first().area.left);
            assertEquals(2, seq.search(new Object(), 1, 1, true, request).first().area.left);
            var roi = VisionEngine.Options.reference(90, 1, new Rect(64,0,112,88));
            assertEquals(70, seq.search(this, 0, 0, false,
                    new VisionEngine.Request(sample.screen(), sample.target(), roi, null, null)).first().area.left);
            sample.target().eraseColor(Color.GREEN);
            assertNull(seq.search(this, 0, 0, false, request).first());
            sample.target().eraseColor(Color.BLACK);
            assertNotNull(seq.search(this, 0, 0, false, request).first());
            VisionEngine.trim();
            assertNotNull(seq.search(this, 0, 0, false, request).first());
            assertTrue(seq.search(this, 0, 0, false, new VisionEngine.Request(
                    sample.screen(), sample.target(), opts, null, () -> true)).hits().isEmpty());
        }
    }

    // 上次未命中后进入并行排除。取消回调仅由发起线程执行，取消后仍能读到新画面。
    @Test public void cancelDuringStripes() {
        try (var sample = VisionBaselineDeviceTest.scene(713, 541, 17, true, true)) {
            var options = VisionEngine.Options.reference(90, 1, null);
            assertNull(VisionEngine.search(sample.screen(), sample.target(), options, null).first());
            AtomicInteger polls = new AtomicInteger();
            Thread caller = Thread.currentThread();
            var result = VisionEngine.search(new VisionEngine.Request(sample.screen(), sample.target(), options,
                    null, () -> {
                        assertSame(caller, Thread.currentThread());
                        return polls.incrementAndGet() >= 3;
                    }));
            assertTrue(polls.get() >= 4);
            assertTrue(result.hits().isEmpty());
            assertEquals(MainApplication.getInstance().getString(R.string.cancel), result.reason());
            new android.graphics.Canvas(sample.screen()).drawBitmap(sample.target(), 352, 122, null);
            var hit = VisionEngine.search(sample.screen(), sample.target(), options, null).first();
            assertNotNull(hit);
            assertEquals(new Rect(352, 122, 369, 139), hit.area);
        }
    }

    // 在第二个比例开始时取消，即使第一项已命中也不能返回部分结果。
    @Test public void cancelBetweenScales() {
        try (var scene = VisionBaselineDeviceTest.scene(192, 128, 32, false, false)) {
            var options = new VisionEngine.Options(90, 1, new double[]{1, 0.8, 1.2}, 0, 0, 0, false, 0, 1, null);
            AtomicInteger polls = new AtomicInteger();
            var result = VisionEngine.search(new VisionEngine.Request(scene.screen(), scene.target(), options,
                    null, () -> polls.incrementAndGet() >= 3));
            assertEquals(4, polls.get());
            assertTrue(result.hits().isEmpty());
            assertEquals(MainApplication.getInstance().getString(R.string.cancel), result.reason());
            assertNotNull(VisionEngine.search(scene.screen(), scene.target(), options, null).first());
        }
    }

    // 参数越界统一限幅，缺图和无交集分别回报。
    @Test public void errorReasons() {
        try (var scene = VisionBaselineDeviceTest.scene(192, 128, 32, false, false)) {
            var app = MainApplication.getInstance();
            var options = VisionEngine.Options.reference(110, -1, new Rect(200, 0, 290, 50));
            assertEquals(100, options.similarity());
            assertEquals(1, options.limit());
            assertEquals(app.getString(R.string.vision_invalid_area),
                    VisionEngine.search(scene.screen(), scene.target(), options, null).reason());
            assertEquals(app.getString(R.string.vision_missing),
                    VisionEngine.search(null, scene.target(), options, null).reason());
        }
    }
}
