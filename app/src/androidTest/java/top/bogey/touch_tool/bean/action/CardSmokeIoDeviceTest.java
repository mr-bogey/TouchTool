package top.bogey.touch_tool.bean.action;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.graphics.Point;
import android.graphics.Rect;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.area.AreaOffsetAction;
import top.bogey.touch_tool.bean.action.bool.BooleanNotAction;
import top.bogey.touch_tool.bean.action.file.DeleteFileAction;
import top.bogey.touch_tool.bean.action.file.FileExistsAction;
import top.bogey.touch_tool.bean.action.file.ReadFileAction;
import top.bogey.touch_tool.bean.action.file.WriteFileAction;
import top.bogey.touch_tool.bean.action.parent.CalculateAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.point.PointOffsetAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.system.GetBatteryStatusAction;
import top.bogey.touch_tool.bean.action.system.GetDateAction;
import top.bogey.touch_tool.bean.action.system.GetTimeAction;
import top.bogey.touch_tool.bean.action.system.WriteToClipboardAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;

// 卡片冒烟（I/O 与设备）：文件、剪贴板、日期时间、电量、布尔、坐标/区域运算
@RunWith(AndroidJUnit4.class)
public class CardSmokeIoDeviceTest {
    private TaskRunnable runnable() {
        assertNotNull(ApplicationProvider.getApplicationContext());
        assertNotNull(MainApplication.getInstance());
        Task task = new Task();
        task.setTitle("card-smoke-io-test");
        ManualStartAction start = new ManualStartAction();
        task.addAction(start);
        return new TaskRunnable(task, start);
    }

    private static Pin input(Action action, Class<? extends PinBase> type, int index) {
        int found = 0;
        for (Pin pin : action.getPins()) {
            if (!pin.isOut() && type.isInstance(pin.getValue())) {
                if (found++ == index) return pin;
            }
        }
        throw new AssertionError("缺少输入针脚 " + type.getSimpleName() + "#" + index + " @ " + action.getType());
    }

    private static Pin output(Action action, Class<? extends PinBase> type, int index) {
        int found = 0;
        for (Pin pin : action.getPins()) {
            if (pin.isOut() && type.isInstance(pin.getValue())) {
                if (found++ == index) return pin;
            }
        }
        throw new AssertionError("缺少输出针脚 " + type.getSimpleName() + "#" + index + " @ " + action.getType());
    }

    private static void calculate(Action action, TaskRunnable runnable) {
        if (!(action instanceof CalculateAction)) throw new AssertionError("不是计算卡：" + action.getType());
        action.calculate(runnable, null);
    }

    private static void execute(Action action, TaskRunnable runnable) {
        if (!(action instanceof ExecuteAction executeAction)) throw new AssertionError("不是执行卡：" + action.getType());
        action.execute(runnable, executeAction.getInPin());
    }

    @Test
    public void fileCardsRoundTrip() {
        TaskRunnable runnable = runnable();
        File file = new File(MainApplication.getInstance().getCacheDir(), "smoke-card.txt");
        if (file.exists()) file.delete();

        WriteFileAction write = new WriteFileAction();
        input(write, PinString.class, 0).setValue(new PinString(file.getAbsolutePath()));
        input(write, PinString.class, 1).setValue(new PinString("hello-card"));
        execute(write, runnable);

        FileExistsAction exists = new FileExistsAction();
        input(exists, PinString.class, 0).setValue(new PinString(file.getAbsolutePath()));
        calculate(exists, runnable);
        assertTrue(output(exists, PinBoolean.class, 0).getValue(PinBoolean.class).getValue());

        ReadFileAction read = new ReadFileAction();
        input(read, PinString.class, 0).setValue(new PinString(file.getAbsolutePath()));
        calculate(read, runnable);
        assertEquals("hello-card", output(read, PinString.class, 0).getValue(PinString.class).getValue());

        DeleteFileAction delete = new DeleteFileAction();
        input(delete, PinString.class, 0).setValue(new PinString(file.getAbsolutePath()));
        execute(delete, runnable);
        assertFalse(file.exists());
    }

    @Test
    public void clipboardWriteCard() {
        TaskRunnable runnable = runnable();
        WriteToClipboardAction write = new WriteToClipboardAction();
        input(write, PinString.class, 0).setValue(new PinString("smoke-clip"));
        execute(write, runnable);
        // 读剪贴板卡依赖保活悬浮窗拿到焦点（Android 10+ 限制），无悬浮窗时按设计返回 null，这里只测写入不崩
    }

    @Test
    public void dateTimeBatteryCards() {
        TaskRunnable runnable = runnable();

        GetDateAction date = new GetDateAction();
        calculate(date, runnable);
        int year = output(date, PinInteger.class, 0).getValue(PinInteger.class).getValue();
        assertTrue("year=" + year, year >= 2020 && year <= 2100);

        GetTimeAction time = new GetTimeAction();
        calculate(time, runnable);
        int hour = output(time, PinInteger.class, 0).getValue(PinInteger.class).getValue();
        assertTrue("hour=" + hour, hour >= 0 && hour <= 23);

        GetBatteryStatusAction battery = new GetBatteryStatusAction();
        calculate(battery, runnable);
        Pin percent = null;
        for (Pin pin : battery.getPins()) {
            if (pin.isOut() && pin.getValue() instanceof PinInteger) {
                percent = pin;
                break;
            }
        }
        assertNotNull(percent);
        int value = percent.getValue(PinInteger.class).getValue();
        assertTrue("battery=" + value, value >= 0 && value <= 100);
    }

    @Test
    public void booleanPointAreaCards() {
        TaskRunnable runnable = runnable();

        BooleanNotAction not = new BooleanNotAction();
        input(not, PinBoolean.class, 0).setValue(new PinBoolean(true));
        calculate(not, runnable);
        assertFalse(output(not, PinBoolean.class, 0).getValue(PinBoolean.class).getValue());

        PointOffsetAction point = new PointOffsetAction();
        input(point, PinPoint.class, 0).setValue(new PinPoint(100, 200));
        input(point, PinPoint.class, 1).setValue(new PinPoint(50, 60));
        calculate(point, runnable);
        Point moved = output(point, PinPoint.class, 0).getValue(PinPoint.class).getValue();
        assertEquals(150, moved.x);
        assertEquals(260, moved.y);

        AreaOffsetAction area = new AreaOffsetAction();
        input(area, PinArea.class, 0).setValue(new PinArea(new Rect(0, 0, 100, 100)));
        input(area, PinPoint.class, 0).setValue(new PinPoint(10, 20));
        calculate(area, runnable);
        Rect shifted = output(area, PinArea.class, 0).getValue(PinArea.class).getValue();
        assertEquals(10, shifted.left);
        assertEquals(20, shifted.top);
        assertEquals(110, shifted.right);
        assertEquals(120, shifted.bottom);
    }
}
