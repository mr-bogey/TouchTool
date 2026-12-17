package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.*;
import static top.bogey.touch_tool.ui.blueprint.CanvasDeviceTest.*;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.RenderNode;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.PixelCopy;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import org.junit.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;

/** 对比同一组卡片在硬件窗口启用和释放共享纹理后的像素。 */
public class CanvasTextureDeviceTest {
    private record Scene(FrameLayout host, BlueprintRenderer renderer, BlueprintRenderer.Layer top) {}

    private static Scene mountGroup(Activity activity, boolean night, float scale) {
        Context c = context(night);
        FrameLayout host = new FrameLayout(c) {
            @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
                BlueprintRenderer.prepareCoverage(this);
                super.dispatchDraw(canvas);
            }
        };
        host.setBackgroundColor(night ? 0xff181818 : 0xffededed);
        BlueprintRenderer renderer = new BlueprintRenderer();
        BlueprintRenderer.Layer top = null;
        Task task = new Task();
        for (int i = 0; i < 12; i++) {
            DelayAction action = new DelayAction();
            action.setPos(i, i);
            action.setDescription("应用启动后\n等待页面稳定");
            action.setExpandType(Action.ExpandType.FULL);
            action.getDelay().setValue(new PinValueArea(500, 500));
            task.addAction(action);
            var stamp = renderer.resolve(c, task, action);
            if (top != null) assertSame(top.stamp, stamp);
            top = new BlueprintRenderer.Layer(c, action, stamp);
            top.position(scale, 5f, 40, 240);
            host.addView(top, stamp.width(), stamp.height());
        }
        activity.addContentView(host, new ViewGroup.LayoutParams(-1, -1));
        return new Scene(host, renderer, top);
    }

    private static Bitmap capture(Activity activity, BlueprintRenderer.Layer layer) throws Exception {
        SystemClock.sleep(150);
        var done = new CompletableFuture<Integer>();
        Bitmap result = ui(() -> {
            int[] origin = new int[2];
            layer.getLocationInWindow(origin);
            int w = Math.round(layer.getWidth() * layer.getScaleX());
            int h = Math.round(layer.getHeight() * layer.getScaleY());
            Bitmap pixels = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Rect rect = new Rect(origin[0], origin[1], origin[0] + w, origin[1] + h);
            PixelCopy.request(activity.getWindow(), rect, pixels, done::complete, new Handler(Looper.getMainLooper()));
            return pixels;
        });
        assertEquals(PixelCopy.SUCCESS, (int) done.get(5, TimeUnit.SECONDS));
        return result;
    }

    // 直接读取最终窗口，不复用绘制命令，也不对两张图再做缩放。
    private static boolean compare(Bitmap a, Bitmap b, String name) {
        int w = a.getWidth(), h = a.getHeight();
        int[] left = new int[w], right = new int[w];
        long sum = 0;
        int outliers = 0, contrast = 0;
        for (int y = 0; y < h; y++) {
            a.getPixels(left, 0, w, 0, y, w, 1);
            b.getPixels(right, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int d = 0;
                for (int shift = 0; shift < 32; shift += 8) {
                    int channel = (left[x] >>> shift) & 255;
                    d = Math.max(d, Math.abs(channel - ((right[x] >>> shift) & 255)));
                }
                if (Math.abs((left[x] & 255) - (left[0] & 255)) > 96) contrast++;
                sum += d;
                if (d > 32) outliers++;
            }
        }
        float area = (float) w * h, mean = sum / area, fraction = outliers / area;
        Log.i("R7Texture", name + " mean=" + mean + " fraction=" + fraction);
        return contrast > .01f * area && mean <= 4 && fraction <= .02f;
    }

    // 多个不同内容同时占用纹理，达到预算后只走矢量。切换倍率也不能复用错误分辨率。
    @Test public void poolBoundAndDrop() throws Exception {
        org.junit.Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 29);
        Context c = Bench.foreground(false);
        ui(() -> {
            var renderer = new BlueprintRenderer();
            var stamps = new java.util.ArrayList<BlueprintRenderer.Stamp>();
            var node = new RenderNode("BlueprintTexture");
            node.setPosition(0, 0, 1600, 1600);
            var canvas = node.beginRecording();
            int hits = 0;
            try {
                for (int i = 0; i == hits && i < 256; i++) {
                    var task = new Task();
                    var action = new DelayAction();
                    action.setDescription("测试纹理 " + i);
                    action.setExpandType(Action.ExpandType.FULL);
                    action.setPos(i, i);
                    task.addAction(action);
                    var stamp = renderer.resolve(c, task, action);
                    stamps.add(stamp);
                    var texture = stamp.texture();
                    for (int j = 0; j < BlueprintTexture.MIN_LAYERS - 1; j++) texture.attach();
                    assertFalse(texture.draw(canvas, stamp, 1));
                    texture.attach();
                    if (texture.draw(canvas, stamp, 1)) {
                        assertFalse(texture.draw(canvas, stamp, .75f));
                        hits++;
                    }
                    assertTrue(texture.bytes() <= BlueprintTexture.Pool.LIMIT);
                }
                assertTrue(hits > 0 && hits < stamps.size());
            } finally {
                node.endRecording();
                node.discardDisplayList();
                for (var stamp : stamps) {
                    for (int j = 0; j < BlueprintTexture.MIN_LAYERS; j++) stamp.texture().detach();
                }
            }
            assertEquals(0, stamps.get(0).texture().bytes());
            renderer.clear();
            return null;
        });
    }

    // 在相同窗口来回切换遮挡裁剪。移走上层后必须能重新看到原先盖住的内容。
    @Test public void overlappingRow() throws Exception {
        Activity activity = Bench.foreground(false);
        var old = BlueprintRenderer.CLIP_OVERLAP;
        int failed = 0;
        try {
            for (boolean night : new boolean[]{false, true}) {
                for (float scale : new float[]{.2f, .4f, .75f, 1f}) {
                    Scene scene = ui(() -> {
                        BlueprintRenderer.CLIP_OVERLAP = true;
                        Scene group = mountGroup(activity, night, scale);
                        for (int i = 0; i < group.host.getChildCount(); i++) {
                            var layer = (BlueprintRenderer.Layer) group.host.getChildAt(i);
                            layer.position(scale, 80f * scale, 40, 240);
                            layer.setY(240);
                        }
                        return group;
                    });
                    try {
                        var back = ui(() -> (BlueprintRenderer.Layer) scene.host.getChildAt(0));
                        await(() -> back.painted && !back.getClipToOutline());
                        Bitmap clipped = capture(activity, back);
                        ui(() -> {
                            BlueprintRenderer.CLIP_OVERLAP = false;
                            scene.host.invalidate();
                            return null;
                        });
                        await(back::getClipToOutline);
                        Bitmap full = capture(activity, back);
                        String name = "overlap night=" + night + " scale=" + scale;
                        if (!compare(clipped, full, name)) failed++;
                        ui(() -> {
                            BlueprintRenderer.CLIP_OVERLAP = true;
                            scene.host.removeViews(1, scene.host.getChildCount() - 1);
                            return null;
                        });
                        Bitmap revealed = capture(activity, back);
                        assertFalse(name, clipped.sameAs(revealed));
                        assertTrue(ui(back::getClipToOutline));
                        clipped.recycle();
                        full.recycle();
                        revealed.recycle();
                    } finally {
                        ui(() -> {
                            ((ViewGroup) scene.host.getParent()).removeView(scene.host);
                            scene.renderer.clear();
                            return null;
                        });
                    }
                }
            }
        } finally {
            BlueprintRenderer.CLIP_OVERLAP = old;
        }
        assertEquals(0, failed);
    }

    // 在真实相机平移期间把遮挡者替换成原生编辑器。必须先恢复下层，再绘制下一帧。
    @Test public void editDuringPan() throws Exception {
        Task task = Bench.chain(100, false);
        for (int i = 0; i < task.getActions().size(); i++) {
            Action item = task.getActions().get(i);
            if (i == 1 || i == 2) item.setPos((i - 1) * 4, 0);
            else if (i >= 3 && i < 15) item.setPos(i - 8, i + 5);
            else item.setPos(500, i * 30);
        }
        Action a = task.getActions().get(1), b = task.getActions().get(2);
        var layout = mount(task);
        try {
            await(() -> find(layout, a) instanceof BlueprintRenderer.Layer first
                    && find(layout, b) instanceof BlueprintRenderer.Layer second
                    && first.painted && second.painted && first.stamp.texture().bytes() > 0
                    && (!first.getClipToOutline() || !second.getClipToOutline()));
            var back = ui(() -> {
                var first = (BlueprintRenderer.Layer) find(layout, a);
                var second = (BlueprintRenderer.Layer) find(layout, b);
                var lower = layout.indexOfChild(first) < layout.indexOfChild(second) ? first : second;
                assertFalse(lower.getClipToOutline());
                layout.panBy(42, 16);
                return lower;
            });
            var ready = CardLayoutView.class.getDeclaredField("panCoverageReady");
            ready.setAccessible(true);
            await(() -> ready.getBoolean(layout));
            ui(() -> {
                Action upper = back.action == a ? b : a;
                assertSame(upper, layout.getActionCard(upper).getAction());
                assertFalse(ready.getBoolean(layout));
                return null;
            });
            await(() -> back.getClipToOutline() && back.isAttachedToWindow());
            ui(() -> {
                layout.releaseOffscreenCards();
                assertEquals(0, back.stamp.texture().bytes());
                return null;
            });
        } finally {
            unmount(layout);
        }
    }

    @Test public void pixelCopyAfterTrim() throws Exception {
        Activity activity = Bench.foreground(false);
        int failed = 0;
        for (boolean night : new boolean[]{false, true}) {
            for (float scale : new float[]{.2f, .4f, .75f, 1f}) {
                Scene scene = ui(() -> mountGroup(activity, night, scale));
                try {
                    await(() -> scene.top.painted);
                    int bytes = ui(() -> {
                        BlueprintTexture texture = scene.top.stamp.texture();
                        assertTrue(texture.matches(scale));
                        assertTrue(texture.bytes() > 0 && texture.bytes() <= BlueprintTexture.Pool.LIMIT);
                        return texture.bytes();
                    });
                    Bitmap dense = capture(activity, scene.top);
                    ui(() -> {
                        scene.renderer.clear();
                        assertEquals(0, scene.top.stamp.texture().bytes());
                        for (int i = 0; i < scene.host.getChildCount(); i++) scene.host.getChildAt(i).invalidate();
                        return null;
                    });
                    Bitmap vector = capture(activity, scene.top);
                    String name = "night=" + night + " scale=" + scale + " bytes=" + bytes;
                    if (!compare(dense, vector, name)) failed++;
                    dense.recycle();
                    vector.recycle();
                } finally {
                    ui(() -> {
                        ((ViewGroup) scene.host.getParent()).removeView(scene.host);
                        scene.renderer.clear();
                        return null;
                    });
                }
            }
        }
        assertEquals(0, failed);
    }
}
