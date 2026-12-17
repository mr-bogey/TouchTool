package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inspector.WindowInspector;
import android.widget.EditText;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.node.FindNodeAction;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinNodeFilterList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.pin_widget.PinWidgetNodeFilterList;
import top.bogey.touch_tool.ui.blueprint.undo.PinValueCommand;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.tree.NodeFilter;
import top.bogey.touch_tool.utils.tree.NodeFilters;

@RunWith(AndroidJUnit4.class)
public class NodeFilterPinDeviceTest {
    // 按标题资源定位，避免测试依赖其他针脚的数量。
    private static Pin find(FindNodeAction action, int title) {
        return action.getPins().stream().filter(pin -> pin.getTitleId() == title).findFirst().orElseThrow();
    }

    // 用旧的普通列表存档模拟升级，验证原针脚身份、连线和条件仍可恢复。
    @Test
    public void restoresLegacyListOnlyAtFilterPin() {
        FindNodeAction action = new FindNodeAction();
        Pin original = find(action, R.string.find_node_filter_list);
        PinList old = new PinList(new PinMap(new PinString(), new PinString()));
        old.add(new PinMap(new PinString("text"), new PinString("确定")));
        original.setValue(old);
        original.getLinks().put("pin", "action");
        FindNodeAction loaded = (FindNodeAction) GsonUtil.copy(action, Action.class);
        Pin restored = find(loaded, R.string.find_node_filter_list);
        assertEquals(original.getId(), restored.getId());
        assertEquals(original.getLinks(), restored.getLinks());
        assertEquals(action.getPins().size(), loaded.getPins().size());
        PinNodeFilterList conditions = restored.getValue(PinNodeFilterList.class);
        assertEquals("确定", ((PinMap) conditions.get(0)).get(new PinString("text")).toString());
    }

    // 实际点击卡片编辑按钮，验证确认、取消、撤销、重做与重载后的过滤结果。
    @Test
    @SdkSuppress(minSdkVersion = 29)
    public void editAndReloadConditions() throws IOException {
        Instrumentation ins = InstrumentationRegistry.getInstrumentation();
        MainActivity activity = openActivity(ins);
        Task task = new Task();
        FindNodeAction action = new FindNodeAction();
        task.addAction(action);
        find(action, R.string.find_node_action_type).getValue(PinSingleSelect.class).setIndex(FindNodeAction.TYPE_COMBO);
        action.setExpandType(Action.ExpandType.FULL);
        Pin pin = find(action, R.string.find_node_filter_list);
        PinNodeFilterList value = pin.getValue();
        value.add(PinNodeFilterList.condition("enabled", ""));
        PinNodeFilterList before = value.copy();
        ins.runOnMainSync(() -> {
            ActionCard card = new CardFactory().create(activity, task, action);
            PinView view = card.getPinView(pin.getId());
            assertEquals(View.VISIBLE, view.getVisibility());
            assertTrue(view.getWidgetBox().getChildAt(0) instanceof PinWidgetNodeFilterList);
            view.findViewById(R.id.pickButton).performClick();
        });
        ins.waitForIdleSync();
        ins.runOnMainSync(() -> {
            View dialog = dialogRoot();
            dialog.findViewById(R.id.addButton).performClick();
            ViewGroup rows = dialog.findViewById(R.id.rowsBox);
            assertFalse(rows.getChildAt(0).findViewById(R.id.paramEdit).isEnabled());
            EditText param = rows.getChildAt(1).findViewById(R.id.paramEdit);
            param.setText("确定");
            dialog.findViewById(android.R.id.button1).performClick();
        });
        ins.waitForIdleSync();
        ins.runOnMainSync(() -> {
            assertEquals(2, value.size());
            PinValueCommand edit = new PinValueCommand(task, pin, before, value);
            edit.undo();
            assertEquals(1, pin.getValue(PinNodeFilterList.class).size());
            edit.redo();
            assertEquals(2, pin.getValue(PinNodeFilterList.class).size());
            ActionCard card = new CardFactory().create(activity, task, action);
            card.getPinView(pin.getId()).findViewById(R.id.pickButton).performClick();
        });
        ins.waitForIdleSync();
        SystemClock.sleep(400);
        ins.runOnMainSync(() -> {
            View dialog = dialogRoot();
            ViewGroup rows = dialog.findViewById(R.id.rowsBox);
            assertEquals(2, rows.getChildCount());
            TextView param = rows.getChildAt(1).findViewById(R.id.paramEdit);
            assertEquals("确定", param.getText().toString());
            if ("true".equals(InstrumentationRegistry.getArguments().getString("filterDocs"))) {
                saveDialog(dialog);
            }
            rows.getChildAt(1).findViewById(R.id.deleteButton).performClick();
            dialog.findViewById(android.R.id.button2).performClick();
        });
        ins.waitForIdleSync();
        FindNodeAction loaded = (FindNodeAction) GsonUtil.copy(action, Action.class);
        PinNodeFilterList saved = find(loaded, R.string.find_node_filter_list).getValue(PinNodeFilterList.class);
        assertEquals(2, saved.size());
        NodeFilter filter = NodeFilters.fromList(saved);
        assertNotNull(filter);
        NodeInfo node = new NodeInfo(AccessibilityNodeInfo.obtain());
        node.text = "确定";
        node.enabled = true;
        assertTrue(filter.accept(node, 0));
        node.enabled = false;
        assertFalse(filter.accept(node, 0));
        node.enabled = true;
        node.text = "取消";
        assertFalse(filter.accept(node, 0));
    }

    // 由 shell 前台启动，兼容限制后台拉起界面的系统。
    private static MainActivity openActivity(Instrumentation ins) throws IOException {
        UiAutomation automation = ins.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        String component = ins.getTargetContext().getPackageName() + "/" + MainActivity.class.getName();
        try (ParcelFileDescriptor.AutoCloseInputStream result = new ParcelFileDescriptor.AutoCloseInputStream(
                automation.executeShellCommand("am start -W -n " + component))) {
            result.readAllBytes();
        }
        ins.waitForIdleSync();
        MainActivity activity = MainApplication.getInstance().getActivity();
        assertNotNull(activity);
        return activity;
    }

    // 仅匹配本进程中的条件编辑弹窗。
    private static View dialogRoot() {
        return WindowInspector.getGlobalWindowViews().stream()
                .filter(v -> v.findViewById(R.id.rowsBox) != null).findFirst().orElseThrow();
    }

    // 只导出示例弹窗，避免截图带入真实任务和通知栏。
    private static void saveDialog(View view) {
        Bitmap image = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        canvas.drawColor(0xFFF2F2F2);
        view.draw(canvas);
        File file = new File(view.getContext().getExternalFilesDir(null), "dialog-node-filter.png");
        try (FileOutputStream stream = new FileOutputStream(file)) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, stream));
        } catch (IOException e) {
            throw new AssertionError(e);
        } finally {
            image.recycle();
        }
    }
}
