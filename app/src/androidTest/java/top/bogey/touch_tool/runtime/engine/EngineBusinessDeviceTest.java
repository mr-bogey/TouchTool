package top.bogey.touch_tool.runtime.engine;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.file.CopyFileAction;
import top.bogey.touch_tool.bean.action.image.CropImageAction;
import top.bogey.touch_tool.bean.action.network.WebSocketCloseAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.normal.LoggerAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.point.TouchAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.string.ReadScreenTextAction;
import top.bogey.touch_tool.bean.action.task.SwitchTaskAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinTaskString;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 真机受控业务。只使用本次生成的图片、私有临时路径和未注册的任务、连接标识。 */
public class EngineBusinessDeviceTest {
    private long baseline;
    private boolean enabled;

    @Before public void setup() {
        Bench.require("engine");
        baseline = RustCore.activeHandles();
        enabled = true;
    }

    @After public void teardown() {
        if (!enabled) return;
        EngineOptions.configure(false);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(baseline, RustCore.activeHandles());
    }

    // 交给两个调度器完全相同的动作顺序，任何动作遗漏、重放或回退都必须失败。
    private Task execute(Task source, boolean rust) {
        EngineOptions.configure(rust);
        ManualStartAction start = (ManualStartAction) source.getActions().get(0);
        List<String> sequence = new ArrayList<>();
        TaskRunnable run = new TaskRunnable(source, start) {
            @Override public void addExecuteProgress(Action action) {
                sequence.add(action.getId());
                super.addExecuteProgress(action);
            }
        };
        run.setDebug(false);
        source.execute(run, start, success -> assertTrue(success));
        assertEquals(run.getExecutionFallback(), rust ? "RUST_VM" : "JAVA", run.getExecutionPath());
        assertFalse(run.isStopped());
        assertEquals(source.getActions().size() - 1, run.getProgress());
        assertEquals(run.getProgress(), sequence.size());
        for (int i = 0; i < sequence.size(); i++) assertEquals(source.getActions().get(i + 1).getId(), sequence.get(i));
        return run.getTask();
    }

    // 测试图只接执行出口，数据全部留在 Java 工作副本。
    private Task task(ExecuteAction... actions) throws Exception {
        Task task = Bench.chain(0, false);
        Pin output = ((ManualStartAction) task.getActions().get(0)).getExecutePin();
        for (ExecuteAction action : actions) {
            task.addAction(action);
            output.mutualAddLink(task, action.getInPin());
            output = action.getOutPin();
        }
        return task;
    }

    @Test public void fileAndLogExactlyOnce() throws Exception {
        Path root = Files.createTempDirectory(Bench.app.getCacheDir().toPath(), "adapter-");
        Path source = root.resolve("source"), target = root.resolve("target");
        CopyFileAction copy = new CopyFileAction();
        LoggerAction log = new LoggerAction();
        Task task = task(copy, log);
        try {
            copy.getPins().get(2).setValue(new PinString(source.toString()));
            copy.getPins().get(3).setValue(new PinString(target.toString()));
            log.getShowPin().setValue(new PinBoolean(false));
            log.getLogPin().setValue(new PinString("局部测试"));
            for (boolean rust : new boolean[]{false, true}) {
                for (boolean exists : new boolean[]{true, false}) {
                    LogSaver.getInstance().clearLog(task.getId());
                    Files.deleteIfExists(target);
                    byte[] payload = {1, 3, 5, 7};
                    if (exists) Files.write(source, payload);
                    else Files.deleteIfExists(source);
                    execute(task, rust);
                    assertEquals(exists, Files.exists(target));
                    if (exists) assertArrayEquals(payload, Files.readAllBytes(target));
                    var logs = LogSaver.getInstance().getLogSave(task.getId());
                    assertEquals(1, logs.getLogCount());
                    assertEquals("局部测试", logs.getLog("1").getLog());
                }
            }
        } finally {
            LogSaver.getInstance().clearLog(task.getId());
            Files.deleteIfExists(target);
            Files.deleteIfExists(source);
            Files.deleteIfExists(root);
        }
    }

