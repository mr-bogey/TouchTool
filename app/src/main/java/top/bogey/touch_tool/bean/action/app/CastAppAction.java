package top.bogey.touch_tool.bean.action.app;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_application.PinApplication;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.DisplayFailureReason;
import top.bogey.touch_tool.service.display.DisplayKeepAlivePolicy;
import top.bogey.touch_tool.service.display.IDisplayService;

// 「应用流转」入口（F1）：把某个 App 投到虚拟屏并保持运行（屏按「保留到空闲」策略留池），
// 任务结束后可用「移动应用到屏幕」指定同一应用召回原任务。
public class CastAppAction extends ExecuteAction {
    private final transient Pin appPin = new Pin(new PinApplication(PinSubType.SINGLE_APP), R.string.pin_app);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public CastAppAction() {
        super(ActionType.CAST_APP);
        addPins(appPin, elsePin);
    }

    public CastAppAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(appPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinApplication app = getPinValue(runnable, appPin);
        String packageName = app == null ? null : app.getPackageName();
        if (packageName == null || packageName.isEmpty()) {
            runnable.addLog("应用流转失败：未选择应用");
            executeNext(runnable, elsePin);
            return;
        }
        IDisplayService service = top.bogey.touch_tool.service.display.DisplayCapability.displayService();
        if (service == null) {
            runnable.recordDisplayFailure(DisplayFailureReason.NO_CHANNEL, "需要 Root 或 Shizuku 特权通道");
            runnable.addLog("应用流转失败：需要 Root 或 Shizuku 特权通道");
            executeNext(runnable, elsePin);
            return;
        }
        // 启动并确认落点后才切换运行屏，失败由运行器归还临时屏。
        int[] confirmedId = {-1};
        boolean started = runnable.transitionToVirtualDisplay(DisplayKeepAlivePolicy.keepUntilIdle(), packageName, displayId -> {
            int code = service.startApp(displayId, packageName);
            if (code == IDisplayService.START_OK) {
                confirmedId[0] = runnable.confirmedTaskId(service, displayId, packageName);
                if (confirmedId[0] > 0) return true;
            }
            runnable.recordDisplayFailure(code == IDisplayService.START_OK ? DisplayFailureReason.CREATE_FAILED
                    : DisplayFailureReason.fromStartCode(code), packageName);
            runnable.addLog("应用流转失败：目标应用未在虚拟屏确认，启动结果=" + code);
            return false;
        });
        if (!started) {
            executeNext(runnable, elsePin);
            return;
        }
        runnable.trackDisplayApp(packageName, confirmedId[0]);
        runnable.applyDisplayRotation(packageName, null);
        runnable.probeRenderState(packageName);
        runnable.addLog("已把 " + packageName + " 投到虚拟屏 displayId=" + runnable.getDisplayId()
                + "，任务结束后保留到空闲，可用「移动应用到屏幕」指定该应用召回主屏");
        executeNext(runnable, outPin);
    }
}
