package top.bogey.touch_tool.bean.action.image;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.service.ScreenFrame;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.vision.VisionEngine;
import top.bogey.touch_tool.utils.MatchResult;

@RunWith(AndroidJUnit4.class)
public class ImageMatchModesDeviceTest {
    @BeforeClass public static void loadNative() {
        System.loadLibrary("native");
    }

    private static Action[] cards() {
        return new Action[]{new FindImageAction(), new FindImagesAction(), new IsImageExistAction(), new TouchImageAction()};
    }

    private static Pin pin(Action action, int title) {
        return action.getPins().stream().filter(p -> p.getTitleId() == title).findFirst().orElseThrow();
    }

    private static ImageMatchPins options(Action action) {
        return ((ImageMatchPins.Owner) action).imageOptions();
    }

    private static Bitmap solid(int w, int h, int color) {
        Bitmap image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        image.eraseColor(color);
        return image;
    }

    // 与问题复现使用同一张 96 像素模板。
    private static Bitmap icon() {
        Bitmap icon = solid(96, 96, Color.WHITE);
        Paint paint = new Paint();
        Canvas canvas = new Canvas(icon);
        paint.setColor(Color.RED);
        canvas.drawRect(16, 16, 80, 80, paint);
        paint.setColor(Color.BLUE);
        canvas.drawRect(40, 24, 64, 72, paint);
        paint.setColor(Color.GREEN);
        canvas.drawRect(24, 48, 48, 64, paint);
        return icon;
    }

