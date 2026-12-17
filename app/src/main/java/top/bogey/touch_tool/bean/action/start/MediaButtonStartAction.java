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
 * 媒体键开始动作：耳机/蓝牙媒体键（播放暂停/上一曲/下一曲）触发。
 */
public class MediaButtonStartAction extends StartAction {
    private final transient Pin keyPin = new NotLinkAblePin(new PinSingleSelect(R.array.media_key_type), R.string.media_button_start_action_key);

    public MediaButtonStartAction() {
        super(ActionType.MEDIA_BUTTON_START);
        addPins(keyPin);
    }

    public MediaButtonStartAction(JsonObject jsonObject) {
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
        TaskInfoSummary.MediaButtonInfo info = TaskInfoSummary.getInstance().getMediaButtonInfo();
        if (info == null) return false;
        return getKeyCode() == info.keyCode();
    }

    public int getKeyCode() {
        return switch (keyPin.getValue(PinSingleSelect.class).getIndex()) {
            case 1 -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT;
            case 2 -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS;
            default -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        };
    }
}
