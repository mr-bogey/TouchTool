package top.bogey.touch_tool.bean.action.image;

import android.graphics.Bitmap;
import android.graphics.Rect;

import com.google.gson.JsonObject;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.image.ColorPatternUtil;

// 多点找色：首色 + 偏移点阵，逐点校验颜色差
public class FindMultiColorsAction extends ExecuteAction {
    private final transient Pin sourcePin = new Pin(new PinImage(), R.string.pin_image_full, false, false, true);
    private final transient Pin patternPin = new Pin(new PinString(), R.string.find_multi_colors_action_pattern);
    private final transient Pin thresholdPin = new Pin(new PinInteger(10), R.string.find_multi_colors_action_threshold);
    private final transient Pin areaPin = new Pin(new PinArea(), R.string.pin_area, false, false, true);
    private final transient Pin allPin = new Pin(new PinBoolean(true), R.string.find_multi_colors_action_all, false, false, true);
    private final transient Pin resultsPin = new Pin(new PinList(new PinArea()), R.string.find_multi_colors_action_results, true);
    private final transient Pin countPin = new Pin(new PinInteger(), R.string.find_multi_colors_action_count, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public FindMultiColorsAction() {
        super(ActionType.FIND_MULTI_COLORS);
        addPins(sourcePin, patternPin, thresholdPin, areaPin, allPin, resultsPin, countPin, elsePin);
    }

    public FindMultiColorsAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(sourcePin, patternPin, thresholdPin, areaPin, allPin, resultsPin, countPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        resultsPin.getValue(PinList.class).clear();
        countPin.getValue(PinInteger.class).setValue(0);

        PinString patternValue = getPinValue(runnable, patternPin);
        ColorPatternUtil.Pattern pattern = ColorPatternUtil.parse(patternValue.getValue());
        if (pattern == null) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.find_multi_colors_action_invalid));
            executeNext(runnable, elsePin);
            return;
        }

        Bitmap bitmap;
        if (sourcePin.isLinked()) {
            PinImage source = getPinValue(runnable, sourcePin);
            bitmap = source.getImage();
        } else {
            MainAccessibilityService service = MainApplication.getInstance().getService();
            bitmap = runnable.tryGetScreenShot();
        }
        if (bitmap == null) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.find_multi_colors_action_invalid));
            executeNext(runnable, elsePin);
            return;
        }

        PinInteger threshold = getPinValue(runnable, thresholdPin);
        PinArea area = getPinValue(runnable, areaPin);
        PinBoolean all = getPinValue(runnable, allPin);
        int limit = all.getValue() ? 50 : 1;

        Rect region = sourcePin.isLinked() ? area.getValue() : area.getRegionOrNull();
        List<Rect> results = DisplayUtil.matchMultiColors(bitmap, pattern.colors(), pattern.offsets(), threshold.intValue(), region, limit);
        if (results == null || results.isEmpty()) {
            executeNext(runnable, elsePin);
            return;
        }
        for (Rect rect : results) {
            resultsPin.getValue(PinList.class).add(new PinArea(rect));
        }
        countPin.getValue(PinInteger.class).setValue(results.size());
        executeNext(runnable, outPin);
    }
}
