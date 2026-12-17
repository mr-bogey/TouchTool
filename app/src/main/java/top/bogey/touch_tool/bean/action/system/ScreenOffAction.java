package top.bogey.touch_tool.bean.action.system;

import android.os.Build;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.utils.AppLog;

/**
 * 熄屏卡：与「开关屏幕」的区别是能只熄屏不锁屏（亮屏回到原界面），供倒立息屏这类场景使用。
 * 三档模式：自动（优先 root 只熄屏，失败降级无障碍锁屏）、只熄屏（仅 root）、强制锁屏（仅无障碍）。
 */
public class ScreenOffAction extends ExecuteAction {
    // KEYCODE_SLEEP：只熄屏不锁屏，需要 root 或 Shizuku
    private final static String CMD_SLEEP = "input keyevent 223";
    private final static int MODE_AUTO = 0;
    private final static int MODE_SLEEP_ONLY = 1;
    private final static int MODE_LOCK = 2;

    private final transient Pin modePin = new NotLinkAblePin(new PinSingleSelect(R.array.screen_off_mode), R.string.screen_off_action_mode);
    private final transient Pin resultPin = new Pin(new PinBoolean(), R.string.screen_off_action_result, true);

    public ScreenOffAction() {
        super(ActionType.SCREEN_OFF);
        addPins(modePin, resultPin);
    }

    public ScreenOffAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(modePin, resultPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        int mode = Math.clamp(modePin.getValue(PinSingleSelect.class).getIndex(), 0, 2);
        boolean success = switch (mode) {
            case MODE_SLEEP_ONLY -> sleepBySuperUser();
            case MODE_LOCK -> lockByAccessibility();
            default -> sleepBySuperUser() || lockByAccessibility();
        };
        resultPin.getValue(PinBoolean.class).setValue(success);
        executeNext(runnable, outPin);
    }

    // 只熄屏：走 root/Shizuku 的 input keyevent 223
    private boolean sleepBySuperUser() {
        ISuperUser superUser = SuperUser.getInstance();
        if (superUser == null || !superUser.isValid()) return false;
        try {
            CmdResult result = superUser.runCommand(CMD_SLEEP, 5);
            return result != null && result.getResult();
        } catch (Throwable e) {
            AppLog.e("熄屏", "root 通道执行失败", e);
            return false;
        }
    }

    // 锁屏：无障碍全局动作，API 28 起可用
    private boolean lockByAccessibility() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false;
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null || !service.isEnabled()) return false;
        try {
            return service.performGlobalAction(MainAccessibilityService.GLOBAL_ACTION_LOCK_SCREEN);
        } catch (Throwable e) {
            AppLog.e("熄屏", "无障碍锁屏失败", e);
            return false;
        }
    }
}
