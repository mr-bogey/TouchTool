package top.bogey.touch_tool.bean.action.system;

import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.runtime.adapter.BusinessAction;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.MagicText;

public class SendToastAction extends ExecuteAction implements BusinessAction {
    private final transient Pin contentPin = new Pin(new PinString(), R.string.send_toast_action_content);
    private final transient Pin lengthPin = new Pin(new PinSingleSelect(R.array.toast_length_type), R.string.send_toast_action_duration, false, false, true);

    public SendToastAction() {
        super(ActionType.SEND_TOAST);
        addPins(contentPin, lengthPin);
    }

    public SendToastAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(contentPin, lengthPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        executeNext(runnable, perform(runnable));
    }

    // 业务只返回出口，避免原生调度时再次递归执行后继卡片。
    @Override
    public Pin perform(TaskRunnable runnable) {
        PinObject content = getPinValue(runnable, contentPin);
        PinSingleSelect length = getPinValue(runnable, lengthPin);

        // 魔法文本：Toast 文本里的 {变量名} 替换为变量当前值
        String text = MagicText.resolve(runnable.getTask(), content.toString());
        // 短/长即系统 Toast 的 LENGTH_SHORT/LENGTH_LONG
        int duration = length.getIndex();
        // Toast 必须在有窗口的线程上显示，任务线程里切回主线程再弹
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(MainApplication.getInstance(), text, duration).show());
        return outPin;
    }
}
