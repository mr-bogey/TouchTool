package top.bogey.touch_tool.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.content.res.Configuration;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.button.MaterialButton;
import com.google.gson.JsonObject;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.ui.blueprint.picker.AreaPicker;
import top.bogey.touch_tool.utils.ThemeUtil;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.save.SavedCardGroup;
import top.bogey.touch_tool.bean.save.SavedGroupSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.ViewBlueprintBinding;
import top.bogey.touch_tool.service.TaskerPluginReceiver;
import top.bogey.touch_tool.ui.blueprint.code.TaskCodeDialog;
import top.bogey.touch_tool.ui.blueprint.code.TaskCodeActionPicker;
import top.bogey.touch_tool.ui.blueprint.selecter.select_edit_text.SelectEditTextDialog;
import top.bogey.touch_tool.ui.blueprint.selecter.select_script.ScriptEditDialog;
import top.bogey.touch_tool.ui.display.ScreenActivity;
import top.bogey.touch_tool.bean.save.model.OcrModel;
import top.bogey.touch_tool.ui.tool.model_manager.ModelManagerAdapter;
import top.bogey.touch_tool.ui.shortcut.TaskerPluginEditActivity;
import top.bogey.touch_tool.ui.shortcut.TaskPickerDialog;

// 通过真实窗口操作编辑器，只对测试新建的任务写入临时数据。
@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 29)
public class EditorUiDeviceTest {
    // 在实际页面上请求横屏，避免启动器固定竖屏干扰方向检查。
    private ActivityScenario<ScreenActivity> openPage() {
        var page = ActivityScenario.launch(ScreenActivity.class);
        if (!"1".equals(InstrumentationRegistry.getArguments().getString("editorLand"))) return page;
        page.onActivity(a -> a.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
        long deadline = SystemClock.uptimeMillis() + 5000;
        var orientation = new AtomicInteger();
        do {
            SystemClock.sleep(150);
            page.onActivity(a -> orientation.set(a.getResources().getConfiguration().orientation));
            if (orientation.get() == Configuration.ORIENTATION_LANDSCAPE) return page;
        } while (SystemClock.uptimeMillis() < deadline);
        page.close();
        throw new AssertionError("页面没有切换至横屏");
    }

    // 在主线程查找当前可见的弹窗控件。
    private static View visible(int id) {
        for (View root : WindowInspector.getGlobalWindowViews()) {
            View found = root.findViewById(id);
            if (found != null && found.isShown()) return found;
        }
        throw new AssertionError("找不到控件 " + id);
    }

    // 生成文档时显式开启截图，普通回归不落盘。
    private void capture(String name) throws Exception {
        if (!"1".equals(InstrumentationRegistry.getArguments().getString("editorShots"))) return;
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        instrumentation.waitForIdleSync();
        SystemClock.sleep(750);
        Bitmap bitmap = automation.takeScreenshot();
        var dir = instrumentation.getTargetContext().getExternalFilesDir(null);
        try (var out = new FileOutputStream(new File(dir, name + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        } finally {
            bitmap.recycle();
        }
    }

    // 试运行成功后才点保存，关闭按钮不能回写草稿。
    @Test public void scriptRunsAndSavesOnlyOnConfirmation() throws Exception {
        String script = "const values = [3, 5, 8];\napi.log(values.join(\", \"));\nreturn values.reduce((a, b) => a + b, 0);";
        var saved = new AtomicReference<String>();
        try (var scenario = openPage()) {
            scenario.onActivity(a -> new ScriptEditDialog(a, script, saved::set).show());
            scenario.onActivity(a -> visible(R.id.scriptTest).performClick());
            long until = SystemClock.uptimeMillis() + 7000;
            var output = new AtomicReference<>("");
            do {
                SystemClock.sleep(100);
                scenario.onActivity(a -> output.set(((TextView) visible(R.id.scriptResult)).getText().toString()));
            } while (output.get().isEmpty() && SystemClock.uptimeMillis() < until);
            assertTrue(output.get(), output.get().contains("16"));
            assertNull(saved.get());
            capture("dialog-script-edit");
            scenario.onActivity(a -> visible(R.id.scriptSave).performClick());
            assertEquals(script, saved.get());
            scenario.onActivity(a -> new ScriptEditDialog(a, "", saved::set).show());
            scenario.onActivity(a -> {
                visible(R.id.scriptSample).performClick();
                assertTrue(((TextView) visible(R.id.scriptEdit)).length() > 0);
                visible(R.id.scriptClose).performClick();
            });
            assertEquals(script, saved.get());
        }
    }

    // 搜索切换空态不会关闭弹窗，选择列表项后只回调一次。
    @Test public void actionListSearchAndPick() throws Exception {
        var calls = new AtomicInteger();
        try (var scenario = openPage()) {
            scenario.onActivity(a -> TaskCodeActionPicker.show(a, type -> calls.incrementAndGet()));
            scenario.onActivity(a -> {
                var search = (TextView) visible(R.id.actionSearch);
                search.setText("no-action-matches-0x432");
                assertNotNull(visible(R.id.actionEmpty));
                search.setText("");
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            capture("ui-actions-dark");
            scenario.onActivity(a -> {
                var list = (RecyclerView) visible(R.id.actionList);
                assertTrue(list.getHeight() > 0);
                list.getChildAt(0).performClick();
            });
            assertEquals(1, calls.get());
        }
    }

    // 表达式整行插入函数名，不插入说明，光标留在括号内。
    @Test public void formulaInsertionAtCursor() throws Exception {
        try (var scenario = openPage()) {
            var sheet = new AtomicReference<SelectEditTextDialog>();
            var value = new AtomicReference<String>();
            scenario.onActivity(a -> {
                var source = new TextInputEditText(a);
                source.setText("2+");
                var dialog = new SelectEditTextDialog(a, source, value::set,
                        a.getResources().getStringArray(R.array.math_expression_functions));
                sheet.set(dialog);
                dialog.show();
            });
            scenario.onActivity(a -> {
                TextInputEditText edit = sheet.get().findViewById(R.id.editText);
                edit.setSelection(2);
                ViewGroup rows = sheet.get().findViewById(R.id.helpList);
                rows.getChildAt(0).performClick();
                assertEquals("2+abs()", value.get());
                assertEquals(6, edit.getSelectionStart());
            });
            if ("1".equals(InstrumentationRegistry.getArguments().getString("editorShots"))) {
                SystemClock.sleep(500);
                scenario.onActivity(a -> {
                    var edit = sheet.get().findViewById(R.id.editText);
                    a.getSystemService(android.view.inputmethod.InputMethodManager.class)
                            .hideSoftInputFromWindow(edit.getWindowToken(), 0);
                });
            }
            capture("formula-functions");
            scenario.onActivity(a -> sheet.get().dismiss());
        }
    }

    // 任务代码编辑器退出时不提交文本。
    @Test public void codeCloseDiscardsChanges() throws Exception {
        try (var scenario = openPage()) {
            Task task = new Task();
            task.setTitle("每日提醒");
            task.addAction(new ManualStartAction());
            scenario.onActivity(a -> TaskCodeDialog.show(a, task, () -> fail("关闭不应提交")));
            capture("theme-expressive-task-code");
            scenario.onActivity(a -> {
                TextView edit = (TextView) visible(R.id.codeEdit);
                assertTrue(edit.getText().toString().contains(task.getTitle()));
                edit.setText("{}");
                visible(R.id.codeClose).performClick();
            });
            assertEquals("每日提醒", task.getTitle());
        }
    }

    // 回传真实任务 ID、摘要与 Locale 接收组件，退出后移除本次测试任务。
    @Test public void pluginResultContract() throws Exception {
        Task task = new Task();
        task.setTitle("每日提醒");
        task.addAction(new ManualStartAction());
        task.save();
        try (var scenario = ActivityScenario.launchActivityForResult(TaskerPluginEditActivity.class)) {
            List<Task> tasks = TaskPickerDialog.selectableTasks();
            int index = tasks.stream().map(Task::getId).collect(java.util.stream.Collectors.toList()).indexOf(task.getId());
            assertTrue(index >= 0);
            scenario.onActivity(a -> ((RecyclerView) a.findViewById(R.id.tasks)).scrollToPosition(index));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            capture("tasker-selection");
            scenario.onActivity(a -> {
                RecyclerView list = a.findViewById(R.id.tasks);
                var holder = list.findViewHolderForAdapterPosition(index);
                assertNotNull(holder);
                assertEquals(task.getTitle(), ((TextView) holder.itemView.findViewById(R.id.title)).getText().toString());
                holder.itemView.performClick();
            });
            // 等插件自行结束，避免测试框架再次发起 finish。
            long until = SystemClock.uptimeMillis() + 3000;
            while (scenario.getState() != androidx.lifecycle.Lifecycle.State.DESTROYED
                    && SystemClock.uptimeMillis() < until) SystemClock.sleep(50);
            var result = scenario.getResult();
            assertEquals(Activity.RESULT_OK, result.getResultCode());
            var data = result.getResultData();
            assertEquals(TaskerPluginReceiver.class.getName(), data.getComponent().getClassName());
            assertEquals(task.getId(), data.getBundleExtra(TaskerPluginReceiver.EXTRA_BUNDLE)
                    .getString(TaskerPluginReceiver.KEY_TASK_ID));
            assertEquals(task.getTitle(), data.getStringExtra(TaskerPluginReceiver.EXTRA_STRING_BLURB));
        } finally {
            TaskSaver.getInstance().removeTask(task.getId());
        }
    }

    // 使用已有无障碍服务验证选区回传，不改变权限。
    @Test public void areaPickerPreservesBounds() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("visionOverlay")));
        var app = MainApplication.getInstance();
        var ins = InstrumentationRegistry.getInstrumentation();
        var automation = ins.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        assertNotNull(automation);
        var actual = new AtomicReference<Rect>();
        var picker = new AtomicReference<AreaPicker>();
        try (var scenario = openPage()) {
            long until = SystemClock.uptimeMillis() + 7000;
            while (app.getService() == null && SystemClock.uptimeMillis() < until) SystemClock.sleep(75);
            assertNotNull(app.getService());
            Rect bounds = new Rect(180, 160, 610, 320);
            scenario.onActivity(a -> {
                var view = new AreaPicker(ThemeUtil.wrap(app.getService()), actual::set, new Rect(bounds));
                picker.set(view);
                view.show();
            });
            try {
                SystemClock.sleep(1200);
                capture("area-picker-zones");
                ins.runOnMainSync(() -> {
                    assertTrue(picker.get().isShown());
                    picker.get().findViewById(R.id.saveButton).performClick();
                });
                assertEquals(bounds, actual.get());
            } finally {
                ins.runOnMainSync(() -> {
                    if (picker.get().isAttachedToWindow()) picker.get().dismiss();
                });
            }
        }
    }

    // 在未入库的模型行上只点一次删除，确认按钮超时恢复常态。
    @Test public void modelDeleteResetsWithoutConfirmation() throws Exception {
        try (var scenario = openPage()) {
            var button = new AtomicReference<MaterialButton>();
            scenario.onActivity(a -> {
                var host = new android.widget.FrameLayout(a);
                a.setContentView(host);
                var row = new ModelManagerAdapter().onCreateViewHolder(host, 0);
                var model = new JsonObject();
                model.addProperty("type", "OCR");
                model.addProperty("name", "中文文字识别");
                model.addProperty("description", "识别图片中的中文和数字");
                row.refresh(new OcrModel(model));
                host.addView(row.itemView, new android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER));
                button.set(row.itemView.findViewById(R.id.delete));
            });
            scenario.onActivity(a -> {
                button.get().performClick();
                assertTrue(button.get().isChecked());
            });
            capture("model-delete-confirm");
            SystemClock.sleep(2100);
            scenario.onActivity(a -> assertFalse(button.get().isChecked()));
        }
    }

    // 已保存组的长标题不能把移动和删除按钮挤出面板。
    @Test public void savedGroupActionsRemainReachable() throws Exception {
        var task = new Task();
        var start = new ManualStartAction();
        task.addAction(start);
        var group = new SavedCardGroup("每天定时提醒并记录执行结果", Set.of(start.getId()));
        SavedGroupSaver.getInstance().saveGroups(task.getId(), List.of(group));
        try (var scenario = openPage()) {
            scenario.onActivity(a -> {
                var binding = ViewBlueprintBinding.inflate(a.getLayoutInflater());
                a.setContentView(binding.getRoot());
                var canvas = binding.cardLayout;
                canvas.initSavedGroupViews(binding.savedGroupPanel, binding.savedGroupListBox);
                canvas.setSavedGroupBarButton(binding.savedGroupBarButton);
                canvas.setTask(task);
                binding.savedGroupBarButton.performClick();
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            capture("blueprint-group-panel");
            scenario.onActivity(a -> {
                ViewGroup list = a.findViewById(R.id.savedGroupListBox);
                assertEquals(1, list.getChildCount());
                View row = list.getChildAt(0);
                assertTrue(row.findViewById(R.id.label).getWidth() > 0);
                assertTrue(row.findViewById(R.id.move).getRight() <= row.getWidth());
                row.findViewById(R.id.delete).performClick();
                assertEquals(0, SavedGroupSaver.getInstance().getGroups(task.getId()).size());
            });
        } finally {
            SavedGroupSaver.getInstance().saveGroups(task.getId(), List.of());
        }
    }
}
