package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Context;
import android.os.SystemClock;
import java.util.concurrent.Callable;
import top.bogey.touch_tool.perf.Bench;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.PointF;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.util.Log;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.util.concurrent.FutureTask;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.card.NormalActionCard;
import top.bogey.touch_tool.utils.DisplayUtil;

/** 自绘浏览与完整原生控件逐像素比较。原生参照使用真实 Android 子控件定位，不读几何缓存。 */
public class CanvasDeviceTest {
    private static final ActionType[] SAMPLE = {
            ActionType.DELAY, ActionType.NUMBER_SUB, ActionType.NUMBER_DIV, ActionType.NUMBER_MOD,
            ActionType.NUMBER_ABS, ActionType.NUMBER_GREATER, ActionType.NUMBER_TO_INT,
            ActionType.BOOLEAN_NOT, ActionType.STRING_EQUAL, ActionType.STRING_SUBSTRING,
            ActionType.STRING_REPLACE, ActionType.GET_CURRENT_TIME, ActionType.BATTERY_START, ActionType.SCREEN_START
    };

    static Context context(boolean dark) {
        Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        cfg.uiMode = (cfg.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return new ContextThemeWrapper(base.createConfigurationContext(cfg), R.style.Theme_TouchTool_DayNight);
    }

    private static int views(View v) {
        int count = 1;
        if (v instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) count += views(group.getChildAt(i));
        }
        return count;
    }

    private static void measure(View v) {
        v.measure(0, 0);
        v.layout(0, 0, v.getMeasuredWidth(), v.getMeasuredHeight());
        v.jumpDrawablesToCurrentState();
    }

