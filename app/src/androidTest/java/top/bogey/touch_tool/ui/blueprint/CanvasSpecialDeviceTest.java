package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.*;
import static top.bogey.touch_tool.ui.blueprint.CanvasDeviceTest.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.Test;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.parent.DynamicPinsAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinAdd;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.card.DynamicPinsActionAdapter;
import top.bogey.touch_tool.ui.blueprint.card.DynamicPinsActionCard;
import top.bogey.touch_tool.ui.blueprint.undo.BlueprintUndoManager;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.thread.BranchMonitor;

/** 大图、动态针脚、保存重载与长时间运行。长测仅在隔离包明确指定时启动。 */
public class CanvasSpecialDeviceTest {
    private static List<String> order(Action a) {
        List<String> ids = new ArrayList<>();
        for (Pin pin : a.getPins()) if (pin.isDynamic()) ids.add(pin.getId());
        // 运行时有独立的范围标记，不能只检查序列化数组自身。
        var execution = new ArrayList<String>();
        for (Pin pin : ((DynamicPinsAction) a).getDynamicPins()) if (pin.isDynamic()) execution.add(pin.getId());
        assertEquals(a.getType().name(), ids, execution);
        return ids;
    }

    private static DynamicPinsActionAdapter dynamic(View v) {
        if (v instanceof RecyclerView list && list.getAdapter() instanceof DynamicPinsActionAdapter adapter) {
            for (int i = 0; i < adapter.getItemCount(); i++) if (adapter.isDragRowAt(i)) return adapter;
        }
        if (v instanceof ViewGroup parent) {
            for (int i = 0; i < parent.getChildCount(); i++) {
                DynamicPinsActionAdapter adapter = dynamic(parent.getChildAt(i));
                if (adapter != null) return adapter;
            }
        }
        return null;
    }

    private static void measure(ActionCard card) {
        card.measure(0, 0);
        card.layout(0, 0, card.getMeasuredWidth(), card.getMeasuredHeight());
    }

    private static void add(ActionCard card) {
        for (Pin pin : card.getAction().getPins()) {
            if (!(pin.getValue() instanceof PinAdd)) continue;
            var add = card.getPinView(pin.getId());
            assertNotNull(add);
            View button = add.findViewById(R.id.addPinButton);
            assertNotNull(button);
            assertTrue(button.performClick());
            return;
        }
        fail("没有找到添加针脚按钮");
    }

    private static void reorder(ActionCard card) {
        DynamicPinsActionAdapter adapter = dynamic(card);
        assertNotNull(adapter);
        int movable = -1;
        for (int i = 0; i < adapter.getItemCount(); i++) {
            if (!adapter.isDragRowAt(i)) continue;
            if (movable >= 0 && i == movable + 1) {
                adapter.swap(movable, i);
                return;
            }
            movable = i;
        }
        fail("没有可交换的相邻动态行");
    }
    // 按注册表枚举各动态类型，用真实添加按钮构造两行，跨默认针脚的交换不得改变数据。
    @Test public void dynamicRowsAndUndo() throws Exception {
        int checked = 0;
        for (ActionType type : ActionType.values()) {
            ActionInfo info = ActionInfo.getActionInfo(type);
            if (info == null || info.getCardClass() != DynamicPinsActionCard.class) continue;
            ui(() -> {
                CardLayoutView view = new CardLayoutView(context(false), null);
                Task task = new Task();
                view.setTask(task);
                try {
                    Action template = info.newInstance();
                    template.setExpandType(Action.ExpandType.FULL);
                    template.setPos(0, 0);
                    ActionCard card = view.addCard(template);
                    Action a = card.getAction();
                    measure(card);
                    var additions = new BlueprintUndoManager();
                    view.setUndoManager(additions);
                    var initialIds = order(a);
                    int initial = initialIds.size();
                    add(card);
                    var addedIds = order(a);
                    assertTrue(additions.undo());
                    assertEquals(type.name(), initialIds, order(a));
                    assertFalse(additions.undo());
                    assertTrue(additions.redo());
                    assertEquals(type.name(), addedIds, order(a));
                    add(card);
                    measure(card);
                    assertTrue(type.name(), order(a).size() >= initial + 2);
                    List<String> ids = order(a);
                    List<Pin> before = new ArrayList<>(a.getPins());
                    var adapter = dynamic(card);
                    assertNotNull(type.name(), adapter);
                    adapter.swap(-1, 0);
                    for (int i = 0; i < adapter.getItemCount(); i++) {
                        if (!adapter.isDragRowAt(i)) adapter.swap(0, i);
                    }
                    assertEquals(ids, order(a));
                    reorder(card);
                    List<String> changed = order(a);
                    assertNotEquals(type.name(), ids, changed);
                    BlueprintUndoManager history = new BlueprintUndoManager();
                    view.setUndoManager(history);
                    view.recordPinReorder(a, before, a.getPins());
                    assertTrue(history.undo());
                    assertEquals(ids, order(a));
                    assertFalse(history.undo());
                    assertTrue(history.redo());
                    assertEquals(changed, order(a));
                    Task saved = GsonUtil.gson.fromJson(GsonUtil.gson.toJson(task), Task.class);
                    assertEquals(type.name(), changed, order(saved.getAction(a.getId())));
                    ActionCard current = view.getActionCard(a);
                    current.removePin(a.getPinById(changed.get(0)));
                    assertTrue(order(a).size() < changed.size());
                    assertTrue(history.undo());
                    assertEquals(changed, order(a));
                    return null;
                } finally {
                    view.releaseAllCards();
                }
            });
            checked++;
        }
        assertTrue(checked >= 12);
    }

