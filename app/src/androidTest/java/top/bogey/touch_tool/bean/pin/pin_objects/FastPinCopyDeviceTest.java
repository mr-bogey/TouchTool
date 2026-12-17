package top.bogey.touch_tool.bean.pin.pin_objects;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.view.ContextThemeWrapper;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.FutureTask;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.*;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.*;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.*;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.CardFactory;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.undo.BlueprintUndoManager;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.GsonUtil;

public class FastPinCopyDeviceTest {
    private final boolean original = PinBase.FAST_PIN_COPY;

    @After public void restore() {
        PinBase.FAST_PIN_COPY = original;
    }

    // 同时检查实际类和 JSON，防止丢失 transient 配置时仅比较值相等。
    private void compare(PinBase value) {
        for (boolean reset : new boolean[]{false, true}) {
            PinBase.FAST_PIN_COPY = false;
            PinBase old = reset ? value.newCopy() : value.copy();
            PinBase.FAST_PIN_COPY = true;
            PinBase copy = reset ? value.newCopy() : value.copy();
            assertNotSame(value, copy);
            assertSame(old.getClass(), copy.getClass());
            assertSame(old.getType(), copy.getType());
            assertSame(old.getSubType(), copy.getSubType());
            assertEquals(GsonUtil.toJson(old), GsonUtil.toJson(copy));
        }
    }

    @Test public void registryContracts() throws Exception {
        Set<String> keys = new HashSet<>();
        int fast = 0;
        for (Field field : PinInfo.class.getDeclaredFields()) {
            if (field.getType() != PinInfo.class) continue;
            field.setAccessible(true);
            PinInfo info = (PinInfo) field.get(null);
            String key = info.getType() + "/" + info.getSubType();
            assertTrue(key, keys.add(key));
            PinBase value = info.getClazz() == PinAdd.class ? new PinAdd(new Pin(new PinString(), 0))
                    : info.getClazz() == PinMultiSelect.class ? new PinMultiSelect(new PinString()) : info.newInstance();
            assertNotNull(key, value);
            assertSame(key, info.getClazz(), value.getClass());
            assertSame(key, info, PinInfo.getPinInfo(value));
            if (FastPinCopy.tryCopy(value) != null) fast++;
            try {
                compare(value);
            } catch (Exception | AssertionError e) {
                throw new AssertionError(key, e);
            }
        }
        assertEquals(42, keys.size());
        assertEquals(9, fast);
    }

    @Test public void rectangleCopiesStoredCoordinates() {
        for (Rect rect : new Rect[]{null, new Rect(), new Rect(-123, 76, 334, 987), new Rect(22, 33, -1, 4)}) {
            PinArea area = new PinArea(rect);
            area.setAnchor(EAnchor.BOTTOM_RIGHT);
            area.setScreen(731);
            compare(area);
            PinArea copy = (PinArea) area.copy();
            assertEquals(731, copy.getScreen());
            assertSame(EAnchor.BOTTOM_RIGHT, copy.getAnchor());
            String stored = GsonUtil.toJson(copy);
            if (rect != null) rect.offset(500, 500);
            assertEquals(stored, GsonUtil.toJson(copy));
            area.setAnchor(null);
            compare(area);
        }
    }

    private static class Reader extends DelayAction {
        // 走正式动作返回路径，区分集合返回引用和主动复制。
        PinObject read(PinObject value) { return returnValue(value); }
    }

    @Test public void resourceAndCollectionContracts() {
        Reader action = new Reader();
        PinInteger item = new PinInteger(11);
        PinList list = new PinList(new PinInteger());
        list.add(item);
        PinMap map = new PinMap(new PinString(), new PinInteger());
        PinString key = new PinString("k");
        map.put(key, item);
        assertSame(list, action.read(list));
        assertSame(map, action.read(map));
        assertNotSame(item, action.read(item));
        PinList snapshot = list.copy();
        PinMap dict = map.copy();
        item.setValue(42);
        assertSame(list.get(0), map.get(key));
        assertEquals(11, ((PinInteger) snapshot.get(0)).intValue());
        assertEquals(11, ((PinInteger) dict.get(key)).intValue());
        PinMultiSelectDropdown options = new PinMultiSelectDropdown();
        options.addSelectObject(new PinMultiSelect.MultiSelectObject("a", "b", "c"));
        options.add(new PinString("c"));
        assertEquals(options.getSelectObjects(), options.copy().getSelectObjects());
        Bitmap image = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
        try {
            PinImage source = new PinImage();
            source.setImage(image);
            assertSame(image, ((PinImage) source.copy()).getImage());
            assertFalse(image.isRecycled());
        } finally {
            image.recycle();
        }
    }

    @Test public void editCopyUndoRedo() throws Exception {
        var inst = InstrumentationRegistry.getInstrumentation();
        FutureTask<Void> work = new FutureTask<>(() -> {
            Context context = new ContextThemeWrapper(inst.getTargetContext(), R.style.Theme_TouchTool_DayNight);
            Task task = new Task();
            DelayAction action = new DelayAction();
            action.setPos(3, 5);
            task.addAction(action);
            Pin pin = action.getDelay();
            pin.setValue(new PinValueArea(3, 4));
            CardLayoutView layout = new CardLayoutView(context, null);
            BlueprintUndoManager history = new BlueprintUndoManager();
            layout.setUndoManager(history);
            try {
                layout.setTask(task);
                var card = new CardFactory().create(context, task, action);
                layout.addView(card);
                PinView editor = card.getPinView(pin.getId());
                editor.beginValueEdit();
                pin.getValue().sync(new PinValueArea(7, 9));
                editor.commitValueEdit();
                DelayAction clone = (DelayAction) action.newCopy();
                assertNotEquals(action.getId(), clone.getId());
                assertNotEquals(pin.getId(), clone.getDelay().getId());
                assertEquals(clone.getId(), clone.getDelay().getOwnerId());
                assertTrue(history.undo());
                assertEquals(new PinValueArea(3, 4), pin.getValue());
                assertEquals(new PinValueArea(7, 9), clone.getDelay().getValue());
                assertTrue(history.redo());
                assertEquals(new PinValueArea(7, 9), pin.getValue());
                assertNotSame(clone.getDelay().getValue(), pin.getValue());
            } finally {
                layout.releaseAllCards();
                layout.removeAllViews();
            }
            return null;
        });
        inst.runOnMainSync(work);
        work.get();
    }
}
