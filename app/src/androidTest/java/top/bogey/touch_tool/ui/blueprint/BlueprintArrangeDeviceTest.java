package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.graphics.Point;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.MainActivity;

@RunWith(AndroidJUnit4.class)
public class BlueprintArrangeDeviceTest {
    @Test
    public void sortButtonArrangesAndUndoesOffscreenCardInLargeBlueprint() throws Exception {
        String title = "BlueprintArrangeDeviceTest";
        TaskSaver saver = TaskSaver.getInstance();
        Task task = new Task();
        task.setTitle(title);
        ManualStartAction start = new ManualStartAction();
        DelayAction bridge = new DelayAction();
        DelayAction offscreen = new DelayAction();
        Point oldPosition = new Point(5000, 5000);
        start.setPos(5, 5);
        bridge.setPos(200, 200);
        offscreen.setPos(new Point(oldPosition));
        task.addAction(start);
        task.addAction(bridge);
        task.addAction(offscreen);
        start.getExecutePin().mutualAddLink(task, bridge.getInPin());
        bridge.getOutPin().mutualAddLink(task, offscreen.getInPin());
        for (int i = 0; i < BlueprintWindow.VIRTUALIZE_THRESHOLD; i++) {
            DelayAction delay = new DelayAction();
            delay.setPos(30 + i % 8 * 35, 10 + i / 8 * 30);
            task.addAction(delay);
        }
        saver.saveTask(task);
        try {
            Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
            UiAutomation automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            String pkg = instrumentation.getTargetContext().getPackageName();
            try (InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
                    "am start -W -n " + pkg + "/" + MainActivity.class.getName()))) {
                output.readAllBytes();
            }
            await(activity -> activity != null && MainActivity.navController() != null);
            onActivity(activity -> MainActivity.openBlueprint(task.getId()));
            await(activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                return layout != null && layout.isLoaded() && layout.getTask() != null;
            });
            onActivity(activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                layout.setEditable(true);
                assertNull(layout.getActionCard(offscreen));
                assertTrue(activity.findViewById(R.id.sortButton).performClick());
            });
            await(activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                return layout != null && !oldPosition.equals(layout.getTask().getAction(offscreen.getId()).getPos());
            });
            onActivity(activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                Point sorted = new Point(layout.getTask().getAction(offscreen.getId()).getPos());
                assertTrue(layout.undo());
                assertEquals(oldPosition, layout.getTask().getAction(offscreen.getId()).getPos());
                assertTrue(layout.redo());
                assertEquals(sorted, layout.getTask().getAction(offscreen.getId()).getPos());
                assertTrue(layout.undo());
                assertTrue(activity.findViewById(R.id.sortButton).performClick());
                assertTrue(MainActivity.navController().popBackStack());
            });
            await(activity -> activity.findViewById(R.id.cardLayout) == null);
            assertEquals(oldPosition, saver.getTask(task.getId()).getAction(offscreen.getId()).getPos());
        } finally {
            saver.removeTask(task.getId());
        }
    }

    private static void onActivity(Consumer<MainActivity> action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                action.accept(MainApplication.getInstance().getActivity()));
    }

    private static void await(Predicate<MainActivity> ready) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (SystemClock.uptimeMillis() < deadline) {
            AtomicReference<Boolean> result = new AtomicReference<>(false);
            onActivity(activity -> result.set(ready.test(activity)));
            if (result.get()) return;
            SystemClock.sleep(40);
        }
        throw new AssertionError("等待蓝图界面或自动排列结果超时");
    }

    @Test
    public void arrangementIncludesOffscreenCardsWithoutReadingOrEditingTheViews() {
        Task task = new Task();
        ManualStartAction start = new ManualStartAction();
        DelayAction offscreen = new DelayAction();
        DelayAction locked = new DelayAction();
        Point oldPosition = new Point(500, 500);
        AtomicReference<CardLayoutHelper.Arrangement> snapshot = new AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context context = new ContextThemeWrapper(MainApplication.getInstance(), R.style.Theme_TouchTool);
            CardLayoutView layout = new CardLayoutView(context, null);
            task.addAction(start);
            task.addAction(offscreen);
            task.addAction(locked);
            offscreen.setPos(new Point(oldPosition));
            locked.setLocked(true);
            start.getExecutePin().mutualAddLink(task, offscreen.getInPin());
            offscreen.getOutPin().mutualAddLink(task, locked.getInPin());
            assertNull(layout.getActionCard(start));
            assertNull(layout.getActionCard(offscreen));
            snapshot.set(CardLayoutHelper.captureArrangement(layout, task, List.of(start)));
        });

        Map<String, Point> arranged = snapshot.get().calculate();
        Point newPosition = arranged.get(offscreen.getId());
        assertNotNull(newPosition);
        assertTrue(newPosition.y > arranged.get(start.getId()).y);
        assertFalse(oldPosition.equals(newPosition));
        assertTrue(oldPosition.equals(offscreen.getPos()));
        assertFalse(arranged.containsKey(locked.getId()));
    }
}