    // 列表和字典使用独立适配器。一次添加的键、值不能在撤销或重做后只剩半行。
    @Test public void listAndMapRowsAreAtomic() throws Exception {
        for (var type : List.of(ActionType.LIST_MAKE, ActionType.MAP_MAKE)) {
            var task = new Task();
            var action = ActionInfo.getActionInfo(type).newInstance();
            action.setPos(0, 0);
            action.setExpandType(Action.ExpandType.FULL);
            task.addAction(action);
            var view = mount(task);
            try {
                await(() -> find(view, action) instanceof ActionCard c && c.isWidgetsEnsured());
                ui(() -> {
                    var history = new BlueprintUndoManager();
                    view.setUndoManager(history);
                    var card = view.getActionCard(action);
                    var initial = order(action);
                    add(card);
                    var added = order(action);
                    assertEquals(initial.size() + (type == ActionType.LIST_MAKE ? 1 : 2), added.size());
                    assertTrue(history.undo());
                    assertEquals(initial, order(action));
                    assertFalse(history.undo());
                    assertTrue(history.redo());
                    assertEquals(added, order(action));
                    card.removePin(action.getPinById(added.get(added.size() - 1)));
                    assertEquals(initial, order(action));
                    assertTrue(history.undo());
                    assertEquals(added, order(action));
                    var saved = GsonUtil.gson.fromJson(GsonUtil.gson.toJson(task), Task.class);
                    assertEquals(added, order(saved.getAction(action.getId())));
                    return null;
                });
            } finally {
                unmount(view);
            }
        }
    }

