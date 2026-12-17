package top.bogey.touch_tool.ui.tool.log;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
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

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.other.log.NormalLog;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.save.log.LogSave;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.MainActivity;

@RunWith(AndroidJUnit4.class)
public class LiveLogDeviceTest {
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final MainApplication app = MainApplication.getInstance();
    private final LogSaver saver = LogSaver.getInstance();
    private LogFloatView window;
    private RecyclerView list;

    // 清空后序号会从 1 重新开始，迟到的旧动作不能覆盖当前记录。
    @Test
    public void clearAndFinishKeepNewSnapshot() {
        Task task = new Task();
        String key = task.getId();
        LogSave save = saver.getLogSave(key);
        try {
            DelayAction delay = new DelayAction();
            task.addAction(delay);
            TaskRunnable run = new TaskRunnable(task, new ManualStartAction());
            run.setDebug(true);
            run.addDebugLog(delay, 1);
            assertTrue(save.isRunning("1"));
            run.addLog("子日志");
            assertEquals(1, save.getLog("1").getChildrenFlags().size());
            delay.getDelay().setValue(new PinValueArea(700, 700));
            run.addDebugLog(delay, -1);
            assertFalse(save.isRunning("1"));
            assertEquals(1, save.getLogCount());
            ActionLog result = (ActionLog) save.getLog("1").getLogObject();
            assertEquals(700, ((PinValueArea) result.getValues().get(delay.getDelay().getId())).getRandomValue());
            saver.clearLog(key);
            run.addDebugLog(delay, 1);
            saver.clearLog(key);
            LogInfo next = new LogInfo(new NormalLog("下一次运行"));
            saver.append(key, next, null, true);
            run.addDebugLog(delay, -1);
            assertTrue(save.isRunning("1"));
            assertEquals("下一次运行", save.getLog("1").getLog());
            saver.finish(key, next);
            run.setDebug(false);
            run.addDebugLog(delay, 1);
            run.addDebugLog(delay, -1);
            assertEquals(1, save.getLogCount());
        } finally {
            saver.clearLog(key);
        }
    }

    // 中途打开时复原异步父卡，连续追加后检查高亮、折叠和历史读取。
    @Test
    public void reopenAndAppendWhileParentHasFinished() {
        Task task = new Task();
        String key = task.getId();
        LogSave save = saver.getLogSave(key);
        DelayAction action = new DelayAction();
        task.addAction(action);
        ActionLog owner = new ActionLog(1, task, action, true);
        LogInfo outer = new LogInfo(owner);
        LogInfo branch = new LogInfo(new ActionLog(owner, "异步分支"));
        try {
            saver.append(key, outer, null, true);
            saver.append(key, branch, outer, true);
            saver.finish(key, outer);
            saver.append(key, new LogInfo(new NormalLog("第一条")), branch, false);
            saver.append(key, new LogInfo(new NormalLog("保留高亮")), null, false);
            LogFloatViewAdapter adapter = new LogFloatViewAdapter();
            instrumentation.runOnMainSync(() -> {
                adapter.setLogSave(save);
                assertEquals(4, adapter.getItemCount());
                assertEquals(3, adapter.searchLog("保留高亮", true));
            });
            for (int i = 0; i < 500; i++) {
                saver.append(key, new LogInfo(new NormalLog("循环 " + i)), branch, false);
                if (i % 50 == 0) instrumentation.runOnMainSync(adapter::refreshLogs);
            }
            saver.finish(key, branch);
            instrumentation.runOnMainSync(() -> {
                adapter.refreshLogs();
                assertEquals(504, adapter.getItemCount());
                assertEquals(502, adapter.searchLog("循环 499", false));
                assertEquals(504, adapter.getLogs().size());
                adapter.setLogSave(save);
                assertEquals(2, adapter.getItemCount());
                assertEquals(504, adapter.getLogs().size());
                saver.clearLog(key);
                adapter.refreshLogs();
                assertEquals(0, adapter.getItemCount());
            });
        } finally {
            saver.clearLog(key);
        }
    }

