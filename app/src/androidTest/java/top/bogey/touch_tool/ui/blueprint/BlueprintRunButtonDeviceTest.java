package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.button.MaterialButton;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskExecutionRegistry;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.utils.DisplayUtil;

@RunWith(AndroidJUnit4.class)
public class BlueprintRunButtonDeviceTest {
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final MainApplication app = MainApplication.getInstance();

    // 只运行临时创建的手动延时任务，验证立即停止、跨任务隔离和自然结束。
    @Test
    public void stopOnlyCurrentTaskAndRestorePlayOnFinish() throws Exception {
        UiAutomation automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        try (InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
                "am start -W -n " + app.getPackageName() + "/" + MainActivity.class.getName()))) {
            output.readAllBytes();
        }
        await("需要已开启的无障碍服务", () -> app.getActivity() != null && MainActivity.navController() != null
                && app.getService() != null && app.getService().isEnabled());
        MainAccessibilityService service = app.getService();
        TaskSaver saver = TaskSaver.getInstance();
        Task task = delayTask("延时");
        Task other = delayTask("另一任务");
        saver.saveTask(task);
        saver.saveTask(other);
        try {
            instrumentation.runOnMainSync(() -> MainActivity.openBlueprint(task.getId()));
            await("蓝图加载", () -> {
                CardLayoutView layout = app.getActivity().findViewById(R.id.cardLayout);
                return layout != null && layout.isLoaded() && task.equals(layout.getTask());
            });
            if (InstrumentationRegistry.getArguments().containsKey("captureRunButton")) {
                captureBar(automation, R.id.topRow, "blueprint-topbar");
                captureBar(automation, R.id.baseToolBar, "blueprint-base-bar");
                CardLayoutView layout = app.getActivity().findViewById(R.id.cardLayout);
                instrumentation.runOnMainSync(() -> layout.addSelectedCard(task.getActions().get(0)));
                captureBar(automation, R.id.floatingToolBar, "blueprint-selection-bar");
                instrumentation.runOnMainSync(layout::cleanSelectedCards);
            }
            instrumentation.runOnMainSync(() -> {
                assertButton(R.string.blueprint_run_task);
                clickRun();
                assertButton(R.string.stop_task_action);
                clickRun();
                assertFalse(TaskExecutionRegistry.isTaskRunning(task.getId()));
                assertButton(R.string.blueprint_run_task);
                ManualStartAction start = (ManualStartAction) task.getActions(ManualStartAction.class).get(0);
                service.runTask(task, start);
                service.runTask(task, start);
                assertEquals(2, TaskExecutionRegistry.snapshot().stream()
                        .filter(run -> task.getId().equals(run.getTaskId()) && !run.getRunnable().isInterrupt()).count());
            });
            await("外部启动", () -> shows(R.string.stop_task_action));
            if (InstrumentationRegistry.getArguments().containsKey("captureRunButton")) {
                captureBar(automation, R.id.topRow, "blueprint-stop");
            }
            instrumentation.runOnMainSync(() -> {
                BlueprintView blueprint = (BlueprintView) MainActivity.getCurrentFragment();
                blueprint.pushStack(other);
                assertButton(R.string.blueprint_run_task);
                clickRun();
                assertButton(R.string.stop_task_action);
                blueprint.popStack();
                assertButton(R.string.stop_task_action);
                clickRun();
                assertFalse(TaskExecutionRegistry.isTaskRunning(task.getId()));
                assertTrue(TaskExecutionRegistry.isTaskRunning(other.getId()));
                assertButton(R.string.blueprint_run_task);
                ((DelayAction) task.getActions(DelayAction.class).get(0)).getDelay().setValue(new PinValueArea(500, 500));
                clickRun();
                assertButton(R.string.stop_task_action);
            });
            await("自然结束后恢复运行", () -> shows(R.string.blueprint_run_task)
                    && !TaskExecutionRegistry.isTaskRunning(task.getId()));
            assertTrue(TaskExecutionRegistry.isTaskRunning(other.getId()));
        } finally {
            instrumentation.runOnMainSync(() -> {
                service.stopTask(task);
                service.stopTask(other);
                if (MainActivity.getCurrentFragment() instanceof BlueprintView) MainActivity.navController().popBackStack();
            });
            await("退出蓝图", () -> app.getActivity().findViewById(R.id.cardLayout) == null);
            saver.removeTask(task.getId());
            saver.removeTask(other.getId());
        }
    }

    // 等工具栏切换动画结束，仅截取工具栏和周围的阴影。
    private void captureBar(UiAutomation automation, int id, String name) throws Exception {
        SystemClock.sleep(600);
        instrumentation.waitForIdleSync();
        View bar = app.getActivity().findViewById(id);
        assertTrue(bar.isShown());
        int[] pos = new int[2];
        bar.getLocationOnScreen(pos);
        Bitmap screen = automation.takeScreenshot();
        int pad = (int) DisplayUtil.dp2px(bar.getContext(), 10);
        int x = Math.max(0, pos[0] - pad);
        int y = Math.max(0, pos[1] - pad);
        Bitmap clip = Bitmap.createBitmap(screen, x, y, Math.min(screen.getWidth(), pos[0] + bar.getWidth() + pad) - x,
                Math.min(screen.getHeight(), pos[1] + bar.getHeight() + pad) - y);
        try (FileOutputStream out = new FileOutputStream(new File(app.getCacheDir(), name + ".png"))) {
            assertTrue(clip.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally {
            clip.recycle();
            screen.recycle();
        }
    }

    // 用真实卡片连接执行针脚，保证有足够时间切换任务。
    private Task delayTask(String title) {
        Task task = new Task();
        task.setTitle(title);
        ManualStartAction start = new ManualStartAction();
        start.setPos(5, 15);
        start.getPins().stream().filter(pin -> pin.getTitleId() == R.string.start_action_restart)
                .forEach(pin -> pin.getValue(PinSingleSelect.class).setIndex(StartAction.RestartType.NEW.ordinal()));
        DelayAction delay = new DelayAction();
        delay.setPos(5, 51);
        delay.getDelay().setValue(new PinValueArea(30000, 30000));
        task.addAction(start);
        task.addAction(delay);
        start.getExecutePin().mutualAddLink(task, delay.getInPin());
        return task;
    }

    // 点击真实顶栏按钮。
    private void clickRun() {
        assertTrue(app.getActivity().findViewById(R.id.runButton).performClick());
    }

    // 通过读屏文案判断当前操作。
    private boolean shows(int label) {
        return app.getString(label).contentEquals(app.getActivity().findViewById(R.id.runButton).getContentDescription());
    }

    // 检查点击或切换任务后的即时状态。
    private void assertButton(int label) {
        assertTrue(app.getString(label), shows(label));
        MaterialButton button = app.getActivity().findViewById(R.id.runButton);
        int attr = label == R.string.stop_task_action ? androidx.appcompat.R.attr.colorError
                : androidx.appcompat.R.attr.colorPrimary;
        assertEquals(DisplayUtil.getAttrColor(button.getContext(), attr), button.getIconTint().getDefaultColor());
    }

    // 在主线程读取按钮和页面状态。
    private void await(String message, BooleanSupplier ready) {
        long deadline = SystemClock.uptimeMillis() + 8000;
        AtomicBoolean result = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync(() -> result.set(ready.getAsBoolean()));
            if (result.get()) return;
            SystemClock.sleep(40);
        }
        throw new AssertionError(message);
    }
}