    // 交替增删，检验行容器与动作数据不会随编辑次数持续增长。
    @Test public void dynamicEdit500() throws Exception {
        Task task = new Task();
        Action action = ActionInfo.getActionInfo(ActionType.NUMBER_ADD).newInstance();
        action.setPos(0, 0);
        action.setExpandType(Action.ExpandType.FULL);
        task.addAction(action);
        var view = mount(task);
        try {
            await(() -> find(view, action) instanceof ActionCard card
                    && card.getWidth() > 0 && card.isWidgetsEnsured());
            int initial = action.getPins().size();
            for (int i = 0; i < 250; i++) {
                ui(() -> {
                    ActionCard card = view.getActionCard(action);
                    add(card);
                    assertEquals(initial + 1, action.getPins().size());
                    for (Pin pin : new ArrayList<>(action.getPins())) {
                        if (!pin.isDynamic()) continue;
                        card.removePin(pin);
                        break;
                    }
                    assertEquals(initial, action.getPins().size());
                    assertEquals(initial, card.getPinViews().size());
                    return null;
                });
                if (i % 10 == 0) InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            }
        } finally {
            unmount(view);
        }
    }
// 一万张卡的保存与加载复用同一份原始任务文件，完成后删除测试副本。
    @Test public void tenThousandRoundTrip() throws Exception {
        Task task = Bench.chain(10_000, true);
        DelayAction card = (DelayAction) task.getActions().get(1);
        card.setExpandType(Action.ExpandType.FULL);
        var view = mount(task);
        boolean original = BlueprintRenderer.CANVAS_RENDERER;
        java.io.File saved = java.io.File.createTempFile("r7-", ".json", Bench.app.getCacheDir());
        try {
            await(() -> find(view, card) instanceof BlueprintRenderer.Layer layer && layer.painted);
            ui(() -> {
                view.panBy(-200, -50);
                view.setScaleValue(.5f);
                view.focusCardWhenReady(card.getId());
                return null;
            });
            await(() -> find(view, card) instanceof ActionCard c && c.isNeedDraw() && c.isWidgetsEnsured());
            ui(() -> {
                var row = view.getActionCard(card).getPinView(card.getDelay().getId());
                row.beginValueEdit();
                android.widget.EditText input = row.findViewById(R.id.lowEdit);
                input.setText("377");
                row.commitValueEdit();
                assertEquals(377, card.getDelay().getValue(PinValueArea.class).getMin());
                return null;
            });
            try (java.io.Writer writer = new java.io.OutputStreamWriter(new java.io.FileOutputStream(saved),
                    java.nio.charset.StandardCharsets.UTF_8)) {
                GsonUtil.gson.toJson(task, writer);
            }
            Task reopened;
            try (java.io.Reader reader = new java.io.InputStreamReader(new java.io.FileInputStream(saved),
                    java.nio.charset.StandardCharsets.UTF_8)) {
                reopened = GsonUtil.gson.fromJson(reader, Task.class);
            }
            assertEquals(task.getActions().size(), reopened.getActions().size());
            for (Action action : task.getActions()) {
                Action next = reopened.getAction(action.getId());
                assertNotNull(next);
                assertEquals(action.getType(), next.getType());
                assertEquals(action.getPos(), next.getPos());
                for (Pin pin : action.getPins()) {
                    Pin copy = next.getPinById(pin.getId());
                    assertNotNull(copy);
                    assertEquals(pin.getLinks(), copy.getLinks());
                }
            }
            DelayAction loaded = (DelayAction) reopened.getAction(card.getId());
            ui(() -> {
                BlueprintRenderer.CANVAS_RENDERER = false;
                view.setTask(reopened);
                view.focusCardWhenReady(loaded.getId());
                return null;
            });
            await(() -> find(view, loaded) instanceof ActionCard c && c.isNeedDraw() && c.isWidgetsEnsured());
            assertEquals(377, loaded.getDelay().getValue(PinValueArea.class).getMin());
        } finally {
            BlueprintRenderer.CANVAS_RENDERER = original;
            unmount(view);
            java.nio.file.Files.deleteIfExists(saved.toPath());
        }
    }

    // 真机按系统单调时钟运行，定期换页并用弱引用检测退出页面。普通测试不启动长测。
    @Test public void continuousCanvas() throws Exception {
        Bench.require("canvas7");
        Task first = Bench.chain(1000, true);
        Task second = Bench.chain(3000, true);
        long begin = SystemClock.elapsedRealtime();
        long duration = Long.parseLong(Bench.args.getString("durationMs", "1800000"));
        long nextSample = begin + 60_000;
        List<WeakReference<CardLayoutView>> released = new ArrayList<>();
        Bench.foreground(true);
        int cycles = 0;
        CardLayoutView layout = mount(first);
        Bench.environment();
        try {
            while (SystemClock.elapsedRealtime() - begin < duration) {
                int step = cycles++ % 16;
                CardLayoutView view = layout;
                ui(() -> {
                    switch (step) {
                        case 0 -> view.setTask(first);
                        case 1, 2, 3 -> view.panBy(-180, -40);
                        case 4 -> view.setScaleValue(.5f);
                        case 5 -> view.focusCardWhenReady(first.getActions().get(2).getId());
                        case 6 -> view.fitBlueprint();
                        case 7 -> view.focusCardWhenReady(first.getActions().get(3).getId());
                        case 8 -> view.setTask(second);
                        case 9, 10, 11 -> view.panBy(180, 40);
                        case 12 -> view.setScaleValue(.4f);
                        case 13 -> view.focusCardWhenReady(second.getActions().get(4).getId());
                        case 14 -> view.setScaleValue(1f);
                        case 15 -> view.releaseOffscreenCards();
                    }
                    return null;
                });
                SystemClock.sleep(360);
                long now = SystemClock.elapsedRealtime();
                if (now >= nextSample || now - begin >= duration) {
                    nextSample += 60_000;
                    int childCount = ui(view::getChildCount);
                    unmount(layout);
                    released.add(new WeakReference<>(layout));
                    layout = mount(first);
                    System.gc();
                    int live = 0;
                    for (var ref : released) if (ref.get() != null) live++;
                    Bench.emit(new JSONObject().put("kind", "canvas7").put("elapsedMs", now - begin)
                            .put("cycles", cycles).put("released", released.size()).put("live", live)
                            .put("children", childCount).put("resources", Bench.resources()));
                    assertTrue("退出的画布持续滞留 " + live, live <= 2);
                }
            }
        } finally {
            unmount(layout);
        }
    }

