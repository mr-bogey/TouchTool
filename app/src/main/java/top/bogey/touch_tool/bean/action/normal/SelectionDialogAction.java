package top.bogey.touch_tool.bean.action.normal;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.parent.SyncAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.custom.float_view.ChoiceExecuteFloatView;

/**
 * 运行期人机交互输入：弹出选择悬浮窗并阻塞等待，选中后写结果/序号针脚继续；
 * 超时（秒，0 为不限时）或关闭走「超时」分支。
 */
public class SelectionDialogAction extends ExecuteAction implements SyncAction {
    private final transient Pin titlePin = new Pin(new PinString(), R.string.selection_dialog_action_title);
    private final transient Pin optionsPin = new Pin(new PinList(new PinString()), R.string.selection_dialog_action_options);
    private final transient Pin timeoutPin = new Pin(new PinInteger(), R.string.selection_dialog_action_timeout, false, false, true);
    private final transient Pin resultPin = new Pin(new PinString(), R.string.selection_dialog_action_result, true);
    private final transient Pin indexPin = new Pin(new PinInteger(-1), R.string.selection_dialog_action_index, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.selection_dialog_action_else, true);

    public SelectionDialogAction() {
        super(ActionType.SELECTION_DIALOG);
        addPins(titlePin, optionsPin, timeoutPin, resultPin, indexPin, elsePin);
    }

    public SelectionDialogAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(titlePin, optionsPin, timeoutPin, resultPin, indexPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        sync(runnable.getTask());

        PinString title = getPinValue(runnable, titlePin);
        PinList options = getPinValue(runnable, optionsPin);
        PinInteger timeout = getPinValue(runnable, timeoutPin);

        if (options.isEmpty()) {
            executeNext(runnable, elsePin);
            return;
        }

        // 选项文本即 Choice 的 id，回调里按文本找回序号
        List<String> texts = new ArrayList<>();
        List<ChoiceExecuteFloatView.Choice> choices = new ArrayList<>();
        for (PinObject option : options) {
            String text = option.toString();
            texts.add(text);
            choices.add(new ChoiceExecuteFloatView.Choice(text, text, null));
        }

        AtomicBoolean pause = new AtomicBoolean(true);
        AtomicBoolean success = new AtomicBoolean(false);
        ChoiceExecuteFloatView.showChoice(title.getValue(), choices, timeout.getValue() * 1000, result -> {
            if (result != null) {
                int index = texts.indexOf(result);
                resultPin.getValue(PinString.class).setValue(result);
                indexPin.getValue(PinInteger.class).setValue(index);
                success.set(true);
            }
            pause.set(false);
            runnable.resume();
        });
        if (pause.get()) runnable.await();

        if (success.get()) {
            executeNext(runnable, outPin);
        } else {
            executeNext(runnable, elsePin);
        }
    }

    @Override
    public void sync(Task context) {
        // 暂无需要同步的选项
    }
}
