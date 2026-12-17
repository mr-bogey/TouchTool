package top.bogey.touch_tool.bean.action.app;

import android.view.Display;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.FindExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_application.PinApplication;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.DisplayCapability;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.service.display.WindowTaskInfo;

// 等待应用进入小窗（P3）：目标应用以系统小窗（freeform）出现时走「是」，超时走「否」。
// 不依赖全局检测器，任务线程按间隔查询一次窗口模式（服务端有 1 秒 dumpsys 缓存）。
public class WaitFreeformAction extends FindExecuteAction {
    private final transient Pin appPin = new Pin(new PinApplication(PinSubType.SINGLE_APP),
            R.string.wait_freeform_action_app);

    public WaitFreeformAction() {
        super(ActionType.WAIT_FREEFORM);
        addPin(appPin);
    }

    public WaitFreeformAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPin(appPin);
    }

    @Override
    public boolean find(TaskRunnable runnable) {
        PinApplication app = getPinValue(runnable, appPin);
        String packageName = app == null ? null : app.getPackageName();
        if (packageName == null || packageName.isEmpty()) return false;
        try {
            IDisplayService service = DisplayCapability.displayService();
            if (service == null) return false;
            WindowTaskInfo info = service.topWindowTask(Display.DEFAULT_DISPLAY);
            return info != null && info.isFreeform() && packageName.equals(info.packageName);
        } catch (Throwable e) {
            return false;
        }
    }
}