    // 所有已注册的槽位和编辑器必须能通过真机构造器契约；单类回退保留其他开始卡。
    @Test public void registryAndSwitches() throws Exception {
        ui(() -> {
            int count = 0;
            for (var field : PinInfo.class.getDeclaredFields()) {
                if (field.getType() != PinInfo.class || !java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
                field.setAccessible(true);
                PinInfo info = (PinInfo) field.get(null);
                info.getSlot().getConstructor(android.content.Context.class, Pin.class);
                if (info.getWidget() != null) info.getWidget().getConstructor(android.content.Context.class, ActionCard.class,
                        top.bogey.touch_tool.ui.blueprint.pin.PinView.class, info.getClazz(), boolean.class);
                count++;
            }
            assertEquals(42, count);
            Action a = ActionInfo.getActionInfo(ActionType.BATTERY_START).newInstance();
            Action b = ActionInfo.getActionInfo(ActionType.SCREEN_START).newInstance();
            a.setPos(0, 0);
            b.setPos(40, 40);
            assertTrue(BlueprintRenderer.handles(a));
            try {
                BlueprintRenderer.CANVAS_SPECIAL_CARD.remove(a.getType());
                assertFalse(BlueprintRenderer.handles(a));
                assertTrue(BlueprintRenderer.handles(b));
            } finally {
                BlueprintRenderer.CANVAS_SPECIAL_CARD.add(a.getType());
            }
            return null;
        });
    }

    // 通过系统虚拟节点提供器读取标题、五个工具按钮和针脚，从无障碍点击进入原生编辑。
    @Test public void accessibilityAndFocus() throws Exception {
        Task task = Bench.chain(1000, false);
        DelayAction a = (DelayAction) task.getActions().get(1);
        a.setExpandType(Action.ExpandType.FULL);
        CardLayoutView view = mount(task);
        try {
            await(() -> find(view, a) instanceof BlueprintRenderer.Layer layer && layer.painted);
            ui(() -> {
                var history = new BlueprintUndoManager();
                view.setUndoManager(history);
                var layer = (BlueprintRenderer.Layer) find(view, a);
                layer.enableAccessibility();
                var provider = layer.getAccessibilityNodeProvider();
                assertNotNull(provider);
                var ids = new ArrayList<Integer>();
                var helper = (BlueprintAccessibility) androidx.core.view.ViewCompat.getAccessibilityDelegate(layer);
                assertNotNull(helper);
                helper.getVisibleVirtualViews(ids);
                assertEquals(List.of(0, 1, 3, 2, 4, 5), ids.subList(0, 6));
                for (int i = 0; i < a.getPins().size(); i++) assertEquals(10 + i, (int) ids.get(i + 6));
                assertEquals(6 + a.getPins().size(), provider.createAccessibilityNodeInfo(-1).getChildCount());
                assertTrue(provider.createAccessibilityNodeInfo(0).isHeading());
                assertTrue(provider.createAccessibilityNodeInfo(0).getText().toString().contains(a.getTitle()));
                for (int i = 1; i <= 5; i++) {
                    var node = provider.createAccessibilityNodeInfo(i);
                    assertTrue(node.isClickable());
                    assertFalse(node.getContentDescription().toString().isEmpty());
                }
                var lock = provider.createAccessibilityNodeInfo(2);
                var screen = new android.graphics.Rect();
                lock.getBoundsInScreen(screen);
                var local = layer.stamp.geometry().spec.buttons().get(1);
                int[] origin = new int[2];
                layer.getLocationOnScreen(origin);
                assertEquals(origin[0] + layer.getScaleX() * local.left(), screen.left, 1f);
                assertEquals(origin[1] + layer.getScaleY() * local.top(), screen.top, 1f);
                assertEquals(local.width() * layer.getScaleX(), screen.width(), 1f);
                assertEquals(local.height() * layer.getScaleY(), screen.height(), 1f);
                int index = a.getPins().indexOf(a.getDelay());
                assertTrue(provider.createAccessibilityNodeInfo(10 + index).getContentDescription().toString()
                        .contains(a.getDelay().getTitle()));
                assertFalse(a.isLocked());
                assertTrue(provider.performAction(2, android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null));
                return null;
            });
            await(() -> find(view, a) instanceof ActionCard && a.isLocked());
            var far = task.getActions().get(100);
            ui(() -> {
                view.focusCardWhenReady(far.getId());
                return null;
            });
            await(() -> find(view, far) instanceof ActionCard c && c.isNeedDraw() && view.getSelectedActions().contains(far));
        } finally {
            unmount(view);
        }
    }

    private static Bitmap badgeArea(View card) {
        int edge = Math.round(28 * card.getResources().getDisplayMetrics().density);
        Bitmap area = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(area);
        canvas.translate(edge - card.getWidth(), 0);
        card.draw(canvas);
        return area;
    }

    // 执行副本以原 id 触发角标。实际硬件绘制回调和区域像素同时校验，收尾后角标必须消失。
    @Test public void runningBadgeAndLocalRefresh() throws Exception {
        Task task = Bench.chain(1000, false);
        DelayAction a = (DelayAction) task.getActions().get(1);
        DelayAction other = (DelayAction) task.getActions().get(2);
        other.setPos(0, 30);
        a.setExpandType(Action.ExpandType.FULL);
        other.setExpandType(Action.ExpandType.FULL);
        var view = mount(task);
        try {
            await(() -> find(view, a) instanceof BlueprintRenderer.Layer layer && layer.painted
                    && find(view, other) instanceof BlueprintRenderer.Layer b && b.painted);
            var layer = ui(() -> (BlueprintRenderer.Layer) find(view, a));
            var neighbor = ui(() -> (BlueprintRenderer.Layer) find(view, other));
            var original = ui(() -> layer.stamp);
            var adjacent = ui(() -> neighbor.stamp);
            Bitmap idle = ui(() -> {
                Bitmap before = badgeArea(layer);
                layer.painted = false;
                return before;
            });
            BranchMonitor.addRunning(a.getId());
            try {
                await(() -> layer.painted);
                ui(() -> {
                    Bitmap active = badgeArea(layer);
                    assertFalse(idle.sameAs(active));
                    active.recycle();
                    layer.painted = false;
                    return null;
                });
            } finally {
                BranchMonitor.removeRunning(a.getId());
            }
            await(() -> layer.painted);
            ui(() -> {
                Bitmap restored = badgeArea(layer);
                assertTrue(idle.sameAs(restored));
                restored.recycle();
                idle.recycle();
                a.getDelay().setValue(task, new PinValueArea(222, 333));
                return null;
            });
            await(() -> layer.stamp != original);
            ui(() -> {
                assertSame(layer, find(view, a));
                assertSame(adjacent, neighbor.stamp);
                view.focusCardWhenReady(a.getId());
                assertEquals(List.of(a), view.getSelectedActions());
                assertSame(a, view.getActionCard(a).getAction());
                assertEquals(222, a.getDelay().getValue(PinValueArea.class).getMin());
                return null;
            });
        } finally {
            unmount(view);
        }
    }

    // 只分配远端的一条窄带，验证实际导出像素，且导出结束后回收此次临时物化的视图。
    @Test public void captureIncludesOffscreen() throws Exception {
        Task task = Bench.chain(100, false);
        var near = task.getActions().get(1);
        var far = task.getActions().get(100);
        for (Action a : task.getActions()) a.setPos(0, 500);
        near.setPos(0, 0);
        far.setPos(0, 1000);
        var view = mount(task);
        try {
            await(() -> find(view, near) instanceof BlueprintRenderer.Layer layer && layer.painted);
            ui(() -> {
                assertNull(find(view, far));
                float scale = view.getScaleValue();
                var ctx = view.prepareTaskCapture();
                try {
                    assertTrue(find(view, far) instanceof BlueprintRenderer.Layer);
                    var node = find(view, far);
                    int x = Math.round(node.getX() - ctx.left), y = Math.round(node.getY() - ctx.top);
                    assertTrue(y > view.getHeight());
                    assertTrue(ctx.height >= y + node.getHeight() && ctx.width >= x + node.getWidth());
                    Bitmap pixels = Bitmap.createBitmap(ctx.width, node.getHeight(), Bitmap.Config.ARGB_8888);
                    view.drawCaptureBand(new Canvas(pixels), ctx, y);
                    int different = 0;
                    int background = pixels.getPixel(0, 0);
                    for (int j = 0; j < pixels.getHeight(); j += 2) {
                        for (int i = x; i < x + node.getWidth(); i += 2) {
                            if (pixels.getPixel(i, j) != background) different++;
                        }
                    }
                    assertTrue("截图缺失远端卡片", different > node.getWidth() * node.getHeight() / 10);
                    pixels.recycle();
                } finally {
                    view.restoreTaskCapture();
                }
                assertEquals(scale, view.getScaleValue(), 0f);
                return null;
            });
            await(() -> find(view, far) == null);
        } finally {
            unmount(view);
        }
    }

    private record Drag(RecyclerView list, View from, View to, float x, float y, long start) {
        // 向实际列表分派一个指针流，交给 ItemTouchHelper 自行判定长按、让位、换位与收尾。
        void send(int type, float progress) throws Exception {
            ui(() -> {
                var e = android.view.MotionEvent.obtain(start, SystemClock.uptimeMillis(),
                        type, x, y + progress * from.getHeight(), 0);
                try {
                    list.dispatchTouchEvent(e);
                } finally {
                    e.recycle();
                }
                return null;
            });
        }
    }

    @Test public void longPressAndSettle() throws Exception {
        Task task = new Task();
        Action action = ActionInfo.getActionInfo(ActionType.NUMBER_ADD).newInstance();
        action.setPos(0, 0);
        action.setExpandType(Action.ExpandType.FULL);
        task.addAction(action);
        var view = mount(task);
        try {
            await(() -> find(view, action) instanceof ActionCard card
                    && card.getWidth() > 0 && card.isWidgetsEnsured());
            var history = new BlueprintUndoManager();
            ui(() -> {
                ActionCard card = view.getActionCard(action);
                add(card);
                add(card);
                view.setUndoManager(history);
                return null;
            });
            await(() -> {
                RecyclerView list = view.getActionCard(action).findViewById(R.id.inPinBox);
                return !list.hasPendingAdapterUpdates() && !list.isAnimating();
            });
            List<String> before = order(action);
            Drag drag = ui(() -> {
                RecyclerView list = view.getActionCard(action).findViewById(R.id.inPinBox);
                var rows = (DynamicPinsActionAdapter) list.getAdapter();
                for (int i = 0; i < rows.getItemCount() - 1; i++) {
                    if (rows.isDragRowAt(i) && rows.isDragRowAt(i + 1)) {
                        var first = list.findViewHolderForAdapterPosition(i).itemView;
                        var second = list.findViewHolderForAdapterPosition(i + 1).itemView;
                        return new Drag(list, first, second, first.getLeft() + first.getWidth() * .5f,
                                first.getTop() + first.getHeight() * .5f, SystemClock.uptimeMillis());
                    }
                }
                throw new AssertionError("找不到相邻可拖行");
            });
            drag.send(android.view.MotionEvent.ACTION_DOWN, 0);
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 200);
            drag.send(android.view.MotionEvent.ACTION_MOVE, .15f);
            drag.send(android.view.MotionEvent.ACTION_MOVE, .35f);
            await(() -> drag.to.getTranslationY() < 0);
            assertEquals(before, order(action));
            drag.send(android.view.MotionEvent.ACTION_MOVE, .72f);
            await(() -> !before.equals(order(action)));
            drag.send(android.view.MotionEvent.ACTION_UP, .72f);
            await(() -> drag.from.getTranslationY() == 0 && drag.to.getTranslationY() == 0 && !drag.list.isAnimating());
            ui(() -> {
                var changed = order(action);
                assertTrue(history.undo());
                assertEquals(before, order(action));
                assertFalse(history.undo());
                assertTrue(history.redo());
                assertEquals(changed, order(action));
                return null;
            });
        } finally {
            unmount(view);
        }
    }
}
