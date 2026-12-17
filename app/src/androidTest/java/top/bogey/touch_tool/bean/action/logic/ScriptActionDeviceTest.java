package top.bogey.touch_tool.bean.action.logic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;

// 真机执行契约（C2）：ScriptAction 在 ART 上走 Rhino 解释器，结果/错误针脚按约定写入
@RunWith(AndroidJUnit4.class)
public class ScriptActionDeviceTest {
    private ScriptAction prepare(String script) {
        assertNotNull(ApplicationProvider.getApplicationContext());
        assertNotNull(MainApplication.getInstance());

        Task task = new Task();
        task.setTitle("script-device-test");
        ManualStartAction start = new ManualStartAction();
        task.addAction(start);
        ScriptAction action = new ScriptAction();
        task.addAction(action);
        action.getScriptPin().getValue(PinString.class).setValue(script);

        TaskRunnable runnable = new TaskRunnable(task, start);
        action.execute(runnable, action.getInPin());
        return action;
    }

    // 正常 return：结果写返回值，错误针脚为空
    @Test
    public void scriptResultIsWrittenOnDevice() {
        ScriptAction action = prepare("const a = 20; return String(a + 22);");
        assertEquals("42", action.getResultPin().getValue(PinString.class).getValue());
        assertEquals("", action.getErrorPin().getValue(PinString.class).getValue());
    }

    // 运行错误：错误针脚非空，结果针脚清空
    @Test
    public void scriptErrorIsWrittenOnDevice() {
        ScriptAction action = prepare("return missingVariable;");
        assertEquals("", action.getResultPin().getValue(PinString.class).getValue());
        assertNotNull(action.getErrorPin().getValue(PinString.class).getValue());
        assertTrue(action.getErrorPin().getValue(PinString.class).getValue().contains("missingVariable"));
    }

    // 停止标志：已停止的任务不再写结果针脚
    @Test
    public void stoppedTaskSkipsResultPins() {
        Task task = new Task();
        task.setTitle("script-device-test");
        ManualStartAction start = new ManualStartAction();
        task.addAction(start);
        ScriptAction action = new ScriptAction();
        task.addAction(action);
        action.getScriptPin().getValue(PinString.class).setValue("return 'should-not-write';");

        TaskRunnable runnable = new TaskRunnable(task, start);
        runnable.stop();
        action.execute(runnable, action.getInPin());
        assertNull(action.getResultPin().getValue(PinString.class).getValue());
    }
}
