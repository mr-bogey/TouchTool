package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.PointF;
import android.graphics.RectF;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelectDropdown;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.card.NormalActionCard;
import top.bogey.touch_tool.ui.blueprint.geometry.CardGeometry;
import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutEngine;
import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutSpec.Box;
import top.bogey.touch_tool.ui.blueprint.geometry.PinGeometry;
import top.bogey.touch_tool.ui.blueprint.geometry.PinLayoutSpec;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.undo.PinAddRemoveCommand;
import top.bogey.touch_tool.ui.blueprint.undo.PinReorderCommand;
import top.bogey.touch_tool.utils.DisplayUtil;

/** R4 逐卡对照。几何引擎用测量值，基准只读 Android 完成布局后的真实位置。 */
public class GeometryDeviceTest {
    private static final int[] BUTTONS = {R.id.editButton, R.id.lockButton, R.id.expandButton,
            R.id.copyButton, R.id.removeButton};

    // 在隔离 Context 上改变字体与屏幕配置，不改手机设置。
    private static Context context(float font, boolean landscape) {
        Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.fontScale = font;
        config.orientation = landscape ? Configuration.ORIENTATION_LANDSCAPE : Configuration.ORIENTATION_PORTRAIT;
        config.screenWidthDp = landscape ? 914 : 411;
        config.screenHeightDp = landscape ? 411 : 914;
        return new ContextThemeWrapper(base.createConfigurationContext(config), R.style.Theme_TouchTool_DayNight);
    }

    private static void measure(View card) {
        card.measure(0, 0);
        card.layout(0, 0, card.getMeasuredWidth(), card.getMeasuredHeight());
    }

    // 真实值只取左上角、控件尺寸和已应用的平移，避开所有待测的槽位缓存。
    private static float delta(ActionCard card, View v, Box box) {
        if (v == null || v.getVisibility() != View.VISIBLE) {
            assertEquals(Box.EMPTY, box);
            return 0;
        }
        PointF p = DisplayUtil.getLocationRelativeToView(v, card);
        return Math.max(Math.max(Math.abs(p.x - box.left()), Math.abs(p.y - box.top())),
                Math.max(Math.abs(p.x + v.getWidth() - box.right()), Math.abs(p.y + v.getHeight() - box.bottom())));
    }

    private static float endpoint(ActionCard card, PinView pin, PinGeometry geometry) {
        View slot = pin.getSlotBox();
        PointF p = DisplayUtil.getLocationRelativeToView(slot, card);
        boolean out = pin.getPin().isOut();
        if (pin.getPin().isVertical()) {
            p.x += slot.getWidth() / 2f;
            if (out) p.y += slot.getHeight();
        } else {
            p.y += slot.getHeight() / 2f;
            if (out) p.x += slot.getWidth();
        }
        return Math.max(Math.abs(geometry.slotX() - p.x), Math.abs(geometry.slotY() - p.y));
    }