    @Test public void emptyServiceAndMissingTargets() throws Exception {
        assertNull("只允许隔离包未连接服务时运行", MainApplication.getInstance().getService());
        SwitchTaskAction toggle = new SwitchTaskAction();
        WebSocketCloseAction close = new WebSocketCloseAction();
        ReadScreenTextAction text = new ReadScreenTextAction();
        Task task = task(toggle, close, text);
        toggle.getPins().get(2).getValue(PinTaskString.class).setValue(task.getId());
        close.getPins().get(2).setValue(new PinString(task.getId()));
        assertNull(toggle.getTask());
        // 无服务时须清除旧输出。显示文本和底层可空值分别核对，底层以同一任务的 Java 结果为准。
        text.getPins().get(2).getValue(PinString.class).setValue("旧值");
        String reference = null;
        for (boolean rust : new boolean[]{false, true}) {
            Task copy = execute(task, rust);
            PinString value = copy.getAction(text.getId()).getPins().get(2).getValue(PinString.class);
            assertEquals("", value.toString());
            if (rust) assertEquals(reference, value.getValue());
            else reference = value.getValue();
            assertEquals("旧值", text.getPins().get(2).getValue(PinString.class).getValue());
            assertNull(toggle.getTask());
        }
    }

    // 以屏幕不可用替身拦住触摸入口，不生成或派发任何手势。失败后不能再次尝试也不能运行后继。
    @Test public void touchRejectedBeforeInjection() throws Exception {
        TouchAction touch = new TouchAction();
        Task task = task(touch, new DelayAction());
        ManualStartAction entry = (ManualStartAction) task.getActions().get(0);
        for (boolean rust : new boolean[]{false, true}) {
            EngineOptions.configure(rust);
            int[] attempts = {0};
            TaskRunnable run = new TaskRunnable(task, entry) {
                @Override public int requireDisplay() {
                    attempts[0]++;
                    throw new IllegalStateException("屏幕替身不可用");
                }
            };
            run.setDebug(false);
            var error = assertThrows(IllegalStateException.class,
                    () -> task.execute(run, entry, success -> assertTrue(success)));
            assertEquals(rust ? "RUST_VM" : "JAVA", run.getExecutionPath());
            if (rust) assertTrue(error.getMessage().contains(touch.getId()));
            assertEquals("屏幕替身不可用", (rust ? error.getCause() : error).getMessage());
            assertEquals(1, attempts[0]);
            assertEquals(1, run.getProgress());
        }
    }

    @Test public void localCropAndOffset() throws Exception {
        CropImageAction crop = new CropImageAction();
        Task task = task(crop);
        Bitmap template = Bitmap.createBitmap(24, 18, Bitmap.Config.ARGB_8888);
        try {
            template.eraseColor(Color.GREEN);
            crop.getPins().get(2).getValue(PinImage.class).setImage(template);
            crop.getPins().get(3).getValue(PinArea.class).setValue(new Rect(2, 4, 10, 12));
            for (boolean rust : new boolean[]{false, true}) {
                Task copy = execute(task, rust);
                List<Pin> pins = copy.getAction(crop.getId()).getPins();
                Bitmap result = pins.get(4).getValue(PinImage.class).getImage();
                assertNotNull(result);
                try {
                    assertEquals(8, result.getWidth());
                    assertEquals(8, result.getHeight());
                    assertTrue(Color.green(result.getPixel(4, 4)) > 245);
                    var offset = pins.get(5).getValue(PinPoint.class).getValue();
                    assertEquals(2, offset.x);
                    assertEquals(4, offset.y);
                } finally {
                    if (result != template) result.recycle();
                }
                assertFalse(template.isRecycled());
            }
        } finally {
            template.recycle();
        }
    }
}
