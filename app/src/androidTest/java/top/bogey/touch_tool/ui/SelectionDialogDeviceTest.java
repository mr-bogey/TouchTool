package top.bogey.touch_tool.ui;

import static org.junit.Assert.*;

import android.app.UiAutomation;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.View;
import android.view.inspector.WindowInspector;
import android.widget.CheckedTextView;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.ui.display.ScreenActivity;
import top.bogey.touch_tool.ui.setting.llm.LlmConfigDialog;
import top.bogey.touch_tool.ui.shortcut.TaskPickerDialog;
import top.bogey.touch_tool.ui.tool.task_manager.ExportTaskDialogAdapter;
import top.bogey.touch_tool.ui.tool.task_manager.ImportTaskDialogAdapter;
import top.bogey.touch_tool.ui.tool.task_manager.TaskPackage;
import top.bogey.touch_tool.utils.DisplayUtil;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 29)
public class SelectionDialogDeviceTest {
    private ActivityScenario<ScreenActivity> page;
    private AlertDialog dialog;

    // 只在当前窗口请求横屏，不改变系统的旋转设置。
    @Before public void open() {
        page = ActivityScenario.launch(ScreenActivity.class);
        if (InstrumentationRegistry.getArguments().containsKey("choiceLand")) {
            page.onActivity(a -> a.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            idle();
            page.onActivity(a -> assertEquals(Configuration.ORIENTATION_LANDSCAPE, a.getResources().getConfiguration().orientation));
        }
    }

    @After public void close() {
        if (dialog != null) page.onActivity(a -> dialog.dismiss());
        page.close();
    }

    // 等候窗口动画结束，再读取已布局的行。
    private void idle() {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        SystemClock.sleep(350);
    }

    // 仅显式生成文档时截图。
    private void capture(String name) throws Exception {
        idle();
        if (!InstrumentationRegistry.getArguments().containsKey("choiceShots")) return;
        var ins = InstrumentationRegistry.getInstrumentation();
        Bitmap screen = ins.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).takeScreenshot();
        try (var out = new FileOutputStream(new File(ins.getTargetContext().getExternalFilesDir(null), name + ".png"))) {
            assertTrue(screen.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally {
            screen.recycle();
        }
    }

    // 定位应用进程内当前可见弹窗里的控件。
    private static <T extends View> T visible(int id) {
        for (View root : WindowInspector.getGlobalWindowViews()) {
            T view = root.findViewById(id);
            if (view != null && view.isShown()) return view;
        }
        throw new AssertionError("缺少控件 " + id);
    }

    // 对可见行触发列表事件，核对最小行高与行 ID。
    private void choose(int index) {
        ListView list = dialog.getListView();
        TextView row = (TextView) list.getChildAt(index - list.getFirstVisiblePosition());
        assertNotNull(row);
        assertEquals(android.R.id.text1, row.getId());
        assertTrue(row.getHeight() >= (int) DisplayUtil.dp2px(row.getContext(), 56));
        list.performItemClick(row, index, list.getItemIdAtPosition(index));
    }

    // 普通列表保留原始下标，点击后自动关闭。
    @Test public void plainListKeepsIndex() throws Exception {
        AtomicInteger selected = new AtomicInteger(-1);
        page.onActivity(a -> dialog = new MaterialAlertDialogBuilder(a).setTitle(R.string.task_code_field_action)
                .setItems(new String[]{a.getString(R.string.task_code_action_insert), a.getString(R.string.task_code_action_manage)},
                        (d, i) -> selected.set(i)).setNegativeButton(R.string.cancel, null).show());
        capture("choice-actions");
        page.onActivity(a -> choose(1));
        idle();
        assertEquals(1, selected.get());
        assertFalse(dialog.isShowing());
    }

    // 单选恢复已有项，长列表滑到底仍按原位置返回。
    @Test public void singleRestoresAndScrolls() throws Exception {
        AtomicInteger selected = new AtomicInteger(-1);
        page.onActivity(a -> dialog = new MaterialAlertDialogBuilder(a).setTitle("建屏参数")
                .setSingleChoiceItems(R.array.display_profile, 1, (d, i) -> {
                    d.dismiss();
                    selected.set(i);
                }).setNegativeButton(R.string.cancel, null).show());
        capture("choice-profile");
        page.onActivity(a -> {
            var list = dialog.getListView();
            assertEquals(1, list.getCheckedItemPosition());
            var checked = (CheckedTextView) list.getChildAt(1 - list.getFirstVisiblePosition());
            assertTrue(checked.isChecked());
            assertNotNull(checked.getCompoundDrawablesRelative()[0]);
            list.setSelection(list.getCount() - 1);
        });
        idle();
        page.onActivity(a -> choose(4));
        assertEquals(4, selected.get());
    }

    // 使用真实缓存分类，但确认只记录选项，绝不操作缓存目录。
    @Test public void multipleWaitsForConfirmation() throws Exception {
        AtomicReference<boolean[]> applied = new AtomicReference<>();
        for (boolean confirm : new boolean[]{false, true}) {
            boolean[] checks = {true, false, false};
            page.onActivity(a -> dialog = new MaterialAlertDialogBuilder(a).setTitle(R.string.app_setting_clean_cache)
                    .setMultiChoiceItems(R.array.cache_dir_name, checks, (d, i, value) -> checks[i] = value)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.enter, (d, i) -> applied.set(checks.clone())).show());
            idle();
            page.onActivity(a -> {
                assertTrue(dialog.getListView().isItemChecked(0));
                choose(1);
                assertTrue(dialog.getListView().isItemChecked(1));
            });
            if (confirm) capture("choice-cache");
            page.onActivity(a -> {
                assertTrue(dialog.isShowing());
                assertNull(applied.get());
                dialog.getButton(confirm ? AlertDialog.BUTTON_POSITIVE : AlertDialog.BUTTON_NEGATIVE).performClick();
            });
            idle();
            if (!confirm) assertNull(applied.get());
        }
        assertArrayEquals(new boolean[]{true, true, false}, applied.get());
    }

    // 只选择临时手动任务，回调不创建真实桌面快捷方式。
    @Test public void manualPickerCancelsAndReturnsTask() throws Exception {
        var task = new Task();
        task.setTitle("每日提醒");
        task.addAction(new ManualStartAction());
        var duplicate = new Task();
        duplicate.setTitle(task.getTitle());
        duplicate.addAction(new ManualStartAction());
        var selected = new AtomicReference<Task>();
        task.save();
        try {
            page.onActivity(a -> TaskPickerDialog.show(a, a.getString(R.string.make_shortcut), selected::set));
            capture("choice-shortcut");
            page.onActivity(a -> visible(android.R.id.button2).performClick());
            idle();
            assertNull(selected.get());
            duplicate.save();
            page.onActivity(a -> TaskPickerDialog.show(a, a.getString(R.string.make_shortcut), selected::set));
            idle();
            // 选同名的第二项，防止按标题查找时错误返回第一项。
            var ids = TaskPickerDialog.selectableTasks().stream().map(Task::getId).collect(java.util.stream.Collectors.toList());
            assertTrue(ids.contains(task.getId()) && ids.contains(duplicate.getId()));
            int index = Math.max(ids.indexOf(task.getId()), ids.indexOf(duplicate.getId()));
            page.onActivity(a -> SelectionDialogDeviceTest.<RecyclerView>visible(R.id.tasks).scrollToPosition(index));
            idle();
            page.onActivity(a -> {
                RecyclerView list = visible(R.id.tasks);
                var row = list.findViewHolderForAdapterPosition(index);
                assertNotNull(row);
                row.itemView.performClick();
            });
            assertEquals(ids.get(index), selected.get().getId());
        } finally {
            TaskSaver.getInstance().removeTask(duplicate.getId());
            TaskSaver.getInstance().removeTask(task.getId());
        }
    }

    // 在导入预览测试同 ID 提示、依赖勾选与变量回写，不实际执行导入。
    @Test public void referenceChipsKeepConflictsAndSelection() throws Exception {
        Task local = new Task();
        local.setTitle("发送提醒");
        local.save();
        try {
            Task root = new Task();
            root.setTitle("每日签到");
            var pack = new TaskPackage(root);
            pack.getTaskPackages().add(new TaskPackage(local));
            Variable variable = new Variable(new PinString("08:00"));
            variable.setTitle("提醒时间");
            pack.getVariables().add(variable);
            var adapter = new ImportTaskDialogAdapter(List.of(pack));
            page.onActivity(a -> {
                RecyclerView list = new RecyclerView(a);
                list.setLayoutManager(new LinearLayoutManager(a));
                list.setAdapter(adapter);
                dialog = new MaterialAlertDialogBuilder(a).setTitle(R.string.task_import)
                        .setView(list).setNegativeButton(R.string.cancel, null).show();
            });
            capture("choice-references");
            page.onActivity(a -> {
                ChipGroup group = visible(R.id.referenceBox);
                assertEquals(2, group.getChildCount());
                Chip ref = (Chip) group.getChildAt(0);
                Chip value = (Chip) group.getChildAt(1);
                assertTrue(ref.isChecked() && value.isChecked());
                assertTrue(ref.isActivated());
                assertEquals(DisplayUtil.getAttrColor(a, com.google.android.material.R.attr.colorOnErrorContainer),
                        ref.getCurrentTextColor());
                assertEquals(DisplayUtil.getAttrColor(a, com.google.android.material.R.attr.colorOnSecondaryContainer),
                        value.getCurrentTextColor());
                value.performClick();
                assertTrue(adapter.getTaskRecord(false).variables().isEmpty());
                ref.performClick();
                assertFalse(adapter.getTaskRecord(false).tasks().contains(local));
            });
        } finally {
            TaskSaver.getInstance().removeTask(local.getId());
        }
    }

    // 导出引用跟随根任务，点击标签不能单独取消依赖。
    @Test public void exportReferencesFollowRootSelection() {
        TaskPackage pack = new TaskPackage(new Task());
        pack.getTaskPackages().add(new TaskPackage(new Task()));
        pack.getVariables().add(new Variable(new PinString("08:00")));
        var adapter = new ExportTaskDialogAdapter();
        page.onActivity(a -> {
            adapter.refreshTasks(List.of(pack));
            adapter.selectAll();
            var list = new RecyclerView(a);
            list.setLayoutManager(new LinearLayoutManager(a));
            list.setAdapter(adapter);
            dialog = new MaterialAlertDialogBuilder(a).setView(list).show();
        });
        idle();
        page.onActivity(a -> {
            ChipGroup group = visible(R.id.referenceBox);
            assertEquals(2, group.getChildCount());
            for (int i = 0; i < group.getChildCount(); i++) {
                Chip chip = (Chip) group.getChildAt(i);
                assertTrue(chip.isChecked());
                chip.performClick();
                assertTrue(chip.isChecked());
            }
            adapter.unselectAll();
        });
        idle();
        page.onActivity(a -> {
            ChipGroup group = visible(R.id.referenceBox);
            assertTrue(group.getCheckedChipIds().isEmpty());
        });
    }

    // 服务商标签必须保持单选，不保存配置，也不发起网络测试。
    @Test public void providerGroupKeepsSingleSelection() {
        page.onActivity(a -> LlmConfigDialog.show(a, () -> fail("未保存配置")));
        idle();
        page.onActivity(a -> {
            ChipGroup group = visible(R.id.providerGroup);
            assertTrue(group.getChildCount() > 1);
            Chip first = (Chip) group.getChildAt(0);
            Chip selected = first.isChecked() ? (Chip) group.getChildAt(1) : first;
            selected.performClick();
            assertTrue(selected.isChecked());
            assertEquals(List.of(selected.getId()), group.getCheckedChipIds());
            visible(android.R.id.button2).performClick();
        });
        idle();
        page.onActivity(a -> visible(android.R.id.button1).performClick());
        idle();
    }
}
