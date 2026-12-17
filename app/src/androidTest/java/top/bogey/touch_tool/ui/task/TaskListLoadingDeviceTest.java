package top.bogey.touch_tool.ui.task;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.card.MaterialCardView;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.save.task.TaskSave;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.save.task.TaskSummarySaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;

@RunWith(AndroidJUnit4.class)
public class TaskListLoadingDeviceTest {
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();

    // 真实点击多选栏，检查离屏任务、重复全选和复制后的选中状态。
    @Test
    public void selectAndCopyWithoutLoadingOffscreenTasks() throws Exception {
        TaskSaver saver = TaskSaver.getInstance();
        String group = "多选示例" + SystemClock.elapsedRealtime();
        List<Task> tasks = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        UiAutomation automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        String pkg = instrumentation.getTargetContext().getPackageName();
        try (InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
                "am start -W -n " + pkg + "/" + MainActivity.class.getName()))) {
            output.readAllBytes();
        }
        await(() -> taskView() != null && taskView().isResumed() && taskView().getCurrentTag() != null);
        String[] previousGroup = new String[1];
        try {
            instrumentation.runOnMainSync(() -> {
                previousGroup[0] = taskView().getCurrentTag();
                for (int i = 0; i < 36; i++) {
                    Task task = new Task();
                    task.setTitle(String.format(Locale.ROOT, "示例任务 %02d", i + 1));
                    task.addTag(group);
                    if (i == 0) task.addAction(new ManualStartAction());
                    saver.saveTask(task);
                    tasks.add(task);
                    ids.add(task.getId());
                }
            });
            assertTrue(saver.flush(10000));
            instrumentation.waitForIdleSync();
            evictTestTasks(saver, tasks);
            await(() -> {
                taskView().gotoTargetTag(group);
                return group.equals(taskView().getCurrentTag()) && card(0) != null
                        && tasks.get(0).getTitle().contentEquals(((TextView) card(0).findViewById(R.id.taskName)).getText());
            });
            String lastId = tasks.get(tasks.size() - 1).getId();
            instrumentation.runOnMainSync(() -> {
                TaskView page = taskView();
                assertTrue(card(0).performLongClick());
                View all = page.requireView().findViewById(R.id.selectAllButton);
                assertTrue(all.isShown());
                assertNull(saver.getCachedTask(lastId));
                long start = System.nanoTime();
                assertTrue(all.performClick());
                android.util.Log.i("TaskBatchTest", "selectAll us=" + (System.nanoTime() - start) / 1000);
                assertTrue(page.selected.equals(ids));
                assertTrue(((MaterialCardView) card(1)).isChecked());
                assertTrue(all.performClick());
                assertTrue(page.selected.isEmpty());
                assertFalse(((MaterialCardView) card(0)).isChecked());
                assertTrue(all.performClick());
                assertNull(saver.getCachedTask(lastId));
            });
            if (Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("captureTaskSelection"))) {
                instrumentation.waitForIdleSync();
                SystemClock.sleep(450);
                captureSelection(automation);
            }
            instrumentation.runOnMainSync(() -> {
                TaskView page = taskView();
                assertTrue(page.requireView().findViewById(R.id.copyButton).performClick());
                assertFalse(page.selecting);
                assertTrue(page.selected.isEmpty());
            });
            await(() -> currentList() != null && currentList().getAdapter().getItemCount() == ids.size() * 2);
            assertNull(saver.getCachedTask(lastId));
            Set<String> copies = new HashSet<>(saver.getTaskIds(group));
            copies.removeAll(ids);
            assertTrue(copies.size() == ids.size());
            int starts = 0;
            for (String id : copies) {
                starts += TaskSummarySaver.getInstance().get(id).getStarts().size();
                assertTrue(TaskSummarySaver.getInstance().get(id).getTitle().endsWith("_复制"));
                assertNotNull(saver.readTaskJson(id));
            }
            assertTrue(starts == 1);
        } finally {
            List<String> cleanup = saver.getTaskIds(group);
            instrumentation.runOnMainSync(() -> {
                if (taskView() != null) taskView().gotoTargetTag(previousGroup[0]);
                cleanup.forEach(saver::removeTask);
            });
        }
    }

    // 只截取示例任务和操作栏，避开通知及其它分组名称。
    private void captureSelection(UiAutomation automation) throws Exception {
        Bitmap screen = automation.takeScreenshot();
        assertNotNull(screen);
        int height = screen.getHeight();
        Bitmap bar = Bitmap.createBitmap(screen, 0, height * 2 / 3, screen.getWidth(), height - height * 2 / 3);
        File target = new File(instrumentation.getTargetContext().getExternalFilesDir(null), "task-selection.png");
        try (FileOutputStream output = new FileOutputStream(target)) {
            assertTrue(bar.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            bar.recycle();
            screen.recycle();
        }
    }

    @Test
    public void loadsOnlyReachedCardsAndOpensBlueprintFromList() throws Exception {
        TaskSaver saver = TaskSaver.getInstance();
        String group = "加载示例";
        List<Task> tasks = new ArrayList<>();
        UiAutomation automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        String pkg = instrumentation.getTargetContext().getPackageName();
        try (InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
                "am start -W -n " + pkg + "/" + MainActivity.class.getName()))) {
            output.readAllBytes();
        }
        await(() -> taskView() != null && taskView().getCurrentTag() != null);
        String[] previousGroup = new String[1];
        try {
            instrumentation.runOnMainSync(() -> {
                previousGroup[0] = taskView().getCurrentTag();
                for (int i = 0; i < 36; i++) {
                    Task task = new Task();
                    task.setTitle(String.format(Locale.ROOT, "示例任务 %02d", i + 1));
                    task.setDescription("用于演示任务列表加载");
                    task.addTag(group);
                    task.addAction(new ManualStartAction());
                    saver.saveTask(task);
                    tasks.add(task);
                }
            });
            assertTrue(saver.flush(10000));
            instrumentation.waitForIdleSync();
            Task first = tasks.get(0);
            Task last = tasks.get(tasks.size() - 1);
            synchronized (evictTestTasks(saver, tasks)) {
                await(() -> {
                    taskView().gotoTargetTag(group);
                    return group.equals(taskView().getCurrentTag()) && card(0) != null
                            && first.getTitle().contentEquals(((TextView) card(0).findViewById(R.id.taskName)).getText());
                });
                instrumentation.runOnMainSync(() -> {
                    assertNull(saver.getCachedTask(first.getId()));
                    assertNull(saver.getCachedTask(last.getId()));
                    assertFalse(card(0).findViewById(R.id.editButton).isEnabled());
                });
                if (Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("captureTaskList"))) {
                    instrumentation.waitForIdleSync();
                    captureList(automation);
                }
                instrumentation.runOnMainSync(() -> assertTrue(card(0).performClick()));
            }
            await(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                return layout != null && layout.getTask() != null && first.getId().equals(layout.getTask().getId());
            });
            instrumentation.runOnMainSync(() -> assertTrue(MainActivity.navController().popBackStack()));
            await(() -> taskView() != null && group.equals(taskView().getCurrentTag()) && card(0) != null);
            instrumentation.runOnMainSync(() -> currentList().scrollToPosition(tasks.size() - 1));
            await(() -> card(tasks.size() - 1) != null && saver.getCachedTask(last.getId()) != null);
        } finally {
            instrumentation.runOnMainSync(() -> {
                MainActivity activity = MainApplication.getInstance().getActivity();
                CardLayoutView layout = activity == null ? null : activity.findViewById(R.id.cardLayout);
                if (layout != null && layout.getTask() != null && tasks.stream()
                        .anyMatch(task -> task.getId().equals(layout.getTask().getId()))) {
                    MainActivity.navController().popBackStack();
                }
                TaskView page = taskView();
                if (page != null) page.gotoTargetTag(previousGroup[0]);
                tasks.forEach(task -> saver.removeTask(task.getId()));
            });
        }
    }

    // 保留摘要和存档，控制首张卡片的后台读取在点按之后才完成。
    private static Object evictTestTasks(TaskSaver saver, List<Task> tasks) throws Exception {
        Field stores = TaskSaver.class.getDeclaredField("saves");
        stores.setAccessible(true);
        Map<?, ?> saves = (Map<?, ?>) stores.get(saver);
        for (Task task : tasks) ((TaskSave) saves.get(task.getId())).recycleForce();
        Field lock = TaskSave.class.getDeclaredField("readLock");
        lock.setAccessible(true);
        return lock.get(saves.get(tasks.get(0).getId()));
    }

    private static TaskView taskView() {
        MainActivity activity = MainApplication.getInstance().getActivity();
        if (activity == null) return null;
        for (var fragment : activity.getSupportFragmentManager().getFragments()) {
            if (fragment instanceof TaskView view && view.getView() != null) return view;
        }
        return null;
    }

    private static RecyclerView currentList() {
        TaskView page = taskView();
        if (page == null) return null;
        ViewPager2 pager = page.requireView().findViewById(R.id.tasksBox);
        RecyclerView pages = (RecyclerView) pager.getChildAt(0);
        RecyclerView.ViewHolder holder = pages.findViewHolderForAdapterPosition(pager.getCurrentItem());
        return holder == null ? null : holder.itemView.findViewById(R.id.tasksBox);
    }

    private static View card(int position) {
        RecyclerView list = currentList();
        if (list == null) return null;
        RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
        return holder == null ? null : holder.itemView;
    }

    private void captureList(UiAutomation automation) throws Exception {
        Bitmap screenshot = automation.takeScreenshot();
        assertNotNull(screenshot);
        File target = new File(instrumentation.getTargetContext().getExternalFilesDir(null), "task-list-loading.png");
        try (FileOutputStream output = new FileOutputStream(target)) {
            assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            screenshot.recycle();
        }
    }

    private void await(BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 7000;
        while (SystemClock.uptimeMillis() < deadline) {
            AtomicBoolean ready = new AtomicBoolean();
            instrumentation.runOnMainSync(() -> ready.set(condition.getAsBoolean()));
            if (ready.get()) return;
            SystemClock.sleep(35);
        }
        throw new AssertionError("等待任务列表状态超时");
    }
}
