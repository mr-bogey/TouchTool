package top.bogey.touch_tool.ui;

import static org.junit.Assert.*;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CheckedTextView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinApplications;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinNodeFilterList;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.ui.blueprint.code.TaskCodeActionPicker;
import top.bogey.touch_tool.ui.blueprint.picker.ImagePickerPreview;
import top.bogey.touch_tool.ui.blueprint.selecter.multi_select.NodeFilterListDialog;
import top.bogey.touch_tool.ui.blueprint.selecter.select_app.SelectAppDialog;
import top.bogey.touch_tool.ui.custom.ChoiceMenu;
import top.bogey.touch_tool.ui.display.ScreenActivity;

// 在实际弹窗中校验选择回调，所有针脚均为临时对象。
@RunWith(AndroidJUnit4.class)
public class ChoiceUiDeviceTest {
    private UiAutomation automation;

    @Before public void connect() {
        automation = InstrumentationRegistry.getInstrumentation()
                .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        AccessibilityServiceInfo info = automation.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        automation.setServiceInfo(info);
    }

    // 查找弹层内的文字，等候布局、过滤和窗口动画完成。
    private AccessibilityNodeInfo find(String label) {
        long until = SystemClock.uptimeMillis() + 5000;
        do {
            // 可编辑下拉框的输入焦点仍在主对话框，选项属于另一个窗口。
            for (var window : automation.getWindows()) {
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null || root.getPackageName() == null || !InstrumentationRegistry.getInstrumentation().getTargetContext()
                        .getPackageName().contentEquals(root.getPackageName())) continue;
                for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(label)) {
                    if (label.contentEquals(node.getText() == null ? "" : node.getText())) return node;
                }
            }
            SystemClock.sleep(75);
        } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError("未找到 " + label);
    }

    // 点击实际接收事件的列表项或卡片。
    private void click(String text) {
        AccessibilityNodeInfo node = find(text);
        while (node != null && !node.isClickable()) node = node.getParent();
        assertNotNull(text, node);
        assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK));
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }

    // 仅显式要求生成文档截图时写文件。
    private void screenshot(String name) throws Exception {
        if (!"1".equals(InstrumentationRegistry.getArguments().getString("choiceShots"))) return;
        SystemClock.sleep(650);
        Bitmap image = automation.takeScreenshot();
        File dir = InstrumentationRegistry.getInstrumentation().getTargetContext().getExternalFilesDir(null);
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            image.compress(Bitmap.CompressFormat.PNG, 100, out);
        } finally {
            image.recycle();
        }
    }

    @Test public void appMultiSelectSurvivesSearchAndSystemToggle() {
        TaskInfoSummary.getInstance().resetApps();
        try (var scenario = ActivityScenario.launch(ScreenActivity.class)) {
            PinApplications apps = new PinApplications(PinSubType.MULTI_APP);
            AtomicReference<SelectAppDialog> dialog = new AtomicReference<>();
            AtomicInteger count = new AtomicInteger();
            scenario.onActivity(activity -> {
                SelectAppDialog sheet = new SelectAppDialog(activity, apps, result -> count.incrementAndGet());
                dialog.set(sheet);
                sheet.show();
                MaterialSwitch toggle = sheet.findViewById(R.id.includeSystem);
                assertFalse(toggle.isChecked());
                toggle.setChecked(true);
            });
            String common = dialog.get().getContext().getString(R.string.common_name);
            click(common);
            scenario.onActivity(activity -> {
                assertEquals(1, apps.size());
                EditText search = dialog.get().findViewById(R.id.searchEdit);
                search.setText("nonexistent.touchtool.app.package");
                assertEquals(View.VISIBLE, dialog.get().findViewById(R.id.empty).getVisibility());
                search.setText("");
                ((MaterialSwitch) dialog.get().findViewById(R.id.includeSystem)).setChecked(false);
            });
            click(common);
            assertEquals(2, count.get());
            assertTrue(apps.isEmpty());
            scenario.onActivity(activity -> dialog.get().dismiss());
        }
    }

    @Test public void nodeTypePopupKeepsConditionIndex() throws Exception {
        try (var scenario = ActivityScenario.launch(ScreenActivity.class)) {
            AtomicReference<NodeFilterListDialog> view = new AtomicReference<>();
            scenario.onActivity(activity -> {
                NodeFilterListDialog rows = new NodeFilterListDialog(activity, new PinNodeFilterList());
                view.set(rows);
                new MaterialAlertDialogBuilder(activity).setTitle(R.string.pin_node_filter_list)
                        .setView(rows).setPositiveButton(R.string.enter, null)
                        .setNegativeButton(R.string.cancel, null).show();
                rows.findViewById(R.id.addButton).performClick();
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> ((MaterialAutoCompleteTextView)
                    view.get().findViewById(R.id.typeEdit)).showDropDown());
            String label = view.get().getResources().getStringArray(R.array.node_filter_condition_types)[1];
            find(label);
            screenshot("ui-node-menu");
            click(label);
            scenario.onActivity(activity -> {
                assertEquals(label, ((TextView) view.get().findViewById(R.id.typeEdit)).getText().toString());
                assertEquals(1, view.get().getConditionList().size());
            });
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
        }
    }

    @Test public void imageModeUsesOriginalOrder() {
        try (var scenario = ActivityScenario.launch(ScreenActivity.class)) {
            AtomicReference<ImagePickerPreview> view = new AtomicReference<>();
            scenario.onActivity(activity -> {
                ImagePickerPreview picker = new ImagePickerPreview(activity, ignored -> {}, null, null);
                view.set(picker);
                new MaterialAlertDialogBuilder(activity).setView(picker).show();
                picker.findViewById(R.id.switchButton).performClick();
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> view.get().findViewById(R.id.spinner).performClick());
            String[] modes = view.get().getResources().getStringArray(R.array.vision_modes);
            click(modes[1]);
            scenario.onActivity(activity -> {
                TextView button = view.get().findViewById(R.id.spinner);
                assertEquals(modes[1], button.getText().toString());
                button.performClick();
            });
            assertTrue(find(modes[1]).isChecked());
            click(modes[0]);
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
        }
    }

    @Test public void typedModelKeepsCustomValueAndResetsRecycledRows() {
        try (var scenario = ActivityScenario.launch(ScreenActivity.class)) {
            scenario.onActivity(activity -> {
                MaterialAutoCompleteTextView field = new MaterialAutoCompleteTextView(activity);
                var adapter = ChoiceMenu.attach(field,
                        java.util.Arrays.asList("model-1", "model-2"));
                field.setText("model-1", false);
                FrameLayout parent = new FrameLayout(activity);
                CheckedTextView first = (CheckedTextView) adapter.getView(0, null, parent);
                assertTrue(first.isChecked());
                field.setText("custom-id", false);
                assertFalse(((CheckedTextView) adapter.getView(1, first, parent)).isChecked());
                assertEquals("custom-id", field.getText().toString());
            });
        }
    }

    @Test public void taskCodePickerUsesThemedIcons() throws Exception {
        try (var scenario = ActivityScenario.launch(ScreenActivity.class)) {
            scenario.onActivity(activity -> {
                var row = top.bogey.touch_tool.databinding.ItemTaskCodeActionBinding.inflate(activity.getLayoutInflater());
                assertNotNull(row.actionIcon.getImageTintList());
                TaskCodeActionPicker.show(activity, type -> {});
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            screenshot("ui-actions-dark");
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
        }
    }
}
