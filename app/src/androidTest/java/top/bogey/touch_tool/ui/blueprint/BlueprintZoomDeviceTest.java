package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.FrameMetrics;
import android.view.InputDevice;
import android.view.Window;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.InputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.bool.BooleanNotAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.system.GetTimeAction;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;

@RunWith(AndroidJUnit4.class)
public class BlueprintZoomDeviceTest {
    // 同一张卡从短坐标移到负数长坐标，命中尺寸缓存后也要完整显示并避开结果针脚。
    @Test
    public void positionFitsBelowPinsAfterMovingAndZooming() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Task task = new Task();
        task.setTitle("卡片坐标");
        BooleanNotAction action = new BooleanNotAction();
        action.setExpandType(Action.ExpandType.FULL);
        action.setPos(7, 5);
        task.addAction(action);
        TaskSaver saver = TaskSaver.getInstance();
        saver.saveTask(task);
        try {
            openTask(instrumentation, task);
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                ActionCard card = layout == null ? null : layout.getActionCard(action);
                return card != null && card.getWidth() > 0 && card.isNeedDraw();
            });
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(action);
                checkPosition(card, "7,5");
                action.setPos(-1234, 5678);
                layout.fitBlueprint();
                layout.setScaleValue(1.25f);
            });
            instrumentation.waitForIdleSync();
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                checkPosition(layout.getActionCard(action), "-1234,5678");
            });
            if (InstrumentationRegistry.getArguments().containsKey("capturePosition")) {
                SystemClock.sleep(500);
                Bitmap screenshot = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                        .takeScreenshot();
                File target = new File(instrumentation.getTargetContext().getCacheDir(), "blueprint-position.png");
                try (FileOutputStream output = new FileOutputStream(target)) {
                    assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output));
                } finally {
                    screenshot.recycle();
                }
            }
        } finally {
            closeTask(instrumentation, saver, task);
        }
    }

    // 大字体下用最窄的收起卡和带底部执行针脚的展开卡覆盖双负数极值。
    @Test
    public void longPositionFitsWithLargeFont() {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            ContextThemeWrapper context = new ContextThemeWrapper(instrumentation.getTargetContext(),
                    R.style.Theme_TouchTool_DayNight);
            Configuration configuration = new Configuration();
            configuration.fontScale = 2f;
            context.applyOverrideConfiguration(configuration);
            Task task = new Task();
            for (Action action : new Action[]{new BooleanNotAction(), new DelayAction()}) {
                action.setExpandType(action instanceof DelayAction ? Action.ExpandType.FULL : Action.ExpandType.NONE);
                task.addAction(action);
                ActionCard card = new CardFactory().create(context, task, action);
                TextView position = card.findViewById(R.id.position);
                measurePosition(card, 1);
                float initialSize = position.getTextSize();
                int width = card.getWidth();
                int bottomTop = card.findViewById(R.id.bottomBox).getTop();
                measurePosition(card, Integer.MIN_VALUE);
                assertEquals(bottomTop, card.findViewById(R.id.bottomBox).getTop());
                measurePosition(card, 9);
                assertEquals(initialSize, position.getTextSize(), 0.1f);
                if (action instanceof DelayAction) assertTrue(card.findViewById(R.id.bottomBox).getHeight() > 0);
                ActionCard.clearMeasureCache();
                ActionCard fresh = new CardFactory().create(context, task, action);
                measurePosition(fresh, Integer.MIN_VALUE);
                assertEquals(width, fresh.getWidth());
            }
        });
    }

    // 模拟初次排版和拖动后按新坐标重排。
    private static void measurePosition(ActionCard card, int value) {
        card.getAction().setPos(value, value);
        card.updateCardPos(0, 0);
        card.measure(0, 0);
        card.layout(0, 0, card.getMeasuredWidth(), card.getMeasuredHeight());
        checkPosition(card, value + "," + value);
    }

    // 以实际排版范围检查坐标，防止只更新字符串却仍按旧宽度裁切。
    private static void checkPosition(ActionCard card, String expected) {
        TextView position = card.findViewById(R.id.position);
        assertEquals(expected, position.getText().toString());
        assertTrue(position.getTop() >= card.findViewById(R.id.pinBox).getBottom());
        assertTrue(position.getBottom() <= card.findViewById(R.id.bottomBox).getTop());
        assertEquals(expected, 1, position.getLineCount());
        assertEquals(expected.length(), position.getLayout().getLineEnd(0));
        assertEquals(0, position.getLayout().getEllipsisCount(0));
        assertTrue(position.getLayout().getLineWidth(0) <= position.getWidth()
                - position.getPaddingLeft() - position.getPaddingRight());
    }

    @Test
    public void nativeFallbackKeepsSmallCardThroughTrim() throws Exception {
        boolean previous = BlueprintRenderer.CANVAS_RENDERER;
        try {
            BlueprintRenderer.CANVAS_RENDERER = false;
            smallBlueprintKeepsOffscreenCardThroughTrimAndZoom();
        } finally {
            BlueprintRenderer.CANVAS_RENDERER = previous;
        }
    }

    @Test
    public void smallBlueprintKeepsOffscreenCardThroughTrimAndZoom() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        DisplayMetrics display = instrumentation.getTargetContext().getResources().getDisplayMetrics();
        float grid = display.density * CardLayoutView.GRID_DP_SIZE;
        Task task = new Task();
        task.setTitle("BlueprintTrimDeviceTest");
        DelayAction first = new DelayAction();
        first.setPos(5, 5);
        task.addAction(first);
        DelayAction far = new DelayAction();
        far.setPos((int) (display.widthPixels / (grid * 0.75f)) + 5, 12);
        task.addAction(far);
        DelayAction outside = new DelayAction();
        outside.setPos((int) (display.widthPixels / (grid * 0.16f)), 30);
        task.addAction(outside);
        first.getOutPin().mutualAddLink(task, far.getInPin());
        TaskSaver saver = TaskSaver.getInstance();
        saver.saveTask(task);
        try {
            openTask(instrumentation, task);
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                ActionCard card = layout == null ? null : layout.getActionCard(far);
                return card != null && card.getWidth() > 0 && !card.isNeedDraw();
            });
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(far);
                layout.releaseOffscreenCards();
                layout.setScaleValue(BlueprintCamera.MIN_SCALE);
                assertSame(card, layout.getActionCard(far));
                assertTrue(card.isNeedDraw());
                assertTrue(first.getOutPin().isLinked());
                verifyPinchAndHandoff(layout, layout.getActionCard(first));
                layout.fitBlueprint();
                assertTrue(layout.getScaleValue() < BlueprintCamera.MIN_SCALE);
                assertEquals(layout.getScaleValue(), card.getScaleX(), 0f);
                assertTrue(card.isNeedDraw() && card.isCompact());
                assertTrue(layout.getActionCard(outside).isNeedDraw());
                layout.prepareTaskCapture();
                try {
                    assertFalse(card.isCompact());
                    assertTrue(card.isWidgetsEnsured());
                    assertTrue(card.getWidth() > 0);
                } finally {
                    layout.restoreTaskCapture();
                }
                assertTrue(card.isCompact());
            });
            if (Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("captureSmallBlueprint"))) {
                instrumentation.waitForIdleSync();
                Bitmap screenshot = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                        .takeScreenshot();
                File target = new File(instrumentation.getTargetContext().getExternalFilesDir(null), "small-blueprint-zoom.png");
                try (FileOutputStream output = new FileOutputStream(target)) {
                    assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output));
                } finally {
                    screenshot.recycle();
                }
            }
        } finally {
            closeTask(instrumentation, saver, task);
        }
    }

    // 注入双指缩放、双指平移与抬起一根手指后的连续平移。
    private static void verifyPinchAndHandoff(CardLayoutView layout, ActionCard anchorCard) {
        long down = SystemClock.uptimeMillis();
        float center = layout.getWidth() * 0.52f;
        float y = layout.getHeight() * 0.73f;
        float spread = layout.getWidth() * 0.14f;
        layout.setScaleValue(0.30f);
        float initialScale = layout.getScaleValue();
        sendTouch(layout, down, 0, MotionEvent.ACTION_DOWN, y, center - spread);
        sendTouch(layout, down, 12, MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                y, center - spread, center + spread);
        for (int step = 1; step <= 12; step++) {
            float half = spread * (1f + step * 0.12f);
            sendTouch(layout, down, 12 + 15 * step, MotionEvent.ACTION_MOVE, y, center - half, center + half);
        }
        assertTrue(layout.getScaleValue() > initialScale);
        assertTrue("实际缩放 " + layout.getScaleValue(), layout.getScaleValue() >= BlueprintWindow.WIDGET_SCALE);
        assertEquals("捏合中保留起点的卡片形态", !BlueprintRenderer.enabled(), anchorCard.isCompact());
        float anchorX = anchorCard.getX();
        float half = spread * 2.44f;
        float move = layout.getWidth() * 0.05f;
        float left = center + move - half;
        float right = center + move + half;
        sendTouch(layout, down, 207, MotionEvent.ACTION_MOVE, y, left, right);
        assertEquals(anchorX + move, anchorCard.getX(), 1f);

        sendTouch(layout, down, 222, MotionEvent.ACTION_POINTER_UP | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                y, left, right);
        sendTouch(layout, down, 237, MotionEvent.ACTION_MOVE, y, left + move);
        sendTouch(layout, down, 252, MotionEvent.ACTION_UP, y, left + move);
        assertEquals(anchorX + 2f * move, anchorCard.getX(), 1f);
        assertFalse("结束捏合后恢复编辑", anchorCard.isCompact());
        assertTrue(layout.getSelectedActions().isEmpty());
    }

    private static void sendTouch(CardLayoutView layout, long down, long elapsed, int action, float y, float... xs) {
        MotionEvent.PointerProperties[] ids = new MotionEvent.PointerProperties[xs.length];
        MotionEvent.PointerCoords[] coordinates = new MotionEvent.PointerCoords[xs.length];
        for (int i = 0; i < xs.length; i++) {
            ids[i] = new MotionEvent.PointerProperties();
            ids[i].id = i;
            ids[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coordinates[i] = new MotionEvent.PointerCoords();
            coordinates[i].x = xs[i];
            coordinates[i].y = y;
            coordinates[i].pressure = 1f;
            coordinates[i].size = 1f;
        }
        MotionEvent event = MotionEvent.obtain(down, down + elapsed, action, xs.length, ids, coordinates,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            layout.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    // 快速甩动有惯性，按下立即刹停，慢速微调和取消手势都不续滑。
    @Test
    public void backgroundFlingStopsOnTouch() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Task task = new Task();
        task.setTitle("蓝图惯性平移");
        DelayAction action = new DelayAction();
        action.setPos(6, 4);
        task.addAction(action);
        TaskSaver saver = TaskSaver.getInstance();
        saver.saveTask(task);
        float[] position = new float[2];
        try {
            openTask(instrumentation, task);
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                ActionCard card = layout == null ? null : layout.getActionCard(action);
                return card != null && card.getWidth() > 0 && card.isNeedDraw();
            });
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(action);
                float dx = layout.getWidth() * 0.15f;
                position[0] = card.getX() - dx;
                swipeBackground(layout, -dx, 80, MotionEvent.ACTION_UP);
            });
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                return layout.getActionCard(action).getX() < position[0] - 3;
            });
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(action);
                float x = card.getX();
                float dx = layout.getWidth() * 0.12f;
                swipeBackground(layout, dx, 800, MotionEvent.ACTION_UP);
                assertEquals(x + dx, card.getX(), 1f);
                swipeBackground(layout, -dx, 70, MotionEvent.ACTION_CANCEL);
                assertEquals(x, card.getX(), 1f);
                swipeBackground(layout, dx, 55, MotionEvent.ACTION_UP);
                assertEquals("续滑时子卡仍在临时起点", x, card.getX(), 1f);
                long down = SystemClock.uptimeMillis();
                sendTouch(layout, down, 0, MotionEvent.ACTION_DOWN, layout.getHeight() * 0.8f, layout.getWidth() * 0.5f);
                sendTouch(layout, down, 10, MotionEvent.ACTION_CANCEL, layout.getHeight() * 0.8f, layout.getWidth() * 0.5f);
                position[1] = card.getX();
                assertEquals(x + dx, position[1], 1f);
            });
            SystemClock.sleep(420);
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                assertEquals(position[1], layout.getActionCard(action).getX(), 1f);
                assertTrue(layout.getSelectedActions().isEmpty());
            });
        } finally {
            closeTask(instrumentation, saver, task);
        }
    }

    // 连续采样一条水平滑动轨迹，避免仅用 DOWN/UP 时系统无法估算速度。
    private static void swipeBackground(CardLayoutView layout, float dx, int duration, int end) {
        long down = SystemClock.uptimeMillis();
        float x = layout.getWidth() * 0.5f, y = layout.getHeight() * 0.8f;
        sendTouch(layout, down, 0, MotionEvent.ACTION_DOWN, y, x);
        for (int i = 1; i <= 5; i++) {
            sendTouch(layout, down, duration * i / 5, MotionEvent.ACTION_MOVE, y, x + dx * i / 5);
        }
        sendTouch(layout, down, duration + 5, end, y, x + dx);
    }

    // 连续打开不同任务时，预建布局不能带入前一张画布的卡片或监听。
    @Test
    public void reopenBindsFreshCanvas() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        TaskSaver saver = TaskSaver.getInstance();
        Task first = new Task();
        Task second = new Task();
        DelayAction oldAction = new DelayAction();
        DelayAction newAction = new DelayAction();
        first.addAction(oldAction);
        second.addAction(newAction);
        saver.saveTask(first);
        saver.saveTask(second);
        AtomicReference<CardLayoutView> previous = new AtomicReference<>();
        try {
            openTask(instrumentation, first);
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                if (layout == null || layout.getTask() != first || layout.getActionCard(oldAction) == null) return false;
                previous.set(layout);
                return true;
            });
            instrumentation.runOnMainSync(() -> MainActivity.navController().popBackStack());
            await(instrumentation, activity -> activity.findViewById(R.id.cardLayout) == null);
            instrumentation.runOnMainSync(() -> MainActivity.openBlueprint(second.getId()));
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                if (layout == null || layout.getTask() != second || !layout.isLoaded()) return false;
                assertNotSame(previous.get(), layout);
                assertNull(layout.getActionCard(oldAction));
                ActionCard card = layout.getActionCard(newAction);
                return card != null && card.isWidgetsEnsured();
            });
        } finally {
            closeTask(instrumentation, saver, second);
            closeTask(instrumentation, saver, first);
        }
    }

    // 千卡蓝图在加载途中平移一整屏，检查旧窗口回收、低倍率不建控件以及放大后补齐。
    @Test
    public void nativeFallbackKeepsDensePanCompact() throws Exception {
        boolean previous = BlueprintRenderer.CANVAS_RENDERER;
        try {
            BlueprintRenderer.CANVAS_RENDERER = false;
            densePanReplacesPendingWindow();
        } finally {
            BlueprintRenderer.CANVAS_RENDERER = previous;
        }
    }

    @Test
    public void densePanReplacesPendingWindow() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        DisplayMetrics display = instrumentation.getTargetContext().getResources().getDisplayMetrics();
        float grid = display.density * CardLayoutView.GRID_DP_SIZE;
        Task task = new Task();
        task.setTitle("千卡平移");
        DelayAction[][] rows = new DelayAction[40][25];
        for (int y = 0; y < rows.length; y++) {
            for (int x = 0; x < rows[y].length; x++) {
                DelayAction action = new DelayAction();
                action.setExpandType(Action.ExpandType.FULL);
                action.setPos(2 + x * 26, 2 + y * 22);
                task.addAction(action);
                rows[y][x] = action;
                if (y > 0) rows[y - 1][x].getOutPin().mutualAddLink(task, action.getInPin());
            }
        }
        // 以移动后的屏幕中心选目标，兼容不同尺寸的设备。
        float centerX = (display.widthPixels / (2f * grid) - 5f) / 0.75f;
        float centerY = (display.heightPixels / (2f * grid) - 5f) / 0.75f;
        int column = Math.round((centerX + display.widthPixels / (BlueprintCamera.MIN_SCALE * grid) - 2) / 26f);
        int row = Math.round((centerY - 2) / 22f);
        DelayAction target = rows[row][column];
        List<FrameMetrics> frames = new ArrayList<>();
        long[] phases = new long[4];
        AtomicReference<Window> observed = new AtomicReference<>();
        Window.OnFrameMetricsAvailableListener listener = (window, metrics, dropped) ->
                frames.add(new FrameMetrics(metrics));
        TaskSaver saver = TaskSaver.getInstance();
        saver.saveTask(task);
        try {
            openTask(instrumentation, task, () -> {
                MainActivity activity = MainApplication.getInstance().getActivity();
                observed.set(activity.getWindow());
                observed.get().addOnFrameMetricsAvailableListener(listener, new android.os.Handler(activity.getMainLooper()));
                phases[0] = System.nanoTime();
                View decor = observed.get().getDecorView();
                decor.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                        if (layout != null && layout.getTask() == task) {
                            decor.getViewTreeObserver().removeOnPreDrawListener(this);
                            android.util.Log.d("BlueprintPerf", "first pre-draw ms=" + (System.nanoTime() - phases[0]) / 1e6);
                        }
                        return true;
                    }
                });
            });
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                if (layout == null || layout.getTask() != task || !layout.isLoaded()) return false;
                // 等首屏编辑器可用后再采样，避免把页面切换动画算作平移。
                ActionCard first = layout.getActionCard(rows[2][0]);
                return first != null && first.isWidgetsEnsured();
            });
            instrumentation.runOnMainSync(() -> {
                MainActivity activity = MainApplication.getInstance().getActivity();
                phases[1] = System.nanoTime();
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                layout.setScaleValue(BlueprintCamera.MIN_SCALE);
            });
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                ActionCard edge = layout.getActionCard(rows[3][2]);
                return edge != null && edge.isNeedDraw() && (BlueprintRenderer.enabled()
                        ? !edge.isCompact() && edge.isWidgetsEnsured() : edge.isCompact());
            });
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                phases[2] = System.nanoTime();
                layout.panBy(-layout.getWidth(), 0);
            });
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(target);
                return card != null && card.isNeedDraw() && card.getWidth() > 0
                        && layout.getActionCard(rows[0][0]) == null;
            });
            instrumentation.runOnMainSync(() -> {
                MainActivity activity = MainApplication.getInstance().getActivity();
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(target);
                if (BlueprintRenderer.enabled()) {
                    assertFalse(card.isCompact());
                    assertTrue(readyCount(card) > 0);
                } else {
                    assertTrue(card.isCompact());
                    assertEquals(0, readyCount(card));
                }
                assertTrue(card.getAction().getPins().stream().anyMatch(pin -> pin.isLinked()));
                phases[3] = System.nanoTime();
                layout.setScaleValue(0.5f);
            });
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(target);
                return card != null && card.isNeedDraw() && card.isWidgetsEnsured() && !card.isCompact();
            });
            if (InstrumentationRegistry.getArguments().containsKey("captureZoom")) {
                capturePanPreview(instrumentation);
            }
        } finally {
            instrumentation.runOnMainSync(() -> {
                if (observed.get() != null) observed.get().removeOnFrameMetricsAvailableListener(listener);
                String[] labels = {"open", "shrink", "pan", "expand"};
                for (int i = 0; i < phases.length; i++) {
                    if (phases[i] > 0) reportFrames(labels[i], frames, phases[i],
                            i == phases.length - 1 ? Long.MAX_VALUE : phases[i + 1]);
                }
            });
            closeTask(instrumentation, saver, task);
        }
    }

    // 截图时保持手指按下，让画面同时包含已加载卡片和刚进入屏幕的预览。
    private static void capturePanPreview(Instrumentation instrumentation) throws Exception {
        long down = SystemClock.uptimeMillis();
        instrumentation.runOnMainSync(() -> {
            CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
            layout.setEditable(false);
            float y = layout.getHeight() * 0.8f;
            sendTouch(layout, down, 0, MotionEvent.ACTION_DOWN, y, layout.getWidth() * 0.92f);
            sendTouch(layout, down, 90, MotionEvent.ACTION_MOVE, y, layout.getWidth() * 0.12f);
        });
        try {
            captureZoom(instrumentation, "blueprint-pan-preview.png");
        } finally {
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                sendTouch(layout, down, 600, MotionEvent.ACTION_CANCEL, layout.getHeight() * 0.8f, layout.getWidth() * 0.12f);
                layout.setEditable(true);
            });
        }
    }

    // 按实际帧开始时间分段。渲染管线有多帧在途，分别统计主线程用时和整帧耗时。
    private static void reportFrames(String label, List<FrameMetrics> frames, long start, long end) {
        List<Long> total = new ArrayList<>();
        List<Long> main = new ArrayList<>();
        int missed = 0;
        long first = Long.MAX_VALUE;
        for (FrameMetrics frame : frames) {
            if (android.os.Build.VERSION.SDK_INT < 26) return;
            long timestamp = frame.getMetric(FrameMetrics.VSYNC_TIMESTAMP);
            if (timestamp < start || timestamp >= end) continue;
            long duration = frame.getMetric(FrameMetrics.TOTAL_DURATION);
            first = Math.min(first, timestamp - start);
            total.add(duration);
            long ui = frame.getMetric(FrameMetrics.INPUT_HANDLING_DURATION)
                    + frame.getMetric(FrameMetrics.ANIMATION_DURATION)
                    + frame.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION)
                    + frame.getMetric(FrameMetrics.DRAW_DURATION);
            main.add(ui);
            if (android.os.Build.VERSION.SDK_INT >= 31 && duration > frame.getMetric(FrameMetrics.DEADLINE)) {
                missed++;
                android.util.Log.d("BlueprintPerf", "late " + label + " at=" + (timestamp - start) / 1e6
                        + " wait=" + frame.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION) / 1e6
                        + " ui=" + ui / 1e6 + " layout=" + frame.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) / 1e6
                        + " draw=" + frame.getMetric(FrameMetrics.DRAW_DURATION) / 1e6 + " total=" + duration / 1e6);
            }
        }
        if (total.isEmpty()) return;
        main.sort(Long::compare);
        total.sort(Long::compare);
        int last = total.size() - 1;
        android.util.Log.d("BlueprintPerf", label + " n=" + total.size() + " missed=" + missed
                + " firstVsync=" + first / 1e6
                + " main95=" + main.get(last * 95 / 100) / 1e6 + " mainMax=" + main.get(last) / 1e6
                + " total95=" + total.get(last * 95 / 100) / 1e6 + " totalMax=" + total.get(last) / 1e6
                + " ms");
    }

    // 中间卡最后进入视口时，同时补入线和出线，结果与全量重建一致。
    @Test
    public void appendLinksWorksInEitherDirection() {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            ContextThemeWrapper context = new ContextThemeWrapper(instrumentation.getTargetContext(),
                    R.style.Theme_TouchTool_DayNight);
            Task task = new Task();
            DelayAction a = new DelayAction(), b = new DelayAction(), c = new DelayAction();
            for (Action action : List.of(a, b, c)) task.addAction(action);
            a.getOutPin().mutualAddLink(task, b.getInPin());
            b.getOutPin().mutualAddLink(task, c.getInPin());
            CardFactory factory = new CardFactory();
            java.util.Map<String, ActionCard> cards = new java.util.HashMap<>();
            cards.put(a.getId(), factory.create(context, task, a, true));
            cards.put(c.getId(), factory.create(context, task, c, true));
            LinkScene scene = new LinkScene();
            scene.rebuild(cards);
            assertEquals(0, scene.size());
            ActionCard middle = factory.create(context, task, b, true);
            cards.put(b.getId(), middle);
            scene.appendCard(middle, cards);
            assertEquals(2, scene.size());
            scene.rebuild(cards);
            assertEquals(2, scene.size());
        });
    }

    // 单张多针脚卡也必须跨批加载，缩小期间不再创建控件。
    @Test
    public void editorBatchHonorsCountAndDeadline() {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            ContextThemeWrapper context = new ContextThemeWrapper(instrumentation.getTargetContext(),
                    R.style.Theme_TouchTool_DayNight);
            Task task = new Task();
            GetTimeAction action = new GetTimeAction();
            action.setExpandType(Action.ExpandType.FULL);
            task.addAction(action);
            ActionCard card = new CardFactory().create(context, task, action, true);
            card.setCompact(true);
            card.loadWidgetBatch(Long.MAX_VALUE);
            assertEquals(0, readyCount(card));
            card.setCompact(false);
            card.loadWidgetBatch(0);
            assertEquals(1, readyCount(card));
            card.loadWidgetBatch(Long.MAX_VALUE);
            assertEquals(3, readyCount(card));
            assertFalse(card.isWidgetsEnsured());
            card.ensureWidgets();
            assertEquals(action.getPins().size(), readyCount(card));
        });
    }

    // 只统计已完成初始化的针脚。
    private static long readyCount(ActionCard card) {
        return card.getPinViews().values().stream().filter(PinView::isWidgetReady).count();
    }

    // 骨架、针脚控件分别加载。缩小时展开、放大后恢复编辑、回到总览再定位。
    @Test
    public void minimumZoomDefersEditorsAndZoomingBackRestoresThem() throws Exception {
        boolean previous = BlueprintRenderer.CANVAS_RENDERER;
        try {
            BlueprintRenderer.CANVAS_RENDERER = false;
            verifyMinimumZoom();
        } finally {
            BlueprintRenderer.CANVAS_RENDERER = previous;
        }
    }

    @Test
    public void canvasKeepsValuesWhenZoomingAndReturning() throws Exception {
        verifyMinimumZoom();
    }

    private void verifyMinimumZoom() throws Exception {
        // 这组断言逐项检查原生预取、空壳和控件数量；自绘浏览不挂载这些控件。
        boolean before = BlueprintRenderer.CANVAS_RENDERER;
        try {
            BlueprintRenderer.CANVAS_RENDERER = false;
            verifyNativePrefetch();
        } finally {
            BlueprintRenderer.CANVAS_RENDERER = before;
        }
    }

    private void verifyNativePrefetch() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        DisplayMetrics display = instrumentation.getTargetContext().getResources().getDisplayMetrics();
        float grid = display.density * CardLayoutView.GRID_DP_SIZE;
        Task task = new Task();
        task.setTitle("蓝图缩放");
        DelayAction first = new DelayAction();
        first.setExpandType(Action.ExpandType.FULL);
        first.setPos(5, 5);
        task.addAction(first);
        float margin = BlueprintWindow.margin(display.widthPixels, display.heightPixels);
        float right = display.widthPixels - 5 * grid;
        DelayAction nearest = new DelayAction();
        nearest.setExpandType(Action.ExpandType.FULL);
        nearest.setPos((int) ((right + margin * 0.15f) / (grid * 0.75f)), 8);
        task.addAction(nearest);
        DelayAction skeleton = new DelayAction();
        skeleton.setExpandType(Action.ExpandType.FULL);
        skeleton.setPos((int) ((right + margin * 0.55f) / (grid * 0.75f)), 30);
        task.addAction(skeleton);
        DelayAction zoomOnly = new DelayAction();
        zoomOnly.setExpandType(Action.ExpandType.NONE);
        zoomOnly.setPos((int) ((right + margin * 1.1f) / (grid * 0.75f)),
                (int) (display.heightPixels / (grid * 3f)));
        task.addAction(zoomOnly);
        first.getOutPin().mutualAddLink(task, nearest.getInPin());
        nearest.getOutPin().mutualAddLink(task, skeleton.getInPin());
        skeleton.getOutPin().mutualAddLink(task, zoomOnly.getInPin());
        for (int i = 0; i < BlueprintWindow.VIRTUALIZE_THRESHOLD; i++) {
            DelayAction offscreen = new DelayAction();
            offscreen.setPos(3000 + i * 30, 3000);
            task.addAction(offscreen);
        }
        TaskSaver saver = TaskSaver.getInstance();
        saver.saveTask(task);
        try {
            openTask(instrumentation, task);
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                if (layout == null || !layout.isLoaded() || layout.getTask() != task) return false;
                ActionCard near = layout.getActionCard(nearest);
                ActionCard outer = layout.getActionCard(skeleton);
                return near != null && near.isWidgetsEnsured() && !near.isNeedDraw()
                        && outer != null && outer.getWidth() > 0 && !outer.isNeedDraw();
            });
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                assertNull(layout.getActionCard(zoomOnly));
                // 显式请求可编辑卡会在原绘制层位置补全控件。纯原生回退保留离屏骨架。
                assertEquals(BlueprintRenderer.enabled(), layout.getActionCard(skeleton).isWidgetsEnsured());
                assertTrue(layout.getActionCard(first).isWidgetsEnsured());
                layout.setScaleValue(0.55f);
                layout.setScaleValue(0.35f);
                layout.setScaleValue(BlueprintCamera.MIN_SCALE);
            });
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(zoomOnly);
                return card != null && card.isNeedDraw() && card.getWidth() > 0 && (BlueprintRenderer.enabled()
                        ? !card.isCompact() && card.isWidgetsEnsured() : card.isCompact());
            });
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(zoomOnly);
                assertEquals(BlueprintCamera.MIN_SCALE, card.getScaleX(), 0f);
                assertTrue(layout.getActionCard(first).isNeedDraw());
                PinView valuePin = card.getPinView(zoomOnly.getDelay().getId());
                boolean complete = BlueprintRenderer.enabled();
                assertEquals(complete ? 1 : 0, valuePin.getWidgetBox().getChildCount());
                card.expand();
                assertEquals(complete, valuePin.isWidgetReady());
                PinView firstPin = layout.getActionCard(first).getPinView(first.getDelay().getId());
                assertEquals(complete ? View.VISIBLE : View.INVISIBLE, firstPin.getWidgetBox().getChildAt(0).getVisibility());
                if (complete) assertTrue(valuePin.getWidgetBox().getChildAt(0).isShown());
                assertTrue(skeleton.getOutPin().isLinked());
            });
            captureZoom(instrumentation, "blueprint-min-zoom.png");
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                layout.setScaleValue(BlueprintWindow.WIDGET_SCALE);
            });
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(skeleton);
                return card != null && card.isWidgetsEnsured() && !card.isCompact();
            });
            captureZoom(instrumentation, "blueprint-edit-zoom.png");
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                PinView restored = layout.getActionCard(first).getPinView(first.getDelay().getId());
                assertEquals(View.VISIBLE, restored.getWidgetBox().getChildAt(0).getVisibility());
                PinView loaded = layout.getActionCard(skeleton).getPinView(skeleton.getDelay().getId());
                assertEquals(View.VISIBLE, loaded.getWidgetBox().getChildAt(0).getVisibility());
                layout.setScaleValue(0.75f);
            });
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                return layout.getActionCard(zoomOnly) == null && layout.getActionCard(first).isNeedDraw();
            });
            // 从屏幕外滑入的近邻直接复用预取卡，原有值控件和连线仍可用。
            AtomicReference<ActionCard> prefetched = new AtomicReference<>();
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                prefetched.set(layout.getActionCard(nearest));
                layout.panBy(-margin * 0.6f, 0);
            });
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                return prefetched.get().isNeedDraw() && layout.getActionCard(zoomOnly) != null;
            });
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                assertSame(prefetched.get(), layout.getActionCard(nearest));
                assertTrue(prefetched.get().isWidgetsEnsured());
                assertTrue(nearest.getOutPin().isLinked());
                layout.fitBlueprint();
                assertTrue(layout.getScaleValue() < BlueprintCamera.MIN_SCALE);
                assertNull(layout.getActionCard(first));
                layout.focusCardWhenReady(zoomOnly.getId());
            });
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(zoomOnly);
                return layout.getScaleValue() >= BlueprintWindow.WIDGET_SCALE && card != null
                        && card.isNeedDraw() && card.getWidth() > 0 && card.isWidgetsEnsured()
                        && card.getPinView(zoomOnly.getDelay().getId()).isWidgetReady();
            });
        } finally {
            closeTask(instrumentation, saver, task);
        }
    }

    // 只在更新说明截图时启用。
    private static void captureZoom(Instrumentation instrumentation, String name) throws Exception {
        if (!InstrumentationRegistry.getArguments().containsKey("captureZoom")) return;
        instrumentation.waitForIdleSync();
        SystemClock.sleep(450);
        Bitmap screenshot = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                .takeScreenshot();
        File target = new File(instrumentation.getTargetContext().getExternalFilesDir(null), name);
        try (FileOutputStream output = new FileOutputStream(target)) {
            assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            screenshot.recycle();
        }
    }

    private static void openTask(Instrumentation instrumentation, Task task) throws Exception {
        openTask(instrumentation, task, null);
    }

    // 在同一条主线程消息中先启用采样再导航，避免漏掉构造布局和 Fragment 切换。
    private static void openTask(Instrumentation instrumentation, Task task, Runnable beforeOpen) throws Exception {
        UiAutomation automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        String pkg = instrumentation.getTargetContext().getPackageName();
        try (InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
                "am start -W -n " + pkg + "/" + MainActivity.class.getName()))) {
            output.readAllBytes();
        }
        await(instrumentation, activity -> activity != null && MainActivity.navController() != null);
        instrumentation.runOnMainSync(() -> {
            if (beforeOpen != null) beforeOpen.run();
            MainActivity.openBlueprint(task.getId());
        });
    }

    private static void closeTask(Instrumentation instrumentation, TaskSaver saver, Task task) {
        AtomicReference<CardLayoutView> closing = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            MainActivity activity = MainApplication.getInstance().getActivity();
            if (activity != null && MainActivity.navController() != null
                    && activity.findViewById(R.id.cardLayout) instanceof CardLayoutView layout
                    && layout.getTask() == task) {
                closing.set(layout);
                MainActivity.navController().popBackStack();
            }
        });
        // 页面销毁时会保存任务。等退出动画和 onDestroyView 完成再删除自己的临时数据。
        if (closing.get() != null) {
            await(instrumentation, activity -> !closing.get().isAttachedToWindow());
            instrumentation.waitForIdleSync();
        }
        saver.removeTask(task.getId());
        assertFalse(saver.getTaskIds().contains(task.getId()));
    }

    // 布局和可见卡片按帧更新，等待目标状态出现。
    private static void await(Instrumentation instrumentation, Predicate<MainActivity> predicate) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (SystemClock.uptimeMillis() < deadline) {
            AtomicReference<Boolean> ready = new AtomicReference<>(false);
            instrumentation.runOnMainSync(() -> ready.set(predicate.test(MainApplication.getInstance().getActivity())));
            if (ready.get()) return;
            SystemClock.sleep(40);
        }
        throw new AssertionError("蓝图缩放状态超时");
    }
}
