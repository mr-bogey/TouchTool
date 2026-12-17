package top.bogey.touch_tool.bean.action.start;

import android.app.KeyguardManager;
import android.content.Context;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.MonitorService;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.sensor.FlipDetector;

/**
 * 传感器开始动作：摇一摇/翻转/接近/光线。类型码用 MonitorService 的 SENSOR_* 常量，与类型下拉逐位对应。
 * 翻转按「翻转方向」下拉过滤，方向掩码由 FlipDetector 随事件带出；
 * 其它类型按阈值过滤，服务端只做更低的上报门槛，判定权在这里。
 */
public class SensorStartAction extends StartAction {
    private final transient Pin typePin = new NotLinkAblePin(new PinSingleSelect(R.array.sensor_type), R.string.sensor_start_action_type);
    // 仅「翻转」类型显示，其余类型隐藏但保留取值
    private final transient Pin directionPin = new FlipDirectionPin(new PinSingleSelect(R.array.sensor_flip_direction, 2), R.string.sensor_start_action_direction);
    private final transient Pin thresholdPin = new ThresholdPin();
    private final transient Pin valuePin = new Pin(new PinFloat(), R.string.sensor_start_action_value, true);
    // 默认 false，保持「任何界面都能触发」的既有行为；放在浮点针脚之后，老任务恢复时不会抢占已取值
    private final transient Pin scopePin = new NotLinkAblePin(new PinBoolean(false), R.string.sensor_start_action_scope);

    public SensorStartAction() {
        super(ActionType.SENSOR_START);
        addPins(typePin, directionPin, thresholdPin, valuePin, scopePin);
    }

    public SensorStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(typePin, directionPin, thresholdPin, valuePin, scopePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        // 优先用触发时的事件快照：ready() 在主线程、execute() 在线程池，中间可能夹进别的传感器事件
        TaskInfoSummary.SensorInfo info = runnable.getSensorInfo();
        if (info == null) info = TaskInfoSummary.getInstance().getSensorInfo();
        if (info == null) return;

        valuePin.getValue(PinFloat.class).setValue(displayValue(info));
        executeNext(runnable, executePin);
    }

    @Override
    public boolean ready() {
        TaskInfoSummary.SensorInfo info = TaskInfoSummary.getInstance().getSensorInfo();
        if (info == null) return false;

        int type = typePin.getValue(PinSingleSelect.class).getIndex();
        if (type != info.type()) return false;
        if (!inScope()) return false;

        // 翻转按所选方向过滤，不受阈值影响
        if (type == MonitorService.SENSOR_FLIP) return (info.direction() & getFlipDirectionMask()) != 0;

        // 其它类型按阈值；阈值留空（<=0）时用各类型的默认业务阈值
        float threshold = thresholdPin.getValue(PinFloat.class).getValue();
        return switch (type) {
            case MonitorService.SENSOR_SHAKE ->
                    info.value() >= (threshold > 0 ? threshold : MonitorService.DEFAULT_SHAKE_THRESHOLD);
            // 接近上报的是测到的距离（越近越小），所以是「小于等于」阈值
            case MonitorService.SENSOR_PROXIMITY ->
                    info.value() <= (threshold > 0 ? threshold : MonitorService.DEFAULT_PROXIMITY_THRESHOLD);
            case MonitorService.SENSOR_LIGHT ->
                    info.value() >= (threshold > 0 ? threshold : MonitorService.DEFAULT_LIGHT_THRESHOLD);
            default -> false;
        };
    }

    // 输出针脚：摇一摇给模长、光线给 lux、接近给距离、翻转给方向掩码（与 FlipDetector 的位一致）
    private float displayValue(TaskInfoSummary.SensorInfo info) {
        if (info.type() != MonitorService.SENSOR_FLIP) return info.value();
        return info.direction();
    }

    // 生效范围：勾选后只在桌面与锁屏触发，避免应用内误触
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

    // 翻转方向掩码：下拉索引（0 朝上→朝下、1 朝下→朝上、2 任意→朝下）与 FlipDetector 的方向位对应
    private int getFlipDirectionMask() {
        return switch (directionPin.getValue(PinSingleSelect.class).getIndex()) {
            case 0 -> FlipDetector.UP_TO_DOWN;
            case 1 -> FlipDetector.DOWN_TO_UP;
            default -> FlipDetector.ANY_TO_DOWN;
        };
    }

    private boolean isFlipType() {
        return typePin.getValue(PinSingleSelect.class).getIndex() == MonitorService.SENSOR_FLIP;
    }

    // 方向针脚只在翻转类型下显示：类型下拉变更会经 onPinChanged 重新展开针脚视图
    private static class FlipDirectionPin extends NotLinkAblePin {
        public FlipDirectionPin(PinBase value, int titleId) {
            super(value, titleId);
        }

        @Override
        public boolean showAble(Task context) {
            Action action = context == null ? null : context.getAction(getOwnerId());
            return !(action instanceof SensorStartAction sensor) || sensor.isFlipType();
        }
    }

    // 阈值针脚：标题按当前类型带出默认值与生效下限，避免用户以为阈值只能调高（标题由 PinView.expand 刷新）
    private class ThresholdPin extends NotLinkAblePin {
        public ThresholdPin() {
            super(new PinFloat(), R.string.sensor_start_action_threshold, false, false, true);
        }

        @Override
        public String getTitle() {
            int res = switch (typePin.getValue(PinSingleSelect.class).getIndex()) {
                case MonitorService.SENSOR_SHAKE -> R.string.sensor_start_action_threshold_shake;
                case MonitorService.SENSOR_PROXIMITY -> R.string.sensor_start_action_threshold_proximity;
                case MonitorService.SENSOR_LIGHT -> R.string.sensor_start_action_threshold_light;
                default -> R.string.sensor_start_action_threshold_flip;
            };
            return MainApplication.getInstance().getString(res);
        }
    }
}
