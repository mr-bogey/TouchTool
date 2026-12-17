package top.bogey.touch_tool.bean.action.image;

import android.graphics.Bitmap;

import com.google.gson.JsonObject;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.BarcodeUtil;

// 条码识别：二维码与一维码，图像留空时用当前屏幕
public class ParseBarcodeAction extends ExecuteAction {
    private final transient Pin imagePin = new Pin(new PinImage(), R.string.parse_barcode_action_image, false, false, true);
    private final transient Pin textsPin = new Pin(new PinList(new PinString()), R.string.parse_barcode_action_texts, true);
    private final transient Pin formatsPin = new Pin(new PinList(new PinString()), R.string.parse_barcode_action_formats, true);
    private final transient Pin areasPin = new Pin(new PinList(new PinArea()), R.string.parse_barcode_action_areas, true);
    private final transient Pin successPin = new Pin(new PinBoolean(), R.string.parse_barcode_action_success, true);

    public ParseBarcodeAction() {
        super(ActionType.PARSE_BARCODE);
        addPins(imagePin, textsPin, formatsPin, areasPin, successPin);
    }

    public ParseBarcodeAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(imagePin, textsPin, formatsPin, areasPin, successPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        textsPin.getValue(PinList.class).clear();
        formatsPin.getValue(PinList.class).clear();
        areasPin.getValue(PinList.class).clear();
        successPin.getValue(PinBoolean.class).setValue(false);

        Bitmap bitmap;
        if (imagePin.isLinked()) {
            PinImage image = getPinValue(runnable, imagePin);
            bitmap = image.getImage();
        } else {
            MainAccessibilityService service = MainApplication.getInstance().getService();
            bitmap = runnable.tryGetScreenShot();
        }
        if (bitmap == null) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.parse_barcode_action_error, "图片为空"));
            executeNext(runnable, outPin);
            return;
        }

        try {
            List<BarcodeUtil.BarcodeInfo> results = BarcodeUtil.parse(bitmap);
            for (BarcodeUtil.BarcodeInfo info : results) {
                textsPin.getValue(PinList.class).add(new PinString(info.text()));
                formatsPin.getValue(PinList.class).add(new PinString(info.format()));
                areasPin.getValue(PinList.class).add(new PinArea(info.area()));
            }
            successPin.getValue(PinBoolean.class).setValue(!results.isEmpty());
        } catch (Throwable e) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.parse_barcode_action_error, String.valueOf(e.getMessage())));
        }

        executeNext(runnable, outPin);
    }
}
