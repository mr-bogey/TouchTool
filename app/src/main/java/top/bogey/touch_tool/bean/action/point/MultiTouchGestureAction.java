package top.bogey.touch_tool.bean.action.point;

import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Point;
import android.view.Display;

import com.google.gson.JsonObject;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.pin.special_pin.ShowAblePin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.custom.float_view.TouchPathFloatView;
import top.bogey.touch_tool.utils.gesture.GesturePacing;

public class MultiTouchGestureAction extends ExecuteAction {
    private final transient Pin typePin = new NotLinkAblePin(new PinSingleSelect(R.array.multi_touch_gesture_type), R.string.multi_touch_gesture_action_type);
    private final transient Pin finger1StartPin = new Pin(new PinPoint(), R.string.multi_touch_gesture_finger1_start);
    private final transient Pin finger2StartPin = new Pin(new PinPoint(), R.string.multi_touch_gesture_finger2_start);
    private final transient Pin zoomPin = new ZoomShowablePin(new PinSingleSelect(R.array.pinch_type), R.string.multi_touch_gesture_action_zoom);
    private final transient Pin percentPin = new ZoomShowablePin(new PinInteger(10), R.string.multi_touch_gesture_action_percent);
    private final transient Pin anglePin = new RotateShowablePin(new PinInteger(90), R.string.multi_touch_gesture_action_angle);
    private final transient Pin finger1EndPin = new Pin(new PinPoint(), R.string.multi_touch_gesture_finger1_end, true);
    private final transient Pin finger2EndPin = new Pin(new PinPoint(), R.string.multi_touch_gesture_finger2_end, true);
    private final transient Pin timePin = new Pin(new PinValueArea(300, 300), R.string.multi_touch_gesture_action_time, false, false, true);
    private final transient Pin tracePin = new Pin(new PinBoolean(true), R.string.multi_touch_gesture_action_trace, false, false, true);

    public MultiTouchGestureAction() {
        super(ActionType.MULTI_TOUCH_GESTURE);
        addPins(typePin, finger1StartPin, finger2StartPin, zoomPin, percentPin, anglePin, finger1EndPin, finger2EndPin, timePin, tracePin);
    }

