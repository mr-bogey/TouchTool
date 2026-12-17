package top.bogey.touch_tool.bean.action.point;

import android.annotation.SuppressLint;
import android.view.Display;

import com.google.gson.JsonObject;

import java.util.Collections;
import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.parent.SyncAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.ui.custom.float_view.TouchPathFloatView;
import top.bogey.touch_tool.utils.gesture.GesturePacing;

public class TouchPointAction extends ExecuteAction implements SyncAction {
    private final transient Pin touchPin = new Pin(new PinPoint(), R.string.pin_point);
    private final transient Pin timePin = new Pin(new PinValueArea(100, 100), R.string.touch_point_action_time, false, false, true);
    private final transient Pin offsetPin = new Pin(new PinInteger(), R.string.touch_point_action_offset);
    private final transient Pin typePin = new Pin(new PinSingleSelect(), R.string.touch_point_action_type, false, false, true);
    private final transient Pin longTimePin = new Pin(new PinValueArea(0, 0), R.string.touch_point_action_long_time, false, false, true);

    public TouchPointAction() {
        super(ActionType.TOUCH_POINT);
        addPins(touchPin, timePin, offsetPin, typePin, longTimePin);
    }

    public TouchPointAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(touchPin, timePin, offsetPin, typePin, longTimePin);
    }

    @SuppressLint("DefaultLocale")
    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        int displayId = runnable.requireDisplay();
        sync(runnable.getTask());
        PinPoint point = getPinValue(runnable, touchPin);
        PinValueArea time = getPinValue(runnable, timePin);
        int timeValue = time.getRandomValue();
        PinNumber<?> offset = getPinValue(runnable, offsetPin);
        PinSingleSelect type = getPinValue(runnable, typePin);
        PinValueArea longTime = getPinValue(runnable, longTimePin);
        int longTimeValue = longTime.getRandomValue();

        int offsetValue = offset.intValue();
        int x = (int) (point.getValue().x - offsetValue + Math.random() * offsetValue * 2);
        int y = (int) (point.getValue().y - offsetValue + Math.random() * offsetValue * 2);

        GesturePacing.beforeGesture(runnable);
        if (runnable.isCurrentInterrupt() || runnable.getDisplayId() != displayId) return;
        android.graphics.Point paced = GesturePacing.offsetPoint(x, y);
        x = paced.x;
        y = paced.y;
        final int tapX = x;
        final int tapY = y;
        if (type.getIndex() == 0) {
            // 长按时长不为 0 时按它按住，否则按常规时长
            int pressTime = GesturePacing.pressDuration(longTimeValue > 0 ? longTimeValue : timeValue);
            GesturePacing.press(runnable, displayId, tapX, tapY, pressTime);
        } else {
            int pressTime = GesturePacing.pressDuration(timeValue);
            if (displayId != Display.DEFAULT_DISPLAY) {
                GesturePacing.press(runnable, displayId, tapX, tapY, pressTime);
            } else {
                if (SuperUser.getInstance().isValid()) {
                    SuperUser.getInstance().runCommand(String.format("input swipe %d %d %d %d %d", x, y, x, y, pressTime));
                }
                runnable.sleep(pressTime);
            }
        }
        if (displayId == Display.DEFAULT_DISPLAY) TouchPathFloatView.showGesture(x, y);

        executeNext(runnable, outPin);
    }

    @Override
    public void sync(Task context) {
        String[] types = MainApplication.getInstance().getResources().getStringArray(R.array.touch_point_type);
        if (SettingSaver.PERMISSION_SUPER_USER.get() == 0) {
            typePin.getValue(PinSingleSelect.class).setOptions(Collections.singletonList(types[0]));
        } else {
            typePin.getValue(PinSingleSelect.class).setOptions(List.of(types));
        }
    }
}
