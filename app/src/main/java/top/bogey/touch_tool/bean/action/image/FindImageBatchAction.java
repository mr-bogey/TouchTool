package top.bogey.touch_tool.bean.action.image;

import android.os.Build;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.FindExecuteAction;
import top.bogey.touch_tool.bean.action.system.SwitchCaptureAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.ScreenFrame;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.vision.VisionBatch;
import top.bogey.touch_tool.vision.VisionEngine;

public class FindImageBatchAction extends FindExecuteAction implements ImageMatchPins.Owner {
    private final transient Pin sourcePin = new Pin(new PinImage(), R.string.pin_image_full, false, false, true);
    private final transient Pin templatePin = new Pin(new PinList(new PinImage()), R.string.vision_targets);
    private final transient Pin similarityPin = new Pin(new PinInteger(80), R.string.find_images_action_similarity);
    private final transient ImageMatchPins options = new ImageMatchPins(this, templatePin, similarityPin);
    private final transient Pin areasPin = new Pin(new PinList(new PinArea()), R.string.vision_regions, true);
    private final transient Pin similaritiesPin = new Pin(new PinList(new PinInteger()), R.string.vision_scores, true);
    private final transient Pin indices = new Pin(new PinList(new PinInteger()), R.string.vision_indices, true);
    private final transient Pin policy = new NotLinkAblePin(new PinSingleSelect(R.array.vision_policies, 0),
            R.string.vision_policy, false, false, true);

    public FindImageBatchAction() {
        super(ActionType.FIND_IMAGE_BATCH);
        intervalPin.getValue(PinInteger.class).setValue(200);
        initPins();
    }

    public FindImageBatchAction(JsonObject jsonObject) {
        super(jsonObject);
        initPins();
    }

    // 三个输出列表按同一顺序写入，目标下标沿用输入顺序。
    private void initPins() {
        reAddPins(sourcePin, templatePin, similarityPin, policy, indices, areasPin, similaritiesPin);
        options.append(false);
    }

    @Override
    public ImageMatchPins imageOptions() {
        return options;
    }

    @Override
    public boolean find(TaskRunnable runnable) {
        PinList positions = indices.getValue(), areas = areasPin.getValue(), scores = similaritiesPin.getValue();
        positions.clear();
        areas.clear();
        scores.clear();
        PinList targets = getPinValue(runnable, templatePin);
        var params = options.resolve(runnable, options.selected());
        var items = new ArrayList<VisionBatch.Item>();
        for (var target : targets) {
            items.add(new VisionBatch.Item(target instanceof PinImage image ? image.getImage() : null, params, 0));
        }
        VisionBatch.Policy choice = switch (policy.getValue(PinSingleSelect.class).getIndex()) {
            case 1 -> VisionBatch.Policy.ANY;
            case 2 -> VisionBatch.Policy.ALL;
            case 3 -> VisionBatch.Policy.BEST;
            default -> VisionBatch.Policy.EACH;
        };
        try (ScreenFrame frame = sourcePin.isLinked()
                ? ScreenFrame.borrowed(this.<PinImage>getPinValue(runnable, sourcePin).getImage())
                : runnable.acquireVisionFrame()) {
            var result = VisionBatch.search(frame.bitmap(), items, choice, items.size(), runnable::isCurrentInterrupt);
            for (var hit : result.hits()) {
                positions.add(new PinInteger(hit.index()));
                areas.add(new PinArea(hit.match().area));
                scores.add(new PinInteger((int) (hit.match().value * 100)));
            }
            int error = result.cancelled() ? R.string.cancel : items.isEmpty() || frame.bitmap() == null
                    ? R.string.vision_missing : R.string.vision_miss;
            options.diagnostics(new VisionEngine.Outcome(result.hits().isEmpty() ? List.of() :
                    List.of(result.hits().get(0).match()), (int) result.elapsedMs(),
                    positions.isEmpty() ? MainApplication.getInstance().getString(error) : ""));
        }
        return !positions.isEmpty();
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        options.check(result);
        if (!sourcePin.isLinked()) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                List<Action> actions = task.getActions(SwitchCaptureAction.class);
                if (actions.isEmpty()) {
                    result.addResult(ActionCheckResult.ResultType.WARNING, R.string.check_need_capture_warning);
                }
            }
        }
    }
}