    // 对每个倍率分别栅格化，忽略外轮廓的系统阴影。
    private static Bitmap capture(View v, float scale) {
        Bitmap out = Bitmap.createBitmap((int) Math.ceil(v.getWidth() * scale),
                (int) Math.ceil(v.getHeight() * scale), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        canvas.scale(scale, scale);
        v.draw(canvas);
        return out;
    }

    private static int failed;
    private static void save(Bitmap bitmap, String name) {
        try (var out = new java.io.FileOutputStream(new java.io.File(Bench.app.getExternalFilesDir(null), name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    private static void compare(String name, View original, View layer, float scale) {
        Bitmap a = capture(original, scale), b = capture(layer, scale);
        int width = a.getWidth(), height = a.getHeight(), outliers = 0;
        int[] left = new int[width], right = new int[width];
        long sum = 0;
        for (int y = 0; y < height; y++) {
            a.getPixels(left, 0, width, 0, y, width, 1);
            b.getPixels(right, 0, width, 0, y, width, 1);
            for (int x = 0; x < width; x++) {
                int d = 0;
                for (int shift = 0; shift < 32; shift += 8) {
                    d = Math.max(d, Math.abs(((left[x] >>> shift) & 255) - ((right[x] >>> shift) & 255)));
                }
                sum += d;
                if (d > 32) outliers++;
            }
        }
        float area = width * (float) height, mean = sum / area, fraction = outliers / area;
        String detail = name + " scale=" + scale + " mean=" + mean + " fraction=" + fraction;
        Log.i(name.startsWith("return ") ? "R7Zoom" : "R5Canvas", detail);
        if (mean > 4 || fraction > .02f) failed++;
        if (name.startsWith("DELAY night=false") || name.startsWith("STRING_EQUAL night=true")) {
            String suffix = name.replace(" ", "_") + "_" + scale + ".png";
            save(a, "r5-native-" + suffix);
            save(b, "r5-canvas-" + suffix);
        }
        a.recycle();
        b.recycle();
    }

    private static void inspect(Context c, ActionType type, boolean night, Action.ExpandType expand) {
        Task task = new Task();
        Action action = ActionInfo.getActionInfo(type).newInstance();
        action.setPos(35, -2);
        if (action instanceof DelayAction delay) delay.getDelay().setValue(new PinValueArea(500, 500));
        action.setDescription(type == ActionType.DELAY ? "应用启动后\n等待页面稳定" : "检查输入\n匹配后继续");
        action.setExpandType(expand);
        task.addAction(action);
        String name = type + " night=" + night + " " + expand;
        BlueprintRenderer renderer = new BlueprintRenderer();
        var stamp = renderer.resolve(c, task, action);
        assertNotNull(name, stamp);
        BlueprintRenderer.Layer layer = new BlueprintRenderer.Layer(c, action, stamp);
        layer.position(1f, 12f, 0, 0);
        measure(layer);
        ActionCard.clearMeasureCache();
        NormalActionCard original = new NormalActionCard(c, task, action);
        var overlay = ((ViewGroup) top.bogey.touch_tool.MainApplication.getInstance().getActivity()
                .getWindow().getDecorView()).getOverlay();
        overlay.add(original);
        try {
            original.updateCardPos(0, 0);
            measure(original);
            original.getViewTreeObserver().dispatchOnPreDraw();
            // 两条路径都必须保留整段多行备注，不能以相同的裁切结果通过截图对照。
            android.widget.TextView description = original.findViewById(R.id.des);
            assertTrue(name + " 备注行数", description.getLineCount() >= 2);
            int required = description.getLayout().getHeight() + description.getCompoundPaddingTop()
                    + description.getCompoundPaddingBottom();
            assertTrue(name + " 原生备注高度不足", description.getHeight() >= required);
            assertTrue(name + " 自绘备注高度不足", stamp.geometry().spec.description().box().height() >= required);
            assertEquals(name + " width", original.getWidth(), layer.getWidth());
            assertEquals(name + " height", original.getHeight(), layer.getHeight());
            assertTrue(name, views(layer) * 5 <= views(original));
            for (Pin p : action.getPins()) {
                var row = original.getPinView(p.getId());
                LinkEndpoint endpoint = layer.slot(p.getId());
                if (row == null || row.getVisibility() != View.VISIBLE) {
                    assertNull(name, endpoint);
                    continue;
                }
                assertNotNull(name, endpoint);
                View slot = row.getSlotBox();
                PointF real = DisplayUtil.getLocationRelativeToView(slot, original);
                PointF rendered = endpoint.getSlotPosInContent(0, new PointF());
                real.x += p.isVertical() ? slot.getWidth() / 2f : p.isOut() ? slot.getWidth() : 0f;
                real.y += !p.isVertical() ? slot.getHeight() / 2f : p.isOut() ? slot.getHeight() : 0f;
                assertEquals(name, real.x, rendered.x, .5f);
                assertEquals(name, real.y, rendered.y, .5f);
            }
            for (float scale : new float[]{.2f, .4f, .75f, 1f}) compare(name, original, layer, scale);
            // 两端图标先按相同倍率顺序栅格化，再检查从 100% 缩回 20% 时的缓存结果。
            compare("return " + name, original, layer, .2f);
            if (action instanceof DelayAction delay && expand == Action.ExpandType.FULL) {
                // 数值等宽且锁定状态相同，改值后仅数值区域应发生变化。避免两个未入窗控件同时空白。
                var row = original.getPinView(delay.getDelay().getId());
                android.widget.EditText low = row.findViewById(R.id.lowEdit);
                assertEquals("500", low.getText().toString());
                var area = stamp.slots().get(action.getPins().indexOf(delay.getDelay())).spec().value();
                var next = new DelayAction();
                next.setPos(35, -2);
                next.setExpandType(expand);
                next.setDescription(action.getDescription());
                next.getDelay().setValue(new PinValueArea(888, 888));
                Task peer = new Task();
                peer.addAction(next);
                var other = new BlueprintRenderer.Layer(c, next, renderer.resolve(c, peer, next));
                other.position(1f, 12f, 0, 0);
                measure(other);
                Bitmap left = capture(layer, 1), right = capture(other, 1);
                int changed = 0;
                for (int y = (int) area.top(); y < area.bottom(); y++) {
                    for (int x = (int) area.left(); x < area.right(); x++)
                        if (left.getPixel(x, y) != right.getPixel(x, y)) changed++;
                }
                left.recycle();
                right.recycle();
                assertTrue("数值内容未绘制 " + changed, changed > 40);
            }
        } finally {
            overlay.remove(original);
        }
    }

    static <T> T ui(Callable<T> body) throws Exception {
        FutureTask<T> task = new FutureTask<>(body);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(task);
        return task.get();
    }

    static void await(Callable<Boolean> check) throws Exception {
        long limit = SystemClock.uptimeMillis() + 7000;
        while (SystemClock.uptimeMillis() < limit) {
            if (ui(check)) return;
            SystemClock.sleep(16);
        }
        fail("等待绘制节点超时");
    }

    static CardLayoutView mount(Task task) throws Exception {
        Activity activity = Bench.foreground(false);
        return ui(() -> {
            CardLayoutView view = new CardLayoutView(activity, null);
            activity.addContentView(view, new ViewGroup.LayoutParams(-1, -1));
            view.setTask(task);
            return view;
        });
    }

    static void unmount(CardLayoutView view) throws Exception {
        ui(() -> {
            view.releaseAllCards();
            ((ViewGroup) view.getParent()).removeView(view);
            assertEquals(0, view.getChildCount());
            return null;
        });
    }

    static View find(CardLayoutView layout, Action action) {
        View result = null;
        for (int i = 0; i < layout.getChildCount(); i++) {
            View v = layout.getChildAt(i);
            if ((v instanceof BlueprintRenderer.Layer layer && layer.action == action)
                    || (v instanceof ActionCard card && card.getAction() == action)) {
                assertNull("同一动作重复挂载", result);
                result = v;
            }
        }
        return result;
    }

    // 同一千卡任务跨越总览边界，检查离屏释放、进入视口可见、同层级编辑与配置回退。
    @Test public void mixedOrderAndOverview() throws Exception {
        Task task = Bench.chain(1000, false);
        for (int i = 0; i < task.getActions().size(); i++) task.getActions().get(i).setPos(500 + i * 20, 500);
        Action first = task.getActions().get(1), second = task.getActions().get(2);
        first.setPos(0, 0);
        second.setPos(1, 1);
        CardLayoutView layout = mount(task);
        try {
            await(() -> find(layout, first) instanceof BlueprintRenderer.Layer a && a.painted
                    && find(layout, second) instanceof BlueprintRenderer.Layer b && b.painted);
            ui(() -> {
                View a = find(layout, first), b = find(layout, second);
                assertTrue(layout.indexOfChild(a) < layout.indexOfChild(b));
                int rank = layout.indexOfChild(a);
                assertEquals(rank, layout.indexOfChild(layout.getActionCard(first)));
                assertSame(b, find(layout, second));
                layout.setScaleValue(.2f);
                return null;
            });
            await(() -> find(layout, second) instanceof BlueprintRenderer.Layer layer
                    && layer.getScaleX() == .2f && layer.painted && layer.isShown());
            ui(() -> {
                layout.panBy(-layout.getWidth() * 3, 0);
                return null;
            });
            await(() -> find(layout, second) == null);
            ui(() -> {
                layout.panBy(layout.getWidth() * 3, 0);
                return null;
            });
            await(() -> find(layout, second) instanceof BlueprintRenderer.Layer layer && layer.painted);
            ui(() -> {
                layout.fitBlueprint();
                assertTrue(layout.getScaleValue() < .2f);
                assertNull(find(layout, first));
                assertNull(find(layout, second));
                layout.focusCardWhenReady(first.getId());
                return null;
            });
            await(() -> find(layout, first) instanceof ActionCard card && card.isNeedDraw()
                    && find(layout, second) instanceof BlueprintRenderer.Layer layer && layer.painted);
        } finally {
            unmount(layout);
        }
    }

    @Test public void compareRenderedCards() throws Exception {
        Bench.foreground(false);
        failed = 0;
        for (boolean night : new boolean[]{false, true}) {
            Context c = context(night);
            for (ActionType type : SAMPLE) {
                for (Action.ExpandType expand : Action.ExpandType.values()) {
                    FutureTask<Void> check = new FutureTask<>(() -> {
                        inspect(c, type, night, expand);
                        return null;
                    });
                    InstrumentationRegistry.getInstrumentation().runOnMainSync(check);
                    try {
                        check.get();
                    } catch (java.util.concurrent.ExecutionException error) {
                        Log.e("R5Canvas", type + " " + expand, error.getCause());
                        failed++;
                    }
                }
            }
        }
        assertEquals("外框、槽位或像素不一致", 0, failed);
    }
}
