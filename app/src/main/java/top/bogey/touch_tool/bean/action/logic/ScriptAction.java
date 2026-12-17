package top.bogey.touch_tool.bean.action.logic;

import com.google.gson.JsonObject;

import java.util.Map;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.parent.SyncAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.script.api.ScriptApi;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.script.ScriptEngineHost;

// 脚本卡（C2）：Rhino 沙箱执行 JavaScript，指令计数 + 截止时间 + 停止标志三重上限；
// 脚本在任务线程同步执行（动作本来就不在主线程），用 return 产出结果，失败走「未达成」
public class ScriptAction extends ExecuteAction implements SyncAction {
    private final transient Pin scriptPin = new Pin(new PinString(), R.string.script_action_script);
    private final transient Pin timeoutPin = new Pin(new PinInteger(3), R.string.script_action_timeout, false, false, true);
    private final transient Pin resultPin = new Pin(new PinString(), R.string.script_action_result, true);
    private final transient Pin errorPin = new Pin(new PinString(), R.string.script_action_error_pin, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public ScriptAction() {
        super(ActionType.SCRIPT);
        addPins(scriptPin, timeoutPin, resultPin, errorPin, elsePin);
    }

    public ScriptAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(scriptPin, timeoutPin, resultPin, errorPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinString script = getPinValue(runnable, scriptPin);
        PinInteger timeout = getPinValue(runnable, timeoutPin);

        long timeoutMs = Math.max(timeout.intValue(), 1) * 1000L;
        long deadline = System.currentTimeMillis() + timeoutMs;

        // 同步执行：任务线程本来就不是主线程，Rhino 的解释器 + 指令观察器足以响应超时与停止，
        // 不再另起线程等待，避免「脚本已结束、任务线程才进入暂停」的竞态
        ScriptEngineHost.Result result;
        try {
            ScriptApi api = new ScriptApi(runnable, deadline, runnable::isCurrentInterrupt);
            result = ScriptEngineHost.executeFunction(script.getValue(), Map.of("api", api), timeoutMs, runnable::isCurrentInterrupt);
        } catch (Throwable e) {
            result = new ScriptEngineHost.Result(null, String.valueOf(e));
        }

        // 任务被停止直接返回：不写结果针脚
        if (runnable.isCurrentInterrupt()) return;

        if (result == null) {
            resultPin.getValue(PinString.class).setValue("");
            errorPin.getValue(PinString.class).setValue("脚本执行结果为空");
            runnable.addLog(MainApplication.getInstance().getString(R.string.script_action_error, "脚本执行结果为空"));
            executeNext(runnable, elsePin);
            return;
        }

        resultPin.getValue(PinString.class).setValue(result.value == null ? "" : result.value);
        errorPin.getValue(PinString.class).setValue(result.error == null ? "" : result.error);
        if (result.success()) {
            executeNext(runnable, outPin);
        } else {
            runnable.addLog(MainApplication.getInstance().getString(R.string.script_action_error, result.error));
            executeNext(runnable, elsePin);
        }
    }

    // 供卡片控件识别脚本针脚并打开专用编辑器
    public Pin getScriptPin() {
        return scriptPin;
    }

    public Pin getResultPin() {
        return resultPin;
    }

    public Pin getErrorPin() {
        return errorPin;
    }

    public Pin getElsePin() {
        return elsePin;
    }

    @Override
    public void sync(Task context) {
        // 暂无需要同步的配置项
    }
}
