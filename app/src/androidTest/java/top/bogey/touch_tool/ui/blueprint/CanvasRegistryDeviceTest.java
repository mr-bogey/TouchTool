package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.*;
import static top.bogey.touch_tool.ui.blueprint.CanvasDeviceTest.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;

import org.junit.Test;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.variable.GetOrSetVariableAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinAdd;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.ui.blueprint.pin.PinLeftView;

/** 每种注册类型实际创建与绘制。检查正常和懒建路径，不触发外部选择器或运行真实动作。 */
public class CanvasRegistryDeviceTest {
    private final CardFactory cards = new CardFactory();

    // 变量卡与变量选择器使用相同的作用域绑定，不存在空构造器。
    private Action create(ActionInfo info, ActionType type, Task task) {
        if (type != ActionType.GET_VARIABLE && type != ActionType.SET_VARIABLE
                && type != ActionType.GET_OR_SET_VARIABLE) return info.newInstance();
        Variable variable = new Variable(new PinString("示例"));
        variable.setTitle("范围内的变量");
        task.addVariable(variable);
        return switch (type) {
            case GET_VARIABLE -> new GetVariableAction(variable);
            case SET_VARIABLE -> new SetVariableAction(variable);
            default -> new GetOrSetVariableAction(variable);
        };
    }

    // 原生控件临时入窗后按实测边界绘制，必须产生实际内容。
    private static void paint(View child) {
        var host = (ViewGroup) MainApplication.getInstance().getActivity().getWindow().getDecorView();
        var overlay = host.getOverlay();
        overlay.add(child);
        Bitmap result = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
        try {
            child.measure(0, 0);
            child.layout(0, 0, child.getMeasuredWidth(), child.getMeasuredHeight());
            assertTrue(child.getWidth() > 0 && child.getHeight() > 0);
            child.getViewTreeObserver().dispatchOnPreDraw();
            Canvas canvas = new Canvas(result);
            canvas.scale(192f / child.getWidth(), 192f / child.getHeight());
            child.draw(canvas);
            int[] pixels = new int[192 * 192];
            result.getPixels(pixels, 0, 192, 0, 0, 192, 192);
            for (int pixel : pixels) if ((pixel >>> 24) != 0) return;
            fail("绘制后像素全部透明");
        } finally {
            result.recycle();
            overlay.remove(child);
            assertFalse(child.isAttachedToWindow());
        }
    }

    @Test public void renderRegisteredEditors() throws Exception {
        Context c = Bench.foreground(false);
        var failures = new ArrayList<String>();
        int count = 0;
        for (ActionType type : ActionType.values()) {
            ActionInfo info = ActionInfo.getActionInfo(type);
            if (info == null) continue;
            count++;
            ui(() -> {
                try {
                    Task task = new Task();
                    Action action = create(info, type, task);
                    assertEquals(type, action.getType());
                    action.setExpandType(Action.ExpandType.FULL);
                    action.setPos(0, 0);
                    task.addAction(action);
                    var card = cards.create(c, task, action, true);
                    assertSame(info.getCardClass(), card.getClass());
                    assertSame(action, card.getAction());
                    card.updateCardPos(0, 0);
                    card.ensureWidgets();
                    paint(card);
                } catch (Exception | AssertionError e) {
                    failures.add(type + "/" + e + "/" + e.getStackTrace()[0]);
                }
                return null;
            });
        }
        assertEquals(242, count);
        assertTrue(failures.toString(), failures.isEmpty());
    }

    private static PinBase value(PinInfo info) {
        if (info.getClazz() == PinAdd.class) return new PinAdd(new Pin(new PinString()));
        if (info.getClazz() == PinMultiSelect.class) return new PinMultiSelect(new PinString());
        if (info.getClazz() == PinSingleSelect.class) return new PinSingleSelect(List.of("甲", "乙"));
        return info.newInstance();
    }

    @Test public void renderRegisteredPinRows() throws Exception {
        Context c = Bench.foreground(false);
        var failures = new ArrayList<String>();
        int count = 0;
        for (var field : PinInfo.class.getDeclaredFields()) {
            if (field.getType() != PinInfo.class || !Modifier.isStatic(field.getModifiers())) continue;
            field.setAccessible(true);
            var info = (PinInfo) field.get(null);
            count++;
            ui(() -> {
                try {
                    Task task = new Task();
                    Action action = new DelayAction();
                    action.setPos(0, 0);
                    task.addAction(action);
                    var card = cards.create(c, task, action);
                    PinBase value = value(info);
                    assertSame(info, PinInfo.getPinInfo(value));
                    Pin pin = new Pin(value, R.string.pin_string);
                    var row = new PinLeftView(c, card, pin);
                    paint(row);
                    assertTrue(info.getSlot().isInstance(row.getSlotBox().getChildAt(0)));
                    ViewGroup box = row.getWidgetBox();
                    assertEquals(info.getWidget() == null ? 0 : 1, box.getChildCount());
                    if (info.getWidget() != null) assertTrue(info.getWidget().isInstance(box.getChildAt(0)));
                    pin.removeListener(row);
                } catch (Exception | AssertionError e) {
                    failures.add(info + "/" + e + "/" + e.getStackTrace()[0]);
                }
                return null;
            });
        }
        assertEquals(42, count);
        assertTrue(failures.toString(), failures.isEmpty());
    }
}