    public MultiTouchGestureAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(typePin, finger1StartPin, finger2StartPin, zoomPin, percentPin, anglePin, finger1EndPin, finger2EndPin, timePin, tracePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        int displayId = runnable.requireDisplay();
        PinSingleSelect type = getPinValue(runnable, typePin);
        PinPoint p1 = getPinValue(runnable, finger1StartPin);
        PinPoint p2 = getPinValue(runnable, finger2StartPin);
        PinValueArea time = getPinValue(runnable, timePin);
        PinBoolean trace = getPinValue(runnable, tracePin);

        Point s1 = p1.getValue();
        Point s2 = p2.getValue();
        int timeValue = time.getRandomValue();
        // 时长兜底：随机区间异常时按 300 毫秒
        if (timeValue <= 0) timeValue = 300;

        // 两指中点，缩放与旋转都围绕它进行
        float midX = (s1.x + s2.x) / 2f;
        float midY = (s1.y + s2.y) / 2f;

        Point e1;
        Point e2;
        if (type.getIndex() == 0) {
            // 捏合缩放：终点 = 中点 + (起点 - 中点) * scale，缩小最低钳到 0.05 防止反向
            PinSingleSelect zoom = getPinValue(runnable, zoomPin);
            PinInteger percent = getPinValue(runnable, percentPin);
            float scale = 1 + percent.getValue() / 100f;
            if (zoom.getIndex() == 1) scale = 1 - percent.getValue() / 100f;
            scale = Math.max(scale, 0.05f);
            e1 = new Point(Math.round(midX + (s1.x - midX) * scale), Math.round(midY + (s1.y - midY) * scale));
            e2 = new Point(Math.round(midX + (s2.x - midX) * scale), Math.round(midY + (s2.y - midY) * scale));
        } else {
            // 双指旋转：屏幕坐标 y 向下，正角度为顺时针
            PinInteger angle = getPinValue(runnable, anglePin);
            double theta = Math.toRadians(angle.getValue());
            float cos = (float) Math.cos(theta);
            float sin = (float) Math.sin(theta);
            e1 = new Point(Math.round(midX + (s1.x - midX) * cos - (s1.y - midY) * sin), Math.round(midY + (s1.x - midX) * sin + (s1.y - midY) * cos));
            e2 = new Point(Math.round(midX + (s2.x - midX) * cos - (s2.y - midY) * sin), Math.round(midY + (s2.x - midX) * sin + (s2.y - midY) * cos));
        }

        // 输出针脚直接写实例值（getPinValue 对非集合针脚返回拷贝）
        finger1EndPin.getValue(PinPoint.class).setValue(e1.x, e1.y);
        finger2EndPin.getValue(PinPoint.class).setValue(e2.x, e2.y);

        // 两只手指用同一帧开始、移动和抬起。
        PinTouchPath.PathPart startPart = new PinTouchPath.PathPart(0);
        startPart.addPoint(0, s1.x, s1.y);
        startPart.addPoint(1, s2.x, s2.y);
        PinTouchPath.PathPart endPart = new PinTouchPath.PathPart(timeValue);
        endPart.addPoint(0, e1.x, e1.y);
        endPart.addPoint(1, e2.x, e2.y);
        List<PinTouchPath.PathPart> pathParts = List.of(startPart, endPart);
        if (displayId != Display.DEFAULT_DISPLAY) {
            runnable.playDisplayGesture(displayId, pathParts, 1f);
            executeNext(runnable, outPin);
            return;
        }

        // 同一 Set 内两条 stroke 即两指同时执行
        Set<GestureDescription.StrokeDescription> strokes = new HashSet<>();
        Path path1 = new Path();
        path1.moveTo(s1.x, s1.y);
        // 起点终点相同手势不生效
        if (e1.equals(s1)) path1.lineTo(s1.x + 1, s1.y);
        else path1.lineTo(e1.x, e1.y);
        strokes.add(new GestureDescription.StrokeDescription(path1, 0, timeValue));

        Path path2 = new Path();
        path2.moveTo(s2.x, s2.y);
        if (e2.equals(s2)) path2.lineTo(s2.x + 1, s2.y);
        else path2.lineTo(e2.x, e2.y);
        strokes.add(new GestureDescription.StrokeDescription(path2, 0, timeValue));

        CountDownLatch done = new CountDownLatch(1);
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null) {
            done.countDown();
        } else {
            service.runGesture(strokes, result -> done.countDown());
        }
        if (trace.getValue()) TouchPathFloatView.showGesture(pathParts, 1f, true);
        GesturePacing.awaitGesture(runnable, done);
        executeNext(runnable, outPin);
    }

    private int getTypeValue() {
        return typePin.getValue(PinSingleSelect.class).getIndex();
    }

    // 捏合缩放参数针脚：手势类型为捏合缩放时显示
    private static class ZoomShowablePin extends ShowAblePin {
        public ZoomShowablePin(PinBase value, int titleId) {
            super(value, titleId);
        }

        @Override
        public boolean showAble(Task context) {
            MultiTouchGestureAction action = (MultiTouchGestureAction) context.getAction(getOwnerId());
            return action.getTypeValue() == 0;
        }
    }

    // 旋转角度针脚：手势类型为双指旋转时显示
    private static class RotateShowablePin extends ShowAblePin {
        public RotateShowablePin(PinBase value, int titleId) {
            super(value, titleId);
        }

        @Override
        public boolean showAble(Task context) {
            MultiTouchGestureAction action = (MultiTouchGestureAction) context.getAction(getOwnerId());
            return action.getTypeValue() == 1;
        }
    }
}
