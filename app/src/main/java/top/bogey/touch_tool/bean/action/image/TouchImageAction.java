package top.bogey.touch_tool.bean.action.image;

import android.graphics.Rect;
import android.os.Build;

import com.google.gson.JsonObject;

import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.vision.VisionSequence;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.system.SwitchCaptureAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.ScreenFrame;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.custom.float_view.TouchPathFloatView;
import top.bogey.touch_tool.utils.MatchResult;
import top.bogey.touch_tool.utils.gesture.GesturePacing;

public class TouchImageAction extends ExecuteAction implements ImageMatchPins.Owner {
    private final transient Pin templatePin = new Pin(new PinImage(), R.string.touch_image_action_template);
    private final transient Pin similarityPin = new Pin(new PinInteger(80), R.string.touch_image_action_similarity);
    private final transient ImageMatchPins options = new ImageMatchPins(this, templatePin, similarityPin);
    private final transient Pin randomPin = new Pin(new PinBoolean(), R.string.touch_image_action_offset);
    private final transient Pin longTimePin = new Pin(new PinValueArea(0, 0), R.string.touch_image_action_long_time, false, false, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.if_action_else, true);

    public TouchImageAction() {
        super(ActionType.TOUCH_IMAGE);
        initPins(false);
    }

    public TouchImageAction(JsonObject jsonObject) {
        super(jsonObject);
        initPins(true);
    }

    // 旧针脚按原序恢复，扩展配置只追加到末尾。
    private void initPins(boolean restoring) {
        reAddPins(templatePin, similarityPin, options.region, options.scale, options.canny, randomPin, longTimePin, elsePin);
        options.append(restoring && tmpPins.isEmpty());
    }

    @Override
    public ImageMatchPins imageOptions() {
        return options;
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        // 虚拟屏模式下截图取画面帧、点击下发到副屏
        int displayId = runnable.requireDisplay();
        PinBoolean random;
        int pressTime;
        MatchResult match;
        try (ScreenFrame frame = runnable.acquireVisionFrame()) {
            PinImage template = getPinValue(runnable, templatePin);
            random = getPinValue(runnable, randomPin);
            PinValueArea longTime = getPinValue(runnable, longTimePin);
            int longTimeValue = longTime.getRandomValue();
            // 长按时长不为 0 时按它按住，否则按常规点击时长
            pressTime = longTimeValue > 0 ? longTimeValue : 50;

            match = options.run(runnable, frame.bitmap(), template.getImage()).first();
        }
        Rect rect = match == null ? null : match.area;
        if (runnable.isCurrentInterrupt()) return;
        if (rect == null || rect.isEmpty()) {
            executeNext(runnable, elsePin);
            return;
        }
        if (random.getValue()) {
            int x = rect.left + (int) (Math.random() * rect.width());
            int y = rect.top + (int) (Math.random() * rect.height());
            GesturePacing.press(runnable, displayId, x, y, pressTime);
            if (displayId == android.view.Display.DEFAULT_DISPLAY) TouchPathFloatView.showGesture(x, y);
        } else {
            GesturePacing.press(runnable, displayId, rect.centerX(), rect.centerY(), pressTime);
            if (displayId == android.view.Display.DEFAULT_DISPLAY) TouchPathFloatView.showGesture(rect.centerX(), rect.centerY());
        }
        VisionSequence.afterClick();
        executeNext(runnable, outPin);
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        options.check(result);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            List<Action> actions = task.getActions(SwitchCaptureAction.class);
            if (actions.isEmpty()) {
                result.addResult(ActionCheckResult.ResultType.WARNING, R.string.check_need_capture_warning);
            }
        }
    }

    public Pin getTemplatePin() {
        return templatePin;
    }
}
