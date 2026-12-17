package top.bogey.touch_tool.bean.action.start;

import android.app.KeyguardManager;
import android.content.Context;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Arrays;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.sensor.InvertConfig;
import top.bogey.touch_tool.utils.sensor.InvertDetector;

/**
 * 倒立开始卡：姿态判定由 MonitorService 完成——按每张启用卡片的判定参数（角度档、释放滞回、
 * 持续确认、亮屏快判窗口与熔断）各跑一条规则，命中后带参数签名上报；
 * 这里只按本卡参数做过滤（参数签名、生效范围、亮屏时是否复判），通过后启动任务。
 * 本卡不执行任何息屏动作，息屏交给蓝图里的「熄屏」卡。
 */
public class InvertStartAction extends StartAction {
    // 这些参数都要在 ready() 里按存储值过滤，不能用连线值，所以全部不可连线
    private final transient Pin anglePin = new NotLinkAblePin(new PinSingleSelect(R.array.invert_angle, InvertDetector.DEFAULT_ANGLE_INDEX), R.string.invert_start_action_angle);
    private final transient Pin scopePin = new NotLinkAblePin(new PinBoolean(true), R.string.invert_start_action_scope);
    private final transient Pin wakePin = new NotLinkAblePin(new PinBoolean(true), R.string.invert_start_action_wake);
    private final transient Pin releasePin = new NotLinkAblePin(new PinInteger(InvertConfig.DEFAULT_RELEASE_DEG), R.string.invert_start_action_release);
    private final transient Pin dwellPin = new NotLinkAblePin(new PinInteger(InvertConfig.DEFAULT_DWELL_MS), R.string.invert_start_action_dwell);
    private final transient Pin quickWindowPin = new NotLinkAblePin(new PinInteger(InvertConfig.DEFAULT_QUICK_WINDOW_MS), R.string.invert_start_action_quick_window);
    private final transient Pin fuseWindowPin = new NotLinkAblePin(new PinInteger(InvertConfig.DEFAULT_FUSE_WINDOW_MS / 1000), R.string.invert_start_action_fuse_window);
    private final transient Pin fuseCountPin = new NotLinkAblePin(new PinInteger(InvertConfig.DEFAULT_FUSE_COUNT), R.string.invert_start_action_fuse_count);
    private final transient Pin fusePausePin = new NotLinkAblePin(new PinInteger(InvertConfig.DEFAULT_FUSE_PAUSE_MS / 1000), R.string.invert_start_action_fuse_pause);
    private final transient Pin angleValuePin = new Pin(new PinFloat(), R.string.invert_start_action_angle_value, true);

    public InvertStartAction() {
        super(ActionType.INVERT_START);
        addPins(anglePin, scopePin, wakePin, releasePin, dwellPin, quickWindowPin, fuseWindowPin, fuseCountPin, fusePausePin, angleValuePin);
    }

    public InvertStartAction(JsonObject jsonObject) {
        super(jsonObject);
        // 老任务没有后加的判定参数针脚，按默认值补齐（不同类针脚不占用待恢复队首，既有针脚值不受影响）
        reAddPins(anglePin, scopePin, wakePin, releasePin, dwellPin, quickWindowPin, fuseWindowPin, fuseCountPin, fusePausePin, angleValuePin);
        // 老任务存档里带的是旧档位文案（选项随针脚一起序列化），按原下标换成当前文案
        refreshAngleOptions();
    }

    private void refreshAngleOptions() {
        PinSingleSelect select = anglePin.getValue(PinSingleSelect.class);
        int index = select.getIndex();
        select.setOptions(new ArrayList<>(Arrays.asList(MainApplication.getInstance().getResources().getStringArray(R.array.invert_angle))));
        select.setIndex(index);
    }

    @Override
    public boolean ready() {
        TaskInfoSummary.InvertInfo info = TaskInfoSummary.getInstance().getInvertInfo();
        if (info == null) return false;
        InvertConfig config = getInvertConfig();
        // 只响应按本卡参数判定出的事件：参数不同的事件只属于别的卡片
        if (!config.signature().equals(info.signature())) return false;
        // 亮屏快判触发时，没勾「亮屏时立即复判」的任务不响应
        if (info.fromScreenOn() && !wakePin.getValue(PinBoolean.class).getValue()) return false;
        // 角度档过滤：上报值要落在本档的倒立带内（防档位上报与过滤不一致）
        if (!info.inBand(config.triggerDeg())) return false;
        return inScope();
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        TaskInfoSummary.InvertInfo info = TaskInfoSummary.getInstance().getInvertInfo();
        // 输出本次触发的偏离角（0=完全倒立），便于日志与后续条件使用
        angleValuePin.getValue(PinFloat.class).setValue(info == null ? 0f : info.deviationDegrees());
        executeNext(runnable, executePin);
    }

    // 本卡的判定参数：熔断窗口/暂停在卡上按秒填写，换算成毫秒后由 InvertConfig 统一夹紧，
    // 保证卡片与监控服务对同一组针脚值算出同一个签名
    public InvertConfig getInvertConfig() {
        return new InvertConfig(
                getAngleIndex(),
                intValue(releasePin),
                intValue(dwellPin),
                intValue(quickWindowPin),
                secondsToMillis(intValue(fuseWindowPin), InvertConfig.MAX_FUSE_WINDOW_MS),
                intValue(fuseCountPin),
                secondsToMillis(intValue(fusePausePin), InvertConfig.MAX_FUSE_PAUSE_MS));
    }

    private int getAngleIndex() {
        return Math.clamp(anglePin.getValue(PinSingleSelect.class).getIndex(), 0, InvertDetector.ANGLE_DEGREES.length - 1);
    }

    private static int intValue(Pin pin) {
        PinInteger integer = pin.getValue(PinInteger.class);
        Integer value = integer == null ? null : integer.getValue();
        return value == null ? 0 : value;
    }

    private static int secondsToMillis(int seconds, int maxMillis) {
        return Math.clamp(seconds, 0, maxMillis / 1000) * 1000;
    }

    // 生效范围：勾选「仅桌面与锁屏」时，只在锁屏或桌面触发
    private boolean inScope() {
        if (!scopePin.getValue(PinBoolean.class).getValue()) return true;
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null) return false;
        KeyguardManager keyguard = (KeyguardManager) service.getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguard != null && keyguard.isKeyguardLocked()) return true;
        TaskInfoSummary summary = TaskInfoSummary.getInstance();
        TaskInfoSummary.PackageActivity activity = summary.getPackageActivity();
        return activity != null && summary.isLauncherApp(activity.packageName());
    }
}
