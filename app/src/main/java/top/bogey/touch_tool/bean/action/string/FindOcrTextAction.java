package top.bogey.touch_tool.bean.action.string;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.RectF;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.FindExecuteAction;
import top.bogey.touch_tool.bean.action.parent.SyncAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleLineString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.save.model.LiteRTModel;
import top.bogey.touch_tool.bean.save.model.ModelResult;
import top.bogey.touch_tool.bean.save.model.ModelSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.AppUtil;

public class FindOcrTextAction extends FindExecuteAction implements SyncAction {
    private final transient Pin sourcePin = new Pin(new PinImage(), R.string.pin_image);
    private final transient Pin textPin = new Pin(new PinSingleLineString(), R.string.pin_string);
    private final transient Pin similarPin = new Pin(new PinInteger(60), R.string.find_ocr_text_action_similar);
    private final transient Pin typePin = new Pin(new PinSingleSelect(), R.string.find_ocr_text_action_type);
    private final transient Pin resultAreaPin = new Pin(new PinArea(), R.string.pin_area, true);
    private final transient Pin resultTextPin = new Pin(new PinString(), R.string.pin_string, true);
    private final transient Pin resultConfidencePin = new Pin(new PinInteger(), R.string.find_ocr_text_action_result_confidence, true);

    public FindOcrTextAction() {
        super(ActionType.FIND_OCR_TEXT);
        addPins(sourcePin, textPin, similarPin, typePin, resultAreaPin, resultTextPin, resultConfidencePin);
    }

    public FindOcrTextAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(sourcePin, textPin, similarPin, typePin, resultAreaPin, resultTextPin, resultConfidencePin);
    }

    @Override
    public boolean find(TaskRunnable runnable) {
        sync(runnable.getTask());
        PinImage source = getPinValue(runnable, sourcePin);
        PinObject text = getPinValue(runnable, textPin);
        PinNumber<?> similar = getPinValue(runnable, similarPin);
        PinSingleSelect type = getPinValue(runnable, typePin);

        String value = text.toString();
        if (value.isEmpty()) return false;

        Bitmap bitmap = source.getImage();
        if (bitmap == null) return false;

        List<LiteRTModel> models = ModelSaver.getInstance().getModelList(LiteRTModel.ModelType.OCR);
        if (models.size() <= type.getIndex()) return false;

        MainAccessibilityService service = MainApplication.getInstance().getService();
        LiteRTModel model = models.get(type.getIndex());
        List<ModelResult> results = model.execute(service, bitmap, similar.floatValue() / 100f);
        if (results.isEmpty()) return false;

        for (ModelResult result : results) {
            if (result.getValue() * 100 < similar.intValue()) continue;
            if (AppUtil.isStringContains(result.getText(), value)) {
                RectF area = result.getArea();
                Rect rect = new Rect((int) area.left, (int) area.top, (int) area.right, (int) area.bottom);
                // C5：图片针脚会按当前屏缩放，结果坐标换算回当前屏逻辑坐标
                rect = runnable.mapImageAreaToDisplay(rect, bitmap);
                resultAreaPin.getValue(PinArea.class).setValue(rect);
                resultTextPin.getValue(PinString.class).setValue(result.getText());
                resultConfidencePin.getValue(PinInteger.class).setValue((int) (result.getValue() * 100));
                return true;
            }
        }

        return false;
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        List<LiteRTModel> models = ModelSaver.getInstance().getModelList(LiteRTModel.ModelType.OCR);
        if (models.isEmpty()) {
            result.addResult(ActionCheckResult.ResultType.ERROR, R.string.check_need_ocr_module_error);
        }
    }

    @Override
    public void sync(Task context) {
        List<LiteRTModel> models = ModelSaver.getInstance().getModelList(LiteRTModel.ModelType.OCR);
        if (models.isEmpty()) return;

        List<String> modelNames = new ArrayList<>();
        for (LiteRTModel model : models) {
            modelNames.add(model.getName());
        }
        typePin.getValue(PinSingleSelect.class).setOptions(modelNames);
        typePin.setValue(context, typePin.getValue());
    }
}
