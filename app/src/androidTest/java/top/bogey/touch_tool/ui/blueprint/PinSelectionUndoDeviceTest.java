package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.*;

import android.view.ContextThemeWrapper;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.util.List;
import java.util.concurrent.FutureTask;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelectDropdown;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.NormalActionCard;
import top.bogey.touch_tool.ui.blueprint.undo.BlueprintUndoManager;
import top.bogey.touch_tool.ui.blueprint.undo.PinValueCommand;

/** 多选值的精确类型、选项和选择状态在历史与控件重建后保持一致。 */
public class PinSelectionUndoDeviceTest {
    @Test public void regularAndDropdownKeepSelection() throws Exception {
        var inst = InstrumentationRegistry.getInstrumentation();
        FutureTask<Void> check = new FutureTask<>(() -> {
            var context = new ContextThemeWrapper(inst.getTargetContext(), R.style.Theme_TouchTool_DayNight);
            var option = new PinMultiSelect.MultiSelectObject("甲", "提示", "A");
            for (PinMultiSelect input : List.of(new PinMultiSelect(new PinString()), new PinMultiSelectDropdown())) {
                input.addSelectObject(option);
                var changed = input.copy();
                changed.add(new PinString("A"));
                assertEquals(input.getClass(), changed.getClass());
                assertTrue(input.isEmpty());
                assertNotSame(input.getSelectObjects(), changed.getSelectObjects());
                Task task = new Task();
                var action = new DelayAction();
                action.setPos(0, 0);
                action.setExpandType(Action.ExpandType.FULL);
                Pin pin = new Pin(changed, R.string.pin_multi_select);
                action.addPin(pin);
                task.addAction(action);
                var history = new BlueprintUndoManager();
                history.record(new PinValueCommand(task, pin, input, changed));
                input.resetSelectObjects();
                changed.resetSelectObjects();
                ((PinString) changed.get(0)).setValue("B");
                assertTrue(history.undo());
                assertEquals(input.getClass(), pin.getValue().getClass());
                assertEquals(List.of(option), ((PinMultiSelect) pin.getValue()).getSelectObjects());
                assertTrue(((PinMultiSelect) pin.getValue()).isEmpty());
                assertTrue(history.redo());
                assertEquals(input.getClass(), pin.getValue().getClass());
                PinMultiSelect restored = (PinMultiSelect) pin.getValue();
                assertEquals(List.of(option), restored.getSelectObjects());
                assertEquals("A", ((PinString) restored.get(0)).getValue());
                var row = new NormalActionCard(context, task, action).getPinView(pin.getId());
                assertTrue(PinInfo.getPinInfo(restored).getWidget().isInstance(row.getWidgetBox().getChildAt(0)));
            }
            return null;
        });
        inst.runOnMainSync(check);
        check.get();
    }
}