    // 开关两侧使用同一张已排版卡。逐项记录最大绝对偏差，单位 dp。
    private static void compare(NormalActionCard card, String name) throws Exception {
        measure(card);
        CardGeometry geometry = card.geometry();
        View root = card.getChildAt(0);
        assertNotNull(name + " " + card.getWidth() + "x" + card.getHeight()
                + " content " + root.getMeasuredWidth() + "x" + root.getMeasuredHeight()
                + " pending " + card.isLayoutRequested(), geometry);
        assertSame(geometry, card.geometry());
        var spec = geometry.spec;
        float density = card.getResources().getDisplayMetrics().density;
        float size = Math.max(Math.abs(spec.width() - card.getWidth()), Math.abs(spec.height() - card.getHeight()));
        ViewGroup body = card.findViewById(R.id.linearLayout);
        TextView title = body.getChildAt(1).findViewById(R.id.title);
        TextView description = body.getChildAt(2).findViewById(R.id.des);
        float labels = Math.max(delta(card, title, spec.title().box()), delta(card, description, spec.description().box()));
        labels = Math.max(labels, Math.abs(DisplayUtil.getLocationRelativeToView(title, card).y
                + title.getBaseline() - spec.title().baseline()));
        float buttons = delta(card, card.findViewById(R.id.icon), spec.icon());
        for (int i = 0; i < BUTTONS.length; i++) {
            View button = body.getChildAt(i == 0 ? 1 : 3).findViewById(BUTTONS[i]);
            buttons = Math.max(buttons, delta(card, button, spec.buttons().get(i)));
        }
        float ends = 0, hit = 0;
        int count = 0;
        for (Pin pin : card.getAction().getPins()) {
            PinView view = card.getPinView(pin.getId());
            PinGeometry g = geometry.pin(pin.getId());
            if (view == null || view.getVisibility() != View.VISIBLE || view.getWidth() == 0 || view.getHeight() == 0) {
                assertNull(g);
                continue;
            }
            assertNotNull(name + "/" + pin.getTitle(), g);
            assertEquals(pin.getId(), spec.pins().get(count++).id());
            PinLayoutSpec row = g.spec();
            ends = Math.max(ends, endpoint(card, view, g));
            hit = Math.max(hit, delta(card, view, row.row()));
            labels = Math.max(labels, delta(card, view.getTitleView(), row.name().box()));
            labels = Math.max(labels, delta(card, view.getWidgetBox(), row.value()));
            buttons = Math.max(buttons, delta(card, view.getCopyAndPasteButton(), row.clipboard()));
            buttons = Math.max(buttons, delta(card, view.getRemoveButton(), row.remove()));
            buttons = Math.max(buttons, delta(card, view.getDragButton(), row.reorder()));
            RectF actual = new RectF();
            CardLayoutEngine.GEOMETRY_ENGINE = false;
            try {
                card.getPinHitArea(view, actual);
            } finally {
                CardLayoutEngine.GEOMETRY_ENGINE = true;
            }
            Box box = g.hit();
            hit = Math.max(hit, Math.max(Math.max(Math.abs(actual.left - box.left()), Math.abs(actual.right - box.right())),
                    Math.max(Math.abs(actual.top - box.top()), Math.abs(actual.bottom - box.bottom()))));
        }
        assertEquals(count, spec.pins().size());
        Bench.emit(new JSONObject().put("kind", "geometry").put("case", name)
                .put("type", card.getAction().getType().name()).put("pins", count)
                .put("width", spec.width()).put("height", spec.height()).put("density", density)
                .put("sizeDp", size / density).put("endpointDp", ends / density).put("labelDp", labels / density)
                .put("buttonDp", buttons / density).put("hitDp", hit / density));
        assertTrue(name, Math.max(Math.max(size, ends), Math.max(Math.max(labels, buttons), hit)) <= density);
    }

    // 每个注册类型都报告路由。按类型派发到主线程，避免一次占用主线程过久。
    @Test public void registryAndConfigurations() throws Exception {
        Bench.require("geometry");
        Bench.foreground(true);
        Bench.environment();
        var inst = InstrumentationRegistry.getInstrumentation();
        List<String> failures = new ArrayList<>();
        for (ActionType type : ActionType.values()) {
            ActionInfo info = ActionInfo.getActionInfo(type);
            boolean supported = CardLayoutEngine.supports(type);
            Bench.emit(new JSONObject().put("kind", "geometry").put("case", "registry")
                    .put("type", type.name()).put("route", supported ? "geometry" : info == null ? "internal" : "view")
                    .put("card", info == null ? "" : info.getCardClass().getSimpleName()));
            if (!supported) continue;
            inst.runOnMainSync(() -> {
                try {
                    Action action = info.newInstance();
                    action.setExpandType(Action.ExpandType.FULL);
                    action.setPos(0, 0);
                    Task task = new Task();
                    task.addAction(action);
                    compare(new NormalActionCard(context(1f, false), task, action), type.name());
                } catch (Exception | AssertionError e) {
                    failures.add(type.name() + "/" + e + "/" + e.getStackTrace()[0]);
                }
            });
        }
        for (float font : new float[]{.85f, 1f, 1.3f}) {
            for (boolean landscape : new boolean[]{false, true}) {
                inst.runOnMainSync(() -> {
                    try {
                        configurations(context(font, landscape), font + "/" + landscape);
                    } catch (Exception | AssertionError e) {
                        failures.add(e + "/" + e.getStackTrace()[0]);
                    }
                });
            }
        }
        assertTrue(failures.toString(), failures.isEmpty());
    }

