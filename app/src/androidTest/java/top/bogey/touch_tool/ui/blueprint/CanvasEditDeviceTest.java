package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.*;
import static top.bogey.touch_tool.ui.blueprint.CanvasDeviceTest.*;

import android.os.SystemClock;
import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.view.inputmethod.InputMethodManager;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import top.bogey.touch_tool.utils.DisplayUtil;
import android.graphics.Bitmap;
import java.util.List;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelectDropdown;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinTime;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinColor;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinVariableString;
import top.bogey.touch_tool.utils.GsonUtil;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;

import org.junit.Test;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutSpec.Box;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.undo.BlueprintUndoManager;

/** 使用完整视图树分发触摸，断言数据、历史与操作结束后的编辑控件存活数。 */
public class CanvasEditDeviceTest {
    private static void touch(CardLayoutView layout, int code, float x, float y) {
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, code, x, y, 0);
        try {
            layout.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    static Task sparse() throws Exception {
        Task task = Bench.chain(1000, false);
        for (int i = 0; i < task.getActions().size(); i++) task.getActions().get(i).setPos(200 + i * 25, 500);
        return task;
    }

    // 两张卡完全重叠，标题拖动只允许改变最后绘制的一张。真实分发经过阈值、余量和松手吸附。
    @Test public void overlapAndSnapAtFiveScales() throws Exception {
        for (float scale : new float[]{.2f, .5f, .75f, 1f, BlueprintCamera.MAX_SCALE}) {
            Task task = sparse();
            Action lower = task.getActions().get(1), top = task.getActions().get(2);
            lower.setPos(0, 0);
            top.setPos(0, 0);
            lower.setExpandType(Action.ExpandType.FULL);
            top.setExpandType(Action.ExpandType.FULL);
            var view = mount(task);
            try {
                await(() -> find(view, top) instanceof BlueprintRenderer.Layer v && v.painted);
                ui(() -> {
                    var history = new BlueprintUndoManager();
                    view.setUndoManager(history);
                    view.setEditable(true);
                    var layer = (BlueprintRenderer.Layer) find(view, top);
                    assertTrue(view.indexOfChild(layer) > view.indexOfChild(find(view, lower)));
                    var title = layer.stamp.geometry().spec.title().box();
                    float lx = (title.left() + title.right()) / 2;
                    float ly = (title.top() + title.bottom()) / 2;
                    int gx = Math.round((view.getWidth() / 2f - layer.getX() - lx * view.getScale()) / view.getScaleGridSize());
                    int gy = Math.round((view.getHeight() / 2f - layer.getY() - ly * view.getScale()) / view.getScaleGridSize());
                    lower.setPos(gx, gy);
                    top.setPos(gx, gy);
                    view.refreshArrangedCards();
                    view.setScaleValue(scale);
                    float x = layer.getX() + lx * scale, y = layer.getY() + ly * scale;
                    float grid = view.getScaleGridSize();
                    float left = layer.getX();
                    touch(view, MotionEvent.ACTION_DOWN, x, y);
                    touch(view, MotionEvent.ACTION_MOVE, x + 100, y);
                    touch(view, MotionEvent.ACTION_MOVE, x + 100 + 2.25f * grid, y);
                    assertEquals("拖动余量 " + scale, left + 2.25f * grid, find(view, top).getX(), 1f);
                    touch(view, MotionEvent.ACTION_UP, x + 100 + 2.25f * grid, y);
                    assertEquals(gx, lower.getPos().x);
                    assertEquals(gx + 2, top.getPos().x);
                    assertEquals(left + 2 * grid, find(view, top).getX(), 1f);
                    assertTrue(history.undo());
                    assertFalse(history.undo());
                    assertEquals(gx, top.getPos().x);
                    assertTrue(history.redo());
                    assertEquals(gx + 2, top.getPos().x);
                    top.setLocked(true);
                    view.cleanSelectedCards();
                    x += 2 * grid;
                    touch(view, MotionEvent.ACTION_DOWN, x, y);
                    touch(view, MotionEvent.ACTION_MOVE, x + 100, y);
                    touch(view, MotionEvent.ACTION_MOVE, x + 200, y);
                    touch(view, MotionEvent.ACTION_CANCEL, x + 200, y);
                    assertEquals(gx + 2, top.getPos().x);
                    assertEquals(gx, lower.getPos().x);
                    return null;
                });
            } finally {
                unmount(view);
            }
        }
    }

    // 逐类型使用真实注册控件及 PinView 编辑入口。模拟外部选择器返回值，不读取设备相册或用户变量。
    @Test public void editorValueTransactions() throws Exception {
        Task task = sparse();
        Action first = task.getActions().get(1);
        first.setExpandType(Action.ExpandType.FULL);
        first.setPos(0, 0);
        var view = mount(task);
        try {
            await(() -> find(view, first) instanceof BlueprintRenderer.Layer layer && layer.painted);
            ActionCard card = ui(() -> view.getActionCard(first));
            var varAfter = new PinVariableString();
            varAfter.setValue(java.util.UUID.randomUUID().toString());
            var select = new PinSingleSelect(List.of("甲", "乙"));
            select.setValue("甲");
            var selectAfter = new PinSingleSelect(List.of("甲", "乙"));
            selectAfter.setValue("乙");
            var image = new PinImage();
            Bitmap sample = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
            sample.eraseColor(0xffeee7ab);
            image.setImage(sample);
            var multi = new PinMultiSelect(new PinString());
            var dropdown = new PinMultiSelectDropdown();
            var option = new PinMultiSelect.MultiSelectObject("甲", "选项", "A");
            multi.addSelectObject(option);
            dropdown.addSelectObject(option);
            var multiAfter = multi.copy();
            var dropdownAfter = dropdown.copy();
            multiAfter.add(new PinString("A"));
            dropdownAfter.add(new PinString("A"));
            PinBase[][] values = {
                    {new PinDouble(1.25), new PinDouble(-37.5)},
                    {new PinString("甲"), new PinString("乙")},
                    {select, selectAfter},
                    {multi, multiAfter},
                    {dropdown, dropdownAfter},
                    {new PinVariableString(), varAfter},
                    {new PinImage(), image},
                    {new PinTime(60_000), new PinTime(180_000)},
                    {new PinColor(), new PinColor(new PinColor.ColorInfo(0xff128374, 20, 100))}
            };
            for (PinBase[] pair : values) {
                Pin pin = new Pin(pair[0], R.string.pin_string);
                BlueprintUndoManager history = new BlueprintUndoManager();
                ui(() -> {
                    view.setUndoManager(null);
                    card.addPin(pin);
                    view.setUndoManager(history);
                    return null;
                });
                await(() -> card.getPinView(pin.getId()) != null && card.getPinView(pin.getId()).isAttachedToWindow());
                String name = pair[0].getClass().getSimpleName();
                String start = GsonUtil.toJson(pair[0]), expected = GsonUtil.toJson(pair[1]);
                assertNotEquals(name, start, expected);
                ui(() -> {
                    PinView row = card.getPinView(pin.getId());
                    assertTrue(name, PinInfo.getPinInfo(pair[0]).getWidget().isInstance(row.getWidgetBox().getChildAt(0)));
                    row.beginValueEdit();
                    pin.setValue(pair[1].copy());
                    touch(view, MotionEvent.ACTION_CANCEL, 1, 1);
                    assertEquals(name, start, GsonUtil.toJson(pin.getValue()));
                    assertFalse(history.undo());
                    row.beginValueEdit();
                    pin.setValue(task, pair[1]);
                    row.commitValueEdit();
                    assertTrue(name, history.undo());
                    assertEquals(name, start, GsonUtil.toJson(pin.getValue()));
                    assertTrue(name, history.redo());
                    assertEquals(name, expected, GsonUtil.toJson(pin.getValue()));
                    assertEquals(name, pair[1].getClass(), pin.getValue().getClass());
                    if (pin.getValue() instanceof PinMultiSelect selected)
                        assertEquals(name, List.of(option), selected.getSelectObjects());
                    return null;
                });
                ui(() -> {
                    var row = card.getPinView(pin.getId());
                    assertTrue(name, PinInfo.getPinInfo(pair[1]).getWidget().isInstance(row.getWidgetBox().getChildAt(0)));
                    view.setUndoManager(null);
                    card.removePin(pin);
                    return null;
                });
            }
        } finally {
            unmount(view);
        }
    }

    // 连线中点位于两张卡之间，命中后复用原来的定位与跳回控件。
    @Test public void tapConnectionAndReturn() throws Exception {
        Task task = sparse();
        DelayAction a = (DelayAction) task.getActions().get(1), b = (DelayAction) task.getActions().get(2);
        a.setExpandType(Action.ExpandType.FULL);
        b.setExpandType(Action.ExpandType.FULL);
        a.setPos(0, 0);
        b.setPos(0, 39);
        var view = mount(task);
        try {
            await(() -> find(view, a) instanceof BlueprintRenderer.Layer src && src.painted
                    && find(view, b) instanceof BlueprintRenderer.Layer dst && dst.painted);
            ui(() -> {
                var src = (BlueprintRenderer.Layer) find(view, a);
                var dst = (BlueprintRenderer.Layer) find(view, b);
                var p = src.slot(a.getOutPin().getId()).getSlotPosInContent(0, new android.graphics.PointF());
                var q = dst.slot(b.getInPin().getId()).getSlotPosInContent(0, new android.graphics.PointF());
                float x = src.getX() + (p.x + q.x) * view.getScale() / 2;
                float y = (src.getY() + dst.getY() + (p.y + q.y) * view.getScale()) / 2;
                assertTrue(y > src.getY() + src.getHeight() * view.getScale() && y < dst.getY());
                var back = new View(view.getContext());
                view.setJumpBackButton(back);
                assertEquals(View.GONE, back.getVisibility());
                touch(view, MotionEvent.ACTION_DOWN, x, y);
                touch(view, MotionEvent.ACTION_UP, x, y);
                assertEquals(View.VISIBLE, back.getVisibility());
                assertEquals(List.of(b), view.getSelectedActions());
                view.jumpBack();
                assertEquals(View.GONE, back.getVisibility());
                assertTrue(a.getOutPin().getLinks().containsKey(b.getInPin().getId()));
                return null;
            });
        } finally {
            unmount(view);
        }
    }

    private static boolean keyboardVisible(View view) {
        var insets = ViewCompat.getRootWindowInsets(view);
        return insets != null && insets.isVisible(WindowInsetsCompat.Type.ime());
    }

    // 只改变测试宿主的请求方向，退出时恢复原值。真实输入法弹起后旋转，临时编辑器不能残留。
    @Test public void focusKeyboardRotateAndSwitch() throws Exception {
        Task task = sparse();
        var action = (DelayAction) task.getActions().get(1);
        action.setExpandType(Action.ExpandType.FULL);
        action.setPos(0, 0);
        CardLayoutView view = mount(task);
        Activity activity = (Activity) view.getContext();
        int initialRequest = activity.getRequestedOrientation();
        int initialDirection = activity.getResources().getConfiguration().orientation;
        int nextDirection = initialDirection == Configuration.ORIENTATION_PORTRAIT
                ? Configuration.ORIENTATION_LANDSCAPE : Configuration.ORIENTATION_PORTRAIT;
        try {
            await(() -> find(view, action) instanceof BlueprintRenderer.Layer layer && layer.painted);
            EditText input = ui(() -> {
                ActionCard card = view.getActionCard(action);
                var row = card.getPinView(action.getDelay().getId());
                EditText edit = row.findViewById(R.id.lowEdit);
                var topLeft = DisplayUtil.getLocationRelativeToView(edit, card);
                float x = card.getX() + (topLeft.x + edit.getWidth() / 2f) * view.getScale();
                float y = card.getY() + (topLeft.y + edit.getHeight() / 2f) * view.getScale();
                touch(view, MotionEvent.ACTION_DOWN, x, y);
                touch(view, MotionEvent.ACTION_UP, x, y);
                return edit;
            });
            await(input::isFocused);
            ui(() -> {
                activity.getSystemService(InputMethodManager.class).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
                return null;
            });
            await(() -> keyboardVisible(view));
            ui(() -> {
                input.setText("72");
                activity.setRequestedOrientation(nextDirection == Configuration.ORIENTATION_LANDSCAPE
                        ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                return null;
            });
            await(() -> view.getResources().getConfiguration().orientation == nextDirection
                    && view.temporaryEditors() == 0 && !input.isAttachedToWindow() && !keyboardVisible(view));
            ui(() -> {
                assertEquals(72, action.getDelay().getValue(PinValueArea.class).getMin());
                view.setTask(new Task());
                assertEquals(0, view.temporaryEditors());
                assertNull(find(view, action));
                return null;
            });
        } finally {
            ui(() -> {
                activity.setRequestedOrientation(initialRequest);
                return null;
            });
            unmount(view);
        }
    }

    @Test public void boxCopyPasteDeleteUndo() throws Exception {
        Task task = sparse();
        DelayAction a = (DelayAction) task.getActions().get(1), b = (DelayAction) task.getActions().get(2);
        a.setPos(0, 0);
        b.setPos(0, 24);
        CardLayoutView view = mount(task);
        try {
            await(() -> find(view, a) instanceof BlueprintRenderer.Layer first && first.painted
                    && find(view, b) instanceof BlueprintRenderer.Layer second && second.painted);
            var history = new BlueprintUndoManager();
            ui(() -> {
                view.setUndoManager(history);
                touch(view, MotionEvent.ACTION_DOWN, find(view, a).getX() - 12, find(view, a).getY() - 12);
                return null;
            });
            SystemClock.sleep(430);
            ui(() -> {
                float x = find(view, b).getX() + 120, y = find(view, b).getY() + 120;
                touch(view, MotionEvent.ACTION_MOVE, x, y);
                touch(view, MotionEvent.ACTION_UP, x, y);
                assertEquals(2, view.getSelectedActions().size());
                assertTrue(view.getSelectedActions().containsAll(List.of(a, b)));
                var copies = view.getSelectedActionsCopy();
                DelayAction first = (DelayAction) copies.get(0), second = (DelayAction) copies.get(1);
                assertNotEquals(first.getId(), a.getId());
                assertTrue(first.getOutPin().getLinks().containsKey(second.getInPin().getId()));
                int count = task.getActions().size();
                view.pasteActionsAtViewCenter(copies);
                assertEquals(count + 2, task.getActions().size());
                assertEquals(2, view.getSelectedActions().size());
                assertTrue(history.undo());
                assertFalse(history.undo());
                assertEquals(count, task.getActions().size());
                assertTrue(history.redo());
                assertEquals(count + 2, task.getActions().size());
                assertTrue(first.getOutPin().getLinks().containsKey(second.getInPin().getId()));
                assertTrue(second.getInPin().getLinks().containsKey(first.getOutPin().getId()));
                view.removeCards(List.of(view.getActionCard(first), view.getActionCard(second)));
                assertEquals(count, task.getActions().size());
                assertTrue(history.undo());
                assertEquals(count + 2, task.getActions().size());
                assertTrue(first.getOutPin().getLinks().containsKey(second.getInPin().getId()));
                assertTrue(history.redo());
                assertEquals(count, task.getActions().size());
                assertTrue(a.getOutPin().getLinks().containsKey(b.getInPin().getId()));
                return null;
            });
        } finally {
            unmount(view);
        }
    }

    private static android.graphics.PointF slot(CardLayoutView view, Action action, Pin pin) {
        View child = find(view, action);
        if (child instanceof BlueprintRenderer.Layer layer) {
            Box box = layer.stamp.slots().get(action.getPins().indexOf(pin)).hit();
            return new android.graphics.PointF(child.getX() + (box.left() + box.right()) * .5f * view.getScale(),
                    child.getY() + (box.top() + box.bottom()) * .5f * view.getScale());
        }
        var card = (ActionCard) child;
        var box = new android.graphics.RectF();
        card.getPinHitArea(card.getPinView(pin.getId()), box);
        return new android.graphics.PointF(card.getX() + box.centerX(), card.getY() + box.centerY());
    }

    private static Pin named(Action action, int title) {
        for (Pin pin : action.getPins()) if (pin.getTitleId() == title) return pin;
        throw new AssertionError(title);
    }

    @Test public void overlayReconnectAndReject() throws Exception {
        Task task = sparse();
        Action a = ActionInfo.getActionInfo(ActionType.GET_CURRENT_TIME).newInstance();
        Action b = ActionInfo.getActionInfo(ActionType.GET_CURRENT_TIME).newInstance();
        a.setPos(0, 0);
        b.setPos(0, 34);
        a.setExpandType(Action.ExpandType.FULL);
        b.setExpandType(Action.ExpandType.FULL);
        task.addAction(a);
        task.addAction(b);
        Pin input = named(b, R.string.get_time_action_in_timestamp);
        Pin output = named(a, R.string.get_time_action_timestamp);
        Pin other = named(a, R.string.get_time_action_in_timestamp);
        var view = mount(task);
        try {
            await(() -> find(view, a) instanceof BlueprintRenderer.Layer source && source.painted
                    && find(view, b) instanceof BlueprintRenderer.Layer target && target.painted);
            var history = new BlueprintUndoManager();
            ui(() -> {
                view.setUndoManager(history);
                var p = slot(view, b, input);
                var q = slot(view, a, other);
                touch(view, MotionEvent.ACTION_DOWN, p.x, p.y);
                touch(view, MotionEvent.ACTION_MOVE, q.x, q.y);
                assertTrue(find(view, a) instanceof BlueprintRenderer.Layer);
                touch(view, MotionEvent.ACTION_UP, q.x, q.y);
                assertFalse(input.isLinked());
                assertFalse(history.undo());
                p = slot(view, b, input);
                q = slot(view, a, output);
                touch(view, MotionEvent.ACTION_DOWN, p.x, p.y);
                touch(view, MotionEvent.ACTION_MOVE, q.x, q.y);
                touch(view, MotionEvent.ACTION_UP, q.x, q.y);
                assertSame(output, input.getLinkedPin(task));
                assertTrue(history.undo());
                assertFalse(input.isLinked());
                assertFalse(output.isLinked());
                assertFalse(history.undo());
                assertTrue(history.redo());
                assertSame(output, input.getLinkedPin(task));
                return null;
            });
        } finally {
            unmount(view);
        }
    }

    @Test public void toggleAndCancel() throws Exception {
        Task task = sparse();
        Action action = ActionInfo.getActionInfo(ActionType.BOOLEAN_NOT).newInstance();
        action.setExpandType(Action.ExpandType.FULL);
        action.setPos(0, 0);
        task.addAction(action);
        Pin pin = action.getPins().get(0);
        boolean initial = pin.getValue(PinBoolean.class).getValue();
        BlueprintUndoManager history = new BlueprintUndoManager();
        CardLayoutView view = mount(task);
        try {
            await(() -> find(view, action) instanceof BlueprintRenderer.Layer layer && layer.painted);
            ui(() -> {
                view.setEditable(true);
                view.setUndoManager(history);
                var layer = (BlueprintRenderer.Layer) find(view, action);
                Box box = layer.stamp.slots().get(0).spec().value();
                assertTrue(box.width() > 0);
                float x = layer.getX() + (box.left() + box.right()) * .5f * view.getScale();
                float y = layer.getY() + (box.top() + box.bottom()) * .5f * view.getScale();
                touch(view, MotionEvent.ACTION_DOWN, x, y);
                touch(view, MotionEvent.ACTION_CANCEL, x, y);
                assertEquals(initial, pin.getValue(PinBoolean.class).getValue());
                assertFalse(history.undo());
                touch(view, MotionEvent.ACTION_DOWN, x, y);
                touch(view, MotionEvent.ACTION_UP, x, y);
                assertSame(layer, find(view, action));
                assertEquals(0, view.temporaryEditors());
                assertEquals(!initial, pin.getValue(PinBoolean.class).getValue());
                assertTrue(history.undo());
                assertEquals(initial, pin.getValue(PinBoolean.class).getValue());
                assertTrue(history.redo());
                assertEquals(!initial, pin.getValue(PinBoolean.class).getValue());
                return null;
            });
        } finally {
            unmount(view);
        }
    }
    // 原生数字控件实际输入，切换卡片后上一张必须回到绘制树，并验证双栈上限。
    @Test public void inlineEditLifetime() throws Exception {
        Task task = sparse();
        DelayAction first = (DelayAction) task.getActions().get(1), second = (DelayAction) task.getActions().get(2);
        first.setPos(0, 0);
        second.setPos(0, 22);
        first.setExpandType(Action.ExpandType.FULL);
        second.setExpandType(Action.ExpandType.FULL);
        BlueprintUndoManager history = new BlueprintUndoManager();
        CardLayoutView view = mount(task);
        try {
            await(() -> find(view, first) instanceof BlueprintRenderer.Layer a && a.painted
                    && find(view, second) instanceof BlueprintRenderer.Layer b && b.painted);
            ui(() -> {
                view.setEditable(true);
                view.setUndoManager(history);
                ActionCard card = view.getActionCard(first);
                PinView row = card.getPinView(first.getDelay().getId());
                row.beginValueEdit();
                EditText low = row.findViewById(R.id.lowEdit);
                low.setText("77");
                touch(view, MotionEvent.ACTION_CANCEL, 2f, 2f);
                assertEquals(0, first.getDelay().getValue(PinValueArea.class).getMin());
                assertFalse(history.undo());
                return null;
            });
            var samples = new java.util.ArrayList<java.lang.ref.WeakReference<EditText>>();
            for (int i = 0; i < 500; i++) {
                int value = i + 1;
                DelayAction target = (i & 1) == 0 ? second : first;
                ui(() -> {
                    View child = find(view, target);
                    assertNotNull(child);
                    float x = child.getX() + child.getWidth() * view.getScale() * .5f;
                    float y = child.getY() + child.getHeight() * view.getScale() * .5f;
                    touch(view, MotionEvent.ACTION_DOWN, x, y);
                    touch(view, MotionEvent.ACTION_CANCEL, x, y);
                    ActionCard card = view.getActionCard(target);
                    assertEquals(1, view.temporaryEditors());
                    PinView row = card.getPinView(target.getDelay().getId());
                    row.beginValueEdit();
                    EditText low = row.findViewById(R.id.lowEdit);
                    if (value % 25 == 1) samples.add(new java.lang.ref.WeakReference<>(low));
                    low.setText(String.valueOf(value));
                    row.commitValueEdit();
                    assertEquals(value, target.getDelay().getValue(PinValueArea.class).getMin());
                    assertEquals(value, target.getDelay().getValue(PinValueArea.class).getMax());
                    return null;
                });
            }
            // 仅检查已经退场的编辑器。等待短动画结束，避免把输入法当前焦点计为泄漏。
            SystemClock.sleep(500);
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            System.gc();
            SystemClock.sleep(150);
            int live = 0;
            for (var ref : samples) if (ref.get() != null) live++;
            android.util.Log.i("R6Canvas", "已退场的输入控件存活 " + live + "/" + samples.size());
            assertTrue("旧输入控件滞留 " + live, live <= 2);
            ui(() -> {
                for (int i = 0; i < 50; i++) assertTrue(history.undo());
                assertFalse(history.undo());
                for (int i = 0; i < 50; i++) assertTrue(history.redo());
                assertFalse(history.redo());
                assertEquals(500, first.getDelay().getValue(PinValueArea.class).getMin());
                assertEquals(499, second.getDelay().getValue(PinValueArea.class).getMin());
                view.setTask(new Task());
                assertEquals(0, view.temporaryEditors());
                return null;
            });
        } finally {
            unmount(view);
        }
    }
}
