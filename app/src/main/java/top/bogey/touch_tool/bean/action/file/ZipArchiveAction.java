package top.bogey.touch_tool.bean.action.file;

import com.google.gson.JsonObject;

import java.io.File;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.ZipUtil;

// 压缩/解压
public class ZipArchiveAction extends ExecuteAction {
    private final transient Pin modePin = new Pin(new PinSingleSelect(R.array.zip_mode), R.string.zip_action_mode);
    private final transient Pin sourcePin = new Pin(new PinString(), R.string.zip_action_source);
    private final transient Pin targetPin = new Pin(new PinString(), R.string.zip_action_target);
    private final transient Pin passwordPin = new Pin(new PinString(), R.string.zip_action_password, false, false, true);
    private final transient Pin levelPin = new Pin(new PinSingleSelect(R.array.zip_level), R.string.zip_action_level, false, false, true);
    private final transient Pin resultPin = new Pin(new PinBoolean(), R.string.zip_action_result, true);

    public ZipArchiveAction() {
        super(ActionType.ZIP_ARCHIVE);
        addPins(modePin, sourcePin, targetPin, passwordPin, levelPin, resultPin);
    }

    public ZipArchiveAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(modePin, sourcePin, targetPin, passwordPin, levelPin, resultPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinSingleSelect mode = getPinValue(runnable, modePin);
        PinString source = getPinValue(runnable, sourcePin);
        PinString target = getPinValue(runnable, targetPin);
        PinString password = getPinValue(runnable, passwordPin);
        PinSingleSelect level = getPinValue(runnable, levelPin);

        boolean success = false;
        try {
            File sourceFile = new File(source.getValue());
            File targetFile = new File(target.getValue());
            // 模式 0 压缩，1 解压
            if (mode.getIndex() == 0) {
                ZipUtil.compress(sourceFile, targetFile, password.getValue(), level.getIndex());
            } else {
                ZipUtil.extract(sourceFile, targetFile, password.getValue());
            }
            success = true;
        } catch (Throwable e) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.zip_action_error, String.valueOf(e.getMessage())));
        }

        resultPin.getValue(PinBoolean.class).setValue(success);
        executeNext(runnable, outPin);
    }
}
