package top.bogey.touch_tool.bean.action.app;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_application.PinApplication;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.runtime.adapter.BusinessAction;
import top.bogey.touch_tool.service.TaskRunnable;

// 运行中切屏（D2）：把当前虚拟屏上的应用任务挪回主屏，或把主屏上的目标应用收进虚拟屏。
// 成功后同步刷新 TaskRunnable.displayId（切回主屏会释放屏、切到虚拟屏会临时租屏）。
public class MoveAppDisplayAction extends ExecuteAction implements BusinessAction {
    private final transient Pin targetPin = new Pin(
            new PinSingleSelect(R.array.display_move_target), R.string.move_app_display_action_target);
    // 放在 appPin 之后、elsePin 之前：旧任务没有该针脚时按默认值补，
    // target/app 的已有值仍按类匹配恢复，不会因为新增单选针脚被抢走。
    private final transient Pin modePin = new Pin(
            new PinSingleSelect(R.array.display_move_mode), R.string.move_app_display_action_mode);
    private final transient Pin appPin = new Pin(new PinApplication(PinSubType.SINGLE_APP),
            R.string.move_app_display_action_app, false, false, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public MoveAppDisplayAction() {
        super(ActionType.MOVE_APP_DISPLAY);
        addPins(targetPin, appPin, modePin, elsePin);
    }

    public MoveAppDisplayAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(targetPin, appPin, modePin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        executeNext(runnable, perform(runnable));
    }

    // 业务只返回出口，避免原生调度时再次递归执行后继卡片。
    @Override
    public Pin perform(TaskRunnable runnable) {
        PinSingleSelect target = getPinValue(runnable, targetPin);
        PinSingleSelect mode = getPinValue(runnable, modePin);
        PinApplication app = getPinValue(runnable, appPin);
        String packageName = app == null ? null : app.getPackageName();
        boolean moved;
        if (target.getIndex() == 0) {
            // 0 接管（保持前台）/ 1 停放（恢复原应用）
            boolean park = mode != null && mode.getIndex() == 1;
            moved = runnable.moveAppToMainDisplay(packageName, park);
            runnable.addLog(moved
                    ? (park ? "已把应用停放到主屏" : "已把应用移到主屏")
                    : "移到主屏失败：当前通道不支持或没有目标任务");
        } else {
            moved = runnable.moveAppToVirtualDisplay(packageName);
            runnable.addLog(moved ? "已把应用移到虚拟屏" : "移到虚拟屏失败，检查特权通道与目标应用");
        }
        return moved ? outPin : elsePin;
    }
}