    // 隐藏、过滤、等长异宽文字与三种展开状态。
    private static void configurations(Context context, String name) throws Exception {
        Task task = new Task();
        Action action = ActionInfo.getActionInfo(ActionType.GET_NODE_INFO).newInstance();
        action.setPos(-9, 7);
        task.addAction(action);
        NormalActionCard card = new NormalActionCard(context, task, action);
        for (Action.ExpandType state : Action.ExpandType.values()) {
            action.setDescription(switch (state) {
                case NONE -> "";
                case HALF -> "中文备注\n第二行";
                case FULL -> "中英混排 Wide iii WWW 0123456789".repeat(8);
            });
            card.refreshCardInfo();
            card.setExpandType(state);
            compare(card, name + "/" + state.name());
        }
        int all = card.geometry().spec.pins().size();
        Pin select = action.getPins().stream().filter(pin -> pin.getValue() instanceof PinMultiSelectDropdown)
                .findFirst().orElseThrow();
        PinMultiSelectDropdown options = select.getValue(PinMultiSelectDropdown.class);
        options.add(new PinString((String) options.getSelectObjects().get(0).value()));
        action.onValueUpdated(task, select, options);
        card.setExpandType(Action.ExpandType.FULL);
        compare(card, name + "/filter");
        assertTrue(card.geometry().spec.pins().size() < all);
    }