    // 打开真实悬浮窗，等两个分支同时进入延时，检查收起、停止和导出。
    @Test
    public void parallelLogsAppearBeforeCompletion() throws Exception {
        UiAutomation automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        try (InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
                "am start -W -n " + app.getPackageName() + "/" + MainActivity.class.getName()))) {
            output.readAllBytes();
        }
        await("等待无障碍服务", () -> app.getActivity() != null && app.getService() != null && app.getService().isEnabled());
        Task task = new Task();
        task.setTitle("并行延时");
        task.addFlag(Task.FLAG_DEBUG);
        ManualStartAction start = new ManualStartAction();
        start.setPos(5, 15);
        ParallelExecuteAction parallel = new ParallelExecuteAction();
        parallel.setPos(5, 50);
        parallel.getPins().stream().filter(p -> p.getTitleId() == R.string.parallel_action_timeout)
                .forEach(p -> p.setValue(new PinInteger(20000)));
        task.addAction(start);
        task.addAction(parallel);
        start.getExecutePin().mutualAddLink(task, parallel.getInPin());
        for (int i = 0; i < 2; i++) {
            DelayAction delay = new DelayAction();
            delay.setPos(48, 50 + i * 35);
            delay.getDelay().setValue(new PinValueArea(15000, 15000));
            task.addAction(delay);
            parallel.getDynamicPins().get(i).mutualAddLink(task, delay.getInPin());
        }
        boolean detail = SettingSaver.TASK_DETAIL_LOG.get();
        boolean reset = SettingSaver.TASK_RESET_DETAIL_LOG.get();
        TaskSaver.getInstance().saveTask(task);
        LogSave save = saver.getLogSave(task.getId());
        try {
            SettingSaver.TASK_DETAIL_LOG.set(true);
            SettingSaver.TASK_RESET_DETAIL_LOG.set(true);
            instrumentation.runOnMainSync(() -> {
                window = new LogFloatView(app.getActivity(), task);
                window.show();
                list = window.findViewById(R.id.recyclerView);
            });
            TaskRunnable run = app.getService().runTask(task, start, (top.bogey.touch_tool.service.ITaskListener) null);
            assertNotNull(run);
            await("两个分支实时显示", () -> save.livePath().size() == 5 && list.getAdapter().getItemCount() == 6
                    && hasRunningRow());
            assertFalse(run.isFinished());
            assertEquals(2, save.getLogCount());
            assertEquals(2, save.getLog("2").getChildrenFlags().size());
            if (InstrumentationRegistry.getArguments().containsKey("captureLog")) capture(automation);
            instrumentation.runOnMainSync(() -> {
                LogFloatViewAdapter adapter = (LogFloatViewAdapter) list.getAdapter();
                assertEquals(6, adapter.getLogs().size());
                list.scrollToPosition(1);
            });
            await("定位并行父行", () -> list.findViewHolderForAdapterPosition(1) != null);
            instrumentation.runOnMainSync(() -> list.findViewHolderForAdapterPosition(1)
                    .itemView.findViewById(R.id.expandButton).performClick());
            await("收起分支", () -> list.getAdapter().getItemCount() == 2);
            run.stop();
            run.getDone().get(5, TimeUnit.SECONDS);
            await("停止后保持收起", () -> save.livePath().isEmpty() && list.getAdapter().getItemCount() == 3 && !hasRunningRow());
            instrumentation.runOnMainSync(() -> {
                List<LogInfo> logs = ((LogFloatViewAdapter) list.getAdapter()).getLogs();
                assertEquals(7, logs.size());
                assertEquals(7, logs.stream().map(LogInfo::getUid).distinct().count());
                window.findViewById(R.id.clearButton).performClick();
                assertEquals(0, list.getAdapter().getItemCount());
            });
        } finally {
            app.getService().stopTask(task);
            instrumentation.runOnMainSync(() -> {
                if (window != null) window.dismiss();
            });
            SettingSaver.TASK_DETAIL_LOG.set(detail);
            SettingSaver.TASK_RESET_DETAIL_LOG.set(reset);
            TaskSaver.getInstance().removeTask(task.getId());
        }
    }

    // 只检查实际可见的日志行。
    private boolean hasRunningRow() {
        for (int i = 0; i < list.getChildCount(); i++) {
            TextView title = list.getChildAt(i).findViewById(R.id.title);
            if (title != null && title.getText().toString().contains("执行中")) return true;
        }
        return false;
    }

    // 保留悬浮窗本身，排除屏幕其余内容。
    private void capture(UiAutomation automation) throws Exception {
        SystemClock.sleep(500);
        instrumentation.waitForIdleSync();
        View view = window.getChildAt(0);
        int[] xy = new int[2];
        view.getLocationOnScreen(xy);
        Bitmap screen = automation.takeScreenshot();
        Bitmap crop = Bitmap.createBitmap(screen, xy[0], xy[1], view.getWidth(), view.getHeight());
        try (FileOutputStream out = new FileOutputStream(new File(app.getCacheDir(), "live-log.png"))) {
            assertTrue(crop.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally {
            crop.recycle();
            screen.recycle();
        }
    }

    // 在界面线程轮询，避免跨线程读取 RecyclerView。
    private void await(String message, BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 8000;
        AtomicBoolean ok = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync(() -> ok.set(condition.getAsBoolean()));
            if (ok.get()) return;
            SystemClock.sleep(40);
        }
        throw new AssertionError(message);
    }
}