    // 一批只取一帧，重复目标保留原下标，重载后使用相同策略。
    @Test public void batchPinsAndRunControl() throws Exception {
        Bitmap src = solid(320, 480, Color.WHITE);
        new Canvas(src).drawBitmap(icon(), 64, 64, null);
        Task task = new Task();
        var frames = new java.util.concurrent.atomic.AtomicInteger();
        TaskRunnable run = new TaskRunnable(task, null) {
            @Override public ScreenFrame acquireVisionFrame() {
                frames.incrementAndGet();
                return ScreenFrame.borrowed(src);
            }
        };
        var card = new FindImageBatchAction();
        task.addAction(card);
        PinList targets = pin(card, R.string.vision_targets).getValue();
        for (Bitmap bitmap : List.of(solid(32,32,Color.MAGENTA), icon(), icon())) {
            var image = new PinImage();
            image.setImage(bitmap);
            targets.add(image);
        }
        for (int i = 0; i < 4; i++) {
            pin(card, R.string.vision_policy).getValue(PinSingleSelect.class).setIndex(i);
            assertEquals(i != 2, card.find(run));
            assertEquals(i+1, frames.get());
            int expected = i == 0 ? 2 : i == 2 ? 0 : 1;
            for (int id : new int[]{R.string.vision_indices, R.string.vision_scores, R.string.vision_regions})
                assertEquals(expected, pin(card, id).getValue(PinList.class).size());
            for (int j = 0; j < expected; j++) {
                assertEquals(j+1, ((PinInteger)pin(card, R.string.vision_indices).getValue(PinList.class).get(j)).intValue());
                assertEquals(new Rect(64,64,160,160), ((PinArea)pin(card, R.string.vision_regions)
                        .getValue(PinList.class).get(j)).getValue());
            }
        }
        pin(card, R.string.vision_engine).getValue(PinSingleSelect.class).setIndex(1);
        var restored = (FindImageBatchAction) GsonUtil.gson.fromJson(GsonUtil.gson.toJsonTree(card), Action.class);
        assertTrue(restored.imageOptions().resolve(run, ImageMatchPins.Mode.SMART).openCv());
        assertEquals(3, pin(restored, R.string.vision_policy).getValue(PinSingleSelect.class).getIndex());
        assertTrue(restored.find(run));
        var all = new FindImagesAction();
        task.addAction(all);
        pin(all, R.string.find_images_action_template).getValue(PinImage.class).setImage(icon());
        assertTrue(all.find(run));
        src.eraseColor(Color.BLACK);
        assertFalse(all.find(run));
        assertFalse(card.find(run));
        var wake = new java.util.concurrent.CountDownLatch(1);
        run.forcePause();
        Thread worker = new Thread(() -> { run.sleep(5); if (card.find(run)) wake.countDown(); });
        try {
            worker.start();
            Thread.sleep(100);
            assertTrue(worker.isAlive());
            new Canvas(src).drawBitmap(icon(), 64, 64, null);
            run.forceResume();
            assertTrue(wake.await(4, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            run.stop();
            worker.join(2000);
        }
        assertFalse(card.find(run));
        assertTrue(pin(card, R.string.vision_indices).getValue(PinList.class).isEmpty());
    }

    // 默认值、复制、旧下拉值均不能重新启用未通过准确率门槛的速度档。
    @Test public void smartPreferenceGate() {
        for (Action card : cards()) {
            PinSingleSelect value = pin(card, R.string.vision_preference).getValue();
            assertEquals(List.of("精度优先","均衡"),value.getOptions());
            assertEquals(3,options(card).resolve(null,ImageMatchPins.Mode.SMART).smart());
            value.setIndex(1);
            assertEquals(1,options(card.copy()).resolve(null,ImageMatchPins.Mode.SMART).smart());
            value.setOptions(new java.util.ArrayList<>(List.of("均衡","速度优先","精度优先")));
            value.setIndex(1);
            assertEquals(3,options(card).resolve(null,ImageMatchPins.Mode.SMART).smart());
            Action restored = GsonUtil.gson.fromJson(GsonUtil.gson.toJsonTree(card), Action.class);
            assertEquals(3,options(restored).resolve(null,ImageMatchPins.Mode.SMART).smart());
            assertEquals(2,pin(restored,R.string.vision_preference).getValue(PinSingleSelect.class).getOptions().size());
        }
    }

    @Test public void sevenModesUseSameOptionsInPreviewAndTask() {
        Bitmap target = icon();
        Bitmap src = solid(320, 480, Color.WHITE);
        new Canvas(src).drawBitmap(target, 64, 64, null);
        for (Action action : cards()) {
            Task task = new Task();
            task.addAction(action);
            TaskRunnable runnable = new TaskRunnable(task, null);
            PinSingleSelect mode = pin(action, R.string.vision_mode).getValue();
            assertEquals(7, mode.getOptions().size());
            assertEquals(ImageMatchPins.Mode.SMART, options(action).selected());
            for (int i = 0; i < 7; i++) {
                mode.setIndex(i);
                ImageMatchPins pins = options(action);
                VisionEngine.Options preview = pins.resolve(null, pins.selected());
                VisionEngine.Options run = pins.resolve(runnable, pins.selected());
                assertArrayEquals(preview.scales(), run.scales(), 0);
                assertEquals(preview.levels(), run.levels());
                assertEquals(preview.downsample(), run.downsample());
                MatchResult result = pins.run(runnable, src, target).first();
                String label = action.getType() + "/" + mode.getValue();
                assertNotNull(label, result);
                assertEquals(label, new Rect(64, 64, 160, 160), result.area);
                assertEquals(100, pin(action, R.string.vision_ratio).getValue(PinInteger.class).intValue());
                assertEquals(i, options(action.copy()).selected().ordinal());
            }
        }
    }

    @Test public void legacyRoundTripKeepsPinsAndLinks() {
        for (Action action : cards()) {
            ImageMatchPins pins = options(action);
            pins.scale.getValue(PinSingleSelect.class).setIndex(4);
            pins.canny.getValue(PinBoolean.class).setValue(true);
            pins.scale.getLinks().put("test-pin", "test-action");
            int size = action.getPins().indexOf(pin(action, R.string.vision_mode));
            JsonObject doc = GsonUtil.gson.toJsonTree(action).getAsJsonObject();
            JsonArray array = doc.getAsJsonArray("pins");
            while (array.size() > size) array.remove(size);
            Action restored = GsonUtil.gson.fromJson(doc, Action.class).copy();
            ImageMatchPins loaded = options(restored);
            assertEquals(ImageMatchPins.Mode.LEGACY, loaded.selected());
            assertEquals(pins.scale.getLinks(), loaded.scale.getLinks());
            assertTrue(loaded.canny.getValue(PinBoolean.class).getValue());
            assertEquals(1.2, loaded.resolve(null, loaded.selected()).scales()[0], 0);
            for (int i = 0; i < size; i++) assertEquals(action.getPins().get(i).getId(), restored.getPins().get(i).getId());
            pin(restored, R.string.vision_mode).getValue(PinSingleSelect.class).setIndex(1);
            assertEquals(1.0, loaded.resolve(new TaskRunnable(new Task(), null), loaded.selected()).scales()[0], 0);
            assertTrue(loaded.scale.isLinked());
        }
    }

    @Test public void safePyramidFindsAllAndRespectsLimit() {
        Bitmap src = solid(1080, 1920, Color.WHITE), target = icon();
        Canvas canvas = new Canvas(src);
        canvas.drawBitmap(target, 128, 128, null);
        List<MatchResult> one = DisplayUtil.nativeMatchAllTemplatePyramid(src, target, 80, null, false, 4);
        assertEquals(1, one.size());
        for (int y = 0; y < 5; y++) for (int x = 0; x < 5; x++)
            canvas.drawBitmap(target, 128 + 160 * x, 128 + 160 * y, null);
        FindImagesAction action = new FindImagesAction();
        ImageMatchPins pins = action.imageOptions();
        pin(action, R.string.vision_mode).getValue(PinSingleSelect.class).setIndex(5);
        assertEquals(25, pins.run(null, src, target).hits().size());
        pin(action, R.string.vision_limit).getValue(PinInteger.class).setValue(9);
        assertEquals(9, pins.run(null, src, target).hits().size());
    }

    @Test public void masksAndFlatEdgesDoNotProduceFalseHits() {
        Bitmap blue = solid(160, 128, Color.BLUE), red = solid(32, 32, Color.RED);
        ImageMatchPins pins = options(new FindImageAction());
        var edge = pins.resolve(null, ImageMatchPins.Mode.EDGE);
        assertNull(VisionEngine.search(blue, red, edge, null).first());
        assertNull(DisplayUtil.matchTemplateResult(blue, red, null, 80, 1, true));
        red.eraseColor(Color.TRANSPARENT);
        assertNull(VisionEngine.search(blue, red, edge, null).first());
        new Canvas(red).drawBitmap(solid(18, 18, Color.BLUE), 8, 8, null);
        assertNotNull(VisionEngine.search(blue, red, edge, null).first());
    }

    @Test public void denseColorIsBoundedAndEmptyAreaDoesNotClick() {
        Bitmap src = solid(512, 640, Color.BLUE);
        Bitmap target = solid(24, 24, Color.BLUE);
        var dense = new VisionEngine.Options(90, 1, new double[]{1}, 0, 0, 0, false, 0, 8, null);
        assertEquals(8, VisionEngine.search(src, target, dense, null).hits().size());
        var outside = new VisionEngine.Options(90, 1, new double[]{1}, 0, 0, 0, false, 0, 1,
                new Rect(900, 100, 950, 200));
        assertNull(VisionEngine.search(src, target, outside, null).first());
    }

    @Test public void regionOffsetsAndCustomScale() {
        Bitmap src = solid(320, 480, Color.WHITE), target = icon();
        new Canvas(src).drawBitmap(Bitmap.createScaledBitmap(target, 144, 144, true), 80, 68, null);
        FindImageAction action = new FindImageAction();
        ImageMatchPins pins = options(action);
        pin(action, R.string.vision_scales).getValue(PinList.class).add(new PinInteger(150));
        pin(action, R.string.vision_algorithm).getValue(PinSingleSelect.class).setIndex(1);
        pin(action, R.string.vision_strategy).getValue(PinSingleSelect.class).setIndex(2);
        var custom = pins.resolve(null, ImageMatchPins.Mode.CUSTOM);
        var area = new VisionEngine.Options(80, 1, custom.scales(), custom.levels(), custom.algorithm(),
                0, false, 0, 1, new Rect(-50, 32, 300, 300));
        MatchResult hit = VisionEngine.search(src, target, area, new Rect(0, 0, 20, 20)).first();
        assertNotNull(hit);
        assertEquals(new Rect(80, 68, 224, 212), hit.area);
        assertEquals(1.5, hit.scale, 0);
        assertFalse(src.isRecycled());
    }
}