    // 端点按网格位置、拖动余量、相机变换逐步转换。切换开关后禁止使用旧对象。
    @Test public void motionAndSwitches() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context c = context(1f, false);
            Task task = new Task();
            Action action = ActionInfo.getActionInfo(ActionType.DELAY).newInstance();
            action.setPos(0, 0);
            action.setExpandType(Action.ExpandType.FULL);
            task.addAction(action);
            NormalActionCard card = new NormalActionCard(c, task, action);
            card.setTranslationX(321.75f);
            card.setTranslationY(-124.5f);
            measure(card);
            CardGeometry fixed = card.geometry();
            assertNotNull(fixed);
            for (PinLayoutSpec pin : fixed.spec.pins()) {
                assertEquals(0, endpoint(card, card.getPinView(pin.id()), fixed.pin(pin.id())), .01f);
            }
            for (float scale : new float[]{.2f, .4f, .75f, 1f, 1.35f}) {
                card.setScaleX(scale);
                card.setScaleY(scale);
                for (int step = -7; step <= 7; step++) {
                    action.setPos(step, -step);
                    card.setDragRest(step == 7 ? 0 : 12.25f, step == 7 ? 0 : -8.5f);
                    float pan = step * 9.25f;
                    card.setX((step * 40 + card.getDragRestX()) * scale + pan);
                    card.setY((-step * 40 + card.getDragRestY()) * scale - pan);
                    assertSame(fixed, card.geometry());
                    for (PinLayoutSpec pin : fixed.spec.pins()) {
                        PinView view = card.getPinView(pin.id());
                        PointF p = view.getSlotPosInContent(40, new PointF());
                        PointF screen = view.getSlotPosInLayout(scale);
                        assertEquals(p.x * scale + pan, screen.x, .01f);
                        assertEquals(p.y * scale - pan, screen.y, .01f);
                    }
                }
            }
            CardLayoutEngine.useView(ActionType.DELAY, true);
            try {
                assertNull(card.geometry());
            } finally {
                CardLayoutEngine.useView(ActionType.DELAY, false);
            }
            CardLayoutEngine.GEOMETRY_ENGINE = false;
            try {
                assertNull(card.geometry());
            } finally {
                CardLayoutEngine.GEOMETRY_ENGINE = true;
            }
            card.setExpandType(Action.ExpandType.NONE);
            measure(card);
            assertNotSame(fixed, card.geometry());
            assertTrue(card.geometry().spec.pins().size() < fixed.spec.pins().size());
        });
    }

    // 动态列表按真实控件回退，核对热区、排序和撤销后的顺序。
    @Test public void dynamicAndUndo() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            CardLayoutView layout = new CardLayoutView(context(1f, false), null);
            Task task = new Task();
            layout.setTask(task);
            Action template = ActionInfo.getActionInfo(ActionType.NUMBER_ADD).newInstance();
            template.setExpandType(Action.ExpandType.FULL);
            template.setPos(0, 0);
            ActionCard card = layout.addCard(template);
            Action action = card.getAction();
            assertFalse(CardLayoutEngine.supports(action.getType()));
            Pin a = new Pin(new PinDouble(), R.string.pin_number_double, false, true);
            Pin b = new Pin(new PinDouble(), R.string.pin_number_double, false, true);
            int index = action.getPins().size() - 1;
            card.addPin(index, a);
            card.addPin(index + 1, b);
            var add = PinAddRemoveCommand.added(task, action, index + 1, b);
            assertRows(card, a, b);
            add.undo();
            assertRows(card, a);
            assertNull(card.getPinView(b.getId()));
            add.redo();
            assertRows(card, a, b);
            List<Pin> order = new ArrayList<>(action.getPins());
            Collections.swap(order, index, index + 1);
            var reorder = new PinReorderCommand(layout, task, action, action.getPins(), order);
            reorder.redo();
            assertRows(layout.getActionCard(action), b, a);
            reorder.undo();
            assertRows(layout.getActionCard(action), a, b);
            layout.releaseAllCards();
        });
    }

    private static void assertRows(ActionCard card, Pin... expected) {
        measure(card);
        List<PinLayoutSpec> rows = CardLayoutEngine.viewPins(card);
        float last = -1;
        for (Pin pin : expected) {
            PinLayoutSpec row = rows.stream().filter(r -> pin.getId().equals(r.id())).findFirst().orElseThrow();
            assertTrue(row.row().top() > last);
            assertTrue(row.remove().width() > 0);
            assertTrue(row.reorder().width() > 0);
            last = row.row().top();
        }
    }

    // 文字长度不能替代字形宽度。相同 ID 的另一份任务也不能复用旧卡片。
    @Test public void exactTextAndTaskIdentity() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context c = context(1f, false);
            Task first = new Task();
            CardLayoutView layout = new CardLayoutView(c, null);
            layout.setTask(first);
            Action template = ActionInfo.getActionInfo(ActionType.DELAY).newInstance();
            template.setPos(0, 0);
            template.setExpandType(Action.ExpandType.FULL);
            NormalActionCard card = (NormalActionCard) layout.addCard(template);
            Action action = card.getAction();
            action.setDescription("iiiiiii");
            card.refreshCardInfo();
            measure(card);
            String narrow = ActionCard.measureSignature(action, 3.5f);
            assertNotNull(narrow);
            CardGeometry previous = card.geometry();
            assertNotNull(previous);
            action.setDescription("WWWWWWW");
            card.refreshCardInfo();
            card.requestLayout();
            measure(card);
            assertNotEquals(narrow, ActionCard.measureSignature(action, 3.5f));
            assertNotSame(previous, card.geometry());
            assertTrue(card.geometry().spec.description().maxLineWidth() > previous.spec.description().maxLineWidth());
            Task second = new Task();
            second.setId(first.getId());
            layout.setTask(second);
            assertNull(layout.getActionCard(action));
            assertEquals(0, layout.getChildCount());
            assertEquals(0, ActionCard.measuredSizeOf(action.getId()));
            layout.releaseAllCards();
        });
    }

    // 已连的隐藏时间戳必须保留槽位，断开后便退出几何与命中。
    @Test public void hiddenLinkedRows() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Task task = new Task();
            Context c = context(1f, false);
            Action left = ActionInfo.getActionInfo(ActionType.GET_CURRENT_TIME).newInstance();
            Action right = ActionInfo.getActionInfo(ActionType.GET_CURRENT_TIME).newInstance();
            task.addAction(left);
            task.addAction(right);
            Pin a = left.getPins().stream().filter(p -> p.getTitleId() == R.string.get_time_action_timestamp)
                    .findFirst().orElseThrow();
            Pin b = right.getPins().stream().filter(p -> p.getTitleId() == R.string.get_time_action_in_timestamp)
                    .findFirst().orElseThrow();
            NormalActionCard card = new NormalActionCard(c, task, left);
            card.setExpandType(Action.ExpandType.HALF);
            measure(card);
            assertNull(card.geometry().pin(a.getId()));
            a.mutualAddLink(task, b);
            card.setExpandType(Action.ExpandType.NONE);
            measure(card);
            PinGeometry visible = card.geometry().pin(a.getId());
            assertNotNull(visible);
            assertTrue(visible.spec().linked());
            assertEquals(0f, endpoint(card, card.getPinView(a.getId()), visible), .01f);
            a.clearLinks(task);
            card.setExpandType(Action.ExpandType.NONE);
            measure(card);
            assertNull(card.geometry().pin(a.getId()));
        });
    }

    // 两张惰性卡共享预算。用真实已创建的控件数独立核对计数器。
    @Test public void sharedWidgetBudget() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Task task = new Task();
            Context c = context(1f, false);
            CardFactory factory = new CardFactory();
            int budget = 2;
            for (int i = 0; i < 3; i++) {
                Action action = ActionInfo.getActionInfo(ActionType.GET_CURRENT_TIME).newInstance();
                action.setExpandType(Action.ExpandType.FULL);
                task.addAction(action);
                ActionCard card = factory.create(c, task, action, true);
                long before = card.getPinViews().values().stream().filter(PinView::isWidgetReady).count();
                int built = card.loadWidgetBatch(Long.MAX_VALUE, Math.min(1, budget));
                long after = card.getPinViews().values().stream().filter(PinView::isWidgetReady).count();
                assertEquals(after - before, built);
                assertEquals(i < 2 ? 1 : 0, built);
                budget -= built;
            }
            assertEquals(0, budget);
        });
    }

    // 活动主题、字体、方向与任务实例交替变化，旧尺寸不能跨配置误用。
    @Test public void cacheBoundaries() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context current = context(1f, false);
            CardLayoutView layout = new CardLayoutView(current, null);
            Task template = new Task();
            ActionCard old = null;
            for (int i = 0; i < 12; i++) {
                Task task = new Task();
                task.setId(template.getId());
                layout.setTask(task);
                if (old != null) assertNull(layout.getActionCard(old.getAction()));
                Action action = ActionInfo.getActionInfo(ActionType.DELAY).newInstance();
                action.setPos(i, i);
                old = layout.addCard(action);
                measure(old);
                String id = old.getAction().getId();
                assertTrue(ActionCard.measuredSizeOf(id) != 0);
                Configuration next = new Configuration(current.getResources().getConfiguration());
                next.uiMode = next.uiMode & ~Configuration.UI_MODE_NIGHT_MASK
                        | (i % 2 == 0 ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
                next.fontScale = i % 2 == 0 ? .85f : 1.3f;
                next.orientation = i % 2 == 0 ? Configuration.ORIENTATION_LANDSCAPE : Configuration.ORIENTATION_PORTRAIT;
                Context themed = new ContextThemeWrapper(current.createConfigurationContext(next),
                        R.style.Theme_TouchTool_DayNight);
                NormalActionCard other = new NormalActionCard(themed, new Task(),
                        ActionInfo.getActionInfo(ActionType.DELAY).newInstance());
                measure(other);
                assertNotNull(other.geometry());
                assertEquals(0, ActionCard.measuredSizeOf(id));
                CardGeometry before = other.geometry();
                other.dispatchConfigurationChanged(next);
                measure(other);
                assertNotSame(before, other.geometry());
                assertNotNull(other.geometry());
            }
            layout.releaseAllCards();
        });
    }
}
