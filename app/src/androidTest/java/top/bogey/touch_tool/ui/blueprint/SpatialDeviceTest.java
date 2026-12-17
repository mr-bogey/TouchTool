package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;

/** 真实卡片、连线路径和子 View 层级，测试模型仅在内存中构造。 */
public class SpatialDeviceTest {
    private final boolean old = BlueprintSpatialIndex.SPATIAL_INDEX;
    private final boolean verify = BlueprintSpatialIndex.VERIFY_SPATIAL_INDEX;

    @Before public void enable() {
        BlueprintSpatialIndex.SPATIAL_INDEX = BlueprintSpatialIndex.VERIFY_SPATIAL_INDEX = true;
    }

    @After public void restore() {
        BlueprintSpatialIndex.SPATIAL_INDEX = old;
        BlueprintSpatialIndex.VERIFY_SPATIAL_INDEX = verify;
    }

    // 读取索引身份以核对平移缩放与局部更新都未重建整图。
    private static BlueprintSpatialIndex<?> index(Object source, String name) {
        try {
            Field field = source.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return (BlueprintSpatialIndex<?>) field.get(source);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static ActionCard hit(CardLayoutView layout, float x, float y, boolean lock) {
        try {
            var method = CardLayoutView.class.getDeclaredMethod("getActionCard", float.class, float.class, boolean.class);
            method.setAccessible(true);
            return (ActionCard) method.invoke(layout, x, y, lock);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    @Test public void lockedTopLayerAndIncrementalMoves() {
        var inst = InstrumentationRegistry.getInstrumentation();
        inst.runOnMainSync(() -> {
            var context = new ContextThemeWrapper(inst.getTargetContext(), R.style.Theme_TouchTool_DayNight);
            CardLayoutView layout = new CardLayoutView(context, null);
            layout.setTask(new Task());
            ActionCard[] cards = new ActionCard[40];
            for (int i = 0; i < cards.length; i++) {
                DelayAction action = new DelayAction();
                action.setPos(i < 2 ? 0 : i * 60, 0);
                cards[i] = layout.addCard(action);
            }
            layout.measure(View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(2600, View.MeasureSpec.EXACTLY));
            layout.layout(0, 0, 1400, 2600);
            layout.updateCardsPos();
            assertSame(cards[1], hit(layout, 5, 5, false));
            BlueprintSpatialIndex<?> index = index(layout, "cardIndex");
            cards[1].getAction().setLocked(true);
            assertNull(hit(layout, 5, 5, true));
            cards[0].bringToFront();
            assertSame(cards[0], hit(layout, 5, 5, true));
            cards[0].getAction().setPos(-90, 0);
            layout.updateCardPos(cards[0]);
            assertSame(cards[1], hit(layout, 5, 5, false));
            float x = -90 * layout.getScaleGridSize() + 5;
            assertSame(cards[0], hit(layout, x, 5, true));
            layout.setScaleValue(.65f);
            assertSame(cards[0], hit(layout, -90 * layout.getScaleGridSize() + 5, 5, true));
            layout.removeActionForUndo(cards[0].getAction());
            assertNull(hit(layout, -90 * layout.getScaleGridSize() + 5, 5, false));
            assertSame(index, index(layout, "cardIndex"));
            assertEquals(39, index.size());
            layout.releaseAllCards();
            assertNull(index(layout, "cardIndex"));
            assertNull(layout.getTask());
        });
    }

    @Test public void crossingWireWithOffscreenEndpoints() {
        var inst = InstrumentationRegistry.getInstrumentation();
        inst.runOnMainSync(() -> {
            var context = new ContextThemeWrapper(inst.getTargetContext(), R.style.Theme_TouchTool_DayNight);
            Task task = new Task();
            DelayAction[] actions = new DelayAction[40];
            Map<String, ActionCard> cards = new LinkedHashMap<>();
            for (int i = 0; i < actions.length; i++) {
                DelayAction a = actions[i] = new DelayAction();
                a.setPos(i == 0 ? -90 : 90 + i*64, 0);
                task.addAction(a);
                if (i > 0) actions[i-1].getOutPin().mutualAddLink(task, a.getInPin());
            }
            CardFactory factory = new CardFactory();
            for (DelayAction a : actions) {
                ActionCard card = factory.create(context, task, a, true);
                card.measure(0, 0);
                card.layout(0, 0, card.getMeasuredWidth(), card.getMeasuredHeight());
                card.setNeedDraw(false);
                cards.put(a.getId(), card);
            }
            LinkScene scene = new LinkScene();
            scene.rebuild(cards);
            Bitmap image = Bitmap.createBitmap(256, 2048, Bitmap.Config.ARGB_8888);
            try {
                Canvas canvas = new Canvas(image);
                canvas.translate(128, 768);
                RectF view = new RectF(-128, -768, 128, 1280);
                Paint ink = new Paint();
                ink.setStyle(Paint.Style.STROKE);
                scene.draw(canvas, ink, 40, view, Collections.emptySet(), null, null, false, null);
                BlueprintSpatialIndex<?> index = index(scene, "boundsIndex");
                assertEquals(39, index.size());
                int changes = index.changes();
                boolean drawn = false;
                for (int i = 0; i < 2048; i++) drawn |= image.getPixel(128, i) != 0;
                assertTrue("横穿中心的路径没有画出", drawn);
                // 大蓝图会把两端都回收到窗口外，不能依赖已挂载的控件。
                Map<String, top.bogey.touch_tool.bean.action.Action> models = new LinkedHashMap<>();
                for (DelayAction a : actions) models.put(a.getId(), a);
                OffscreenLinks offscreen = new OffscreenLinks(40, models, task.getActions(), cards);
                assertEquals(0, index(offscreen, "index").size());
                for (DelayAction action : actions) offscreen.mount(action, false);
                assertEquals(39, index(offscreen, "index").size());
                BlueprintOverview overview = new BlueprintOverview(context, 40, () -> {});
                image.eraseColor(0);
                offscreen.draw(canvas, ink, view, task, overview, null);
                drawn = false;
                for (int i = 0; i < 2048; i++) drawn |= image.getPixel(128, i) != 0;
                assertTrue("回收两端后路径仍应可见", drawn);
                actions[1].setPos(-50, 0);
                offscreen.changed(actions[1]);
                actions[1].setPos(154, 0);
                offscreen.changed(actions[1]);
                view.offset(400, 0);
                view.inset(-100, -100);
                scene.draw(canvas, ink, 40, view, Collections.emptySet(), null, null, false, null);
                assertEquals(changes, index.changes());
                actions[0].setPos(50, 0);
                offscreen.changed(actions[0]);
                image.eraseColor(0);
                offscreen.draw(canvas, ink, view, task, overview, null);
                for (int i = 0; i < 2048; i++) assertEquals(0, image.getPixel(128, i));
                overview.clear();
                scene.geometryChanged(actions[0].getId());
                scene.draw(canvas, ink, 40, view, Collections.emptySet(), null, null, false, null);
                assertEquals(changes + 1, index.changes());
                assertTrue(index.find(-128, -768, 128, 1280).isEmpty());
                actions[0].getOutPin().clearLinks(task);
                scene.cardChanged(actions[0].getId());
                scene.cardChanged(actions[1].getId());
                scene.rebuild(cards);
                scene.draw(canvas, ink, 40, view, Collections.emptySet(), null, null, false, null);
                assertSame(index, index(scene, "boundsIndex"));
                assertEquals(38, index.size());
                actions[0].getOutPin().mutualAddLink(task, actions[1].getInPin());
                scene.cardChanged(actions[0].getId());
                scene.cardChanged(actions[1].getId());
                scene.rebuild(cards);
                scene.draw(canvas, ink, 40, view, Collections.emptySet(), null, null, false, null);
                assertEquals(39, index.size());
                assertSame(index, index(scene, "boundsIndex"));
            } finally {
                image.recycle();
            }
        });
    }
}
