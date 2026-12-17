package top.bogey.touch_tool.bean.action.system;

import android.os.Build;
import android.view.Display;
import android.view.KeyEvent;
import android.widget.Toast;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;

public class SystemKeyAction extends ExecuteAction {
    private final transient Pin keyPin = new Pin(new PinSingleSelect(R.array.system_key), R.string.system_key_action_key);

    public SystemKeyAction() {
        super(ActionType.SYSTEM_KEY);
        addPin(keyPin);
    }

    public SystemKeyAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPin(keyPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinSingleSelect key = getPinValue(runnable, keyPin);
        MainAccessibilityService service = MainApplication.getInstance().getService();
        int displayId = runnable.requireDisplay();

        // 虚拟屏：系统按键按焦点窗口路由、不认事件上的 displayId，走特权通道的 input -d
        if (displayId != Display.DEFAULT_DISPLAY) {
            int keyCode = switch (key.getIndex()) {
                case 0 -> KeyEvent.KEYCODE_BACK;
                case 1 -> KeyEvent.KEYCODE_HOME;
                case 2 -> KeyEvent.KEYCODE_APP_SWITCH;
                default -> -1;
            };
            if (keyCode > 0) {
                if (!runnable.injectDisplayKey(keyCode).ok) {
                    runnable.addLog("虚拟屏按键注入失败，已跳过：" + keyCode);
                }
                executeNext(runnable, outPin);
                return;
            }
            // 通知栏/快捷设置/锁屏/截图这类系统级动作没有可定向的按键，仍按全局动作处理
        }

        switch (key.getIndex()) {
            case 0 -> service.performGlobalAction(MainAccessibilityService.GLOBAL_ACTION_BACK);
            case 1 -> service.performGlobalAction(MainAccessibilityService.GLOBAL_ACTION_HOME);
            case 2 -> service.performGlobalAction(MainAccessibilityService.GLOBAL_ACTION_RECENTS);
            case 3 -> service.performGlobalAction(MainAccessibilityService.GLOBAL_ACTION_NOTIFICATIONS);
            case 4 -> service.performGlobalAction(MainAccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS);
            case 5 -> service.performGlobalAction(MainAccessibilityService.GLOBAL_ACTION_POWER_DIALOG);
            case 6 -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) service.performGlobalAction(MainAccessibilityService.GLOBAL_ACTION_LOCK_SCREEN);
                else Toast.makeText(service, R.string.device_not_support_lock, Toast.LENGTH_SHORT).show();
            }
            case 7 -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) service.performGlobalAction(MainAccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT);
                else Toast.makeText(service, R.string.device_not_support_snap, Toast.LENGTH_SHORT).show();
            }
        }
        executeNext(runnable, outPin);
    }
}
