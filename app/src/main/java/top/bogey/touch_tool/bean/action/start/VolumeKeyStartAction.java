package top.bogey.touch_tool.bean.action.start;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;

/**
 * 音量键开始动作：长按音量加/减触发（Android 15+ 的长按监听接口）。
 */
public class VolumeKeyStartAction extends StartAction {
    private final transient Pin keyPin = new NotLinkAblePin(new PinSingleSelect(R.array.volume_key_type), R.string.volume_key_start_action_key);

    public VolumeKeyStartAction() {
        super(ActionType.VOLUME_KEY_START);
        addPins(keyPin);
    }

    public VolumeKeyStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(keyPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        executeNext(runnable, executePin);
    }

    @Override
    public boolean ready() {
        TaskInfoSummary.VolumeKeyInfo info = TaskInfoSummary.getInstance().getVolumeKeyInfo();
        if (info == null) return false;
        return getKeyCode() == info.keyCode();
    }

    public int getKeyCode() {
        // 0=音量加 1=音量减
        int index = keyPin.getValue(PinSingleSelect.class).getIndex();
        return index == 1 ? android.view.KeyEvent.KEYCODE_VOLUME_DOWN : android.view.KeyEvent.KEYCODE_VOLUME_UP;
    }
}
