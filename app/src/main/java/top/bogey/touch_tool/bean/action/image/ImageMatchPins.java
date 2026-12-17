package top.bogey.touch_tool.bean.action.image;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.view.Display;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.pin.special_pin.ShowAblePin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.ImageMatchUtil;
import top.bogey.touch_tool.vision.VisionEngine;
import top.bogey.touch_tool.vision.VisionSequence;
import top.bogey.touch_tool.utils.MatchResult;

// 五张图片卡组合使用，旧针脚仍由各自卡片按原顺序恢复。
public final class ImageMatchPins {
    public interface Owner {
        ImageMatchPins imageOptions();
    }

    public enum Mode { SMART, STANDARD, FAST, MULTI, EDGE, PYRAMID, CUSTOM, LEGACY }

    private final Action action;
    private final Pin template;
    private final Pin similarity;
    private final boolean all;
    private final boolean find;
    private final VisionSequence sequence = new VisionSequence();

    private final Pin mode = new NotLinkAblePin(new PinSingleSelect(R.array.vision_modes, 0), R.string.vision_mode, false, false, true);
    private final Pin engine = new NotLinkAblePin(new PinSingleSelect(R.array.vision_engines, 0),
            R.string.vision_engine, false, false, true);
    private final Pin lowPower = new Pin(new PinBoolean(), R.string.vision_low_power, false, false, true);
    final Pin scale = option(new PinSingleSelect(R.array.match_image_scale, 1), R.string.image_action_scale, this::legacy);
    final Pin canny = option(new PinBoolean(), R.string.image_action_canny, this::legacy);
    final Pin oldScales = option(new PinMultiSelect(new PinInteger()), R.string.image_action_scales, this::legacy);
    final Pin pyramid = option(new PinBoolean(), R.string.image_action_pyramid, this::legacy);
    final Pin oldLevel = option(new PinInteger(), R.string.image_action_pyramid_level, this::legacy);
    final Pin region = new Pin(new PinArea(), R.string.vision_area, false, false, true);
    private final Pin preference = option(new PinSingleSelect(R.array.vision_preferences, 0),
            R.string.vision_preference, () -> selected() == Mode.SMART);
    private final List<String> preferences = List.copyOf(preference.getValue(PinSingleSelect.class).getOptions());
    private final Pin algorithm = selector(R.array.vision_algorithms, R.string.vision_algorithm);
    private final Pin strategy = selector(R.array.vision_strategies, R.string.vision_strategy);
    private final Pin speed = option(new PinSingleSelect(R.array.vision_speeds, 0), R.string.vision_speed,
            () -> selected() == Mode.FAST || customStrategy(1));
    private final Pin level = option(new PinInteger(), R.string.vision_levels,
            () -> selected() == Mode.PYRAMID || customStrategy(2));
    private final Pin scales = option(new PinMultiSelect(new PinInteger()), R.string.vision_scales,
            () -> selected() == Mode.MULTI || selected() == Mode.CUSTOM);
    private final Pin sensitivity = option(new PinSingleSelect(R.array.vision_sensitivities, 0),
            R.string.vision_sensitivity, this::edges);
    private final Pin colorCheck = option(new PinBoolean(), R.string.vision_color_check, this::edges);
    private final Pin review = option(new PinBoolean(true), R.string.vision_review,
            () -> selected() == Mode.FAST || (customStrategy(1) && !edges()));
    private final Pin limit = new Pin(new PinInteger(100), R.string.vision_limit, false, false, true);
    private final Pin previous = new Pin(new PinBoolean(), R.string.vision_previous, false, false, true);
    private final Pin elapsed = new Pin(new PinInteger(), R.string.vision_elapsed, true, false, true);
    private final Pin ratio = new Pin(new PinInteger(), R.string.vision_ratio, true, false, true);
    private final Pin reason = new Pin(new PinString(), R.string.vision_reason, true, false, true);

    ImageMatchPins(Action action, Pin template, Pin similarity) {
        this.action = action;
        this.template = template;
        this.similarity = similarity;
        preference.setHide(true);
        all = action.getType() == ActionType.FIND_IMAGES;
        find = all || action.getType() == ActionType.FIND_IMAGE;
    }

    // 条件只控制可见性，不删除原有值和连线。控制其他针脚显隐的选择项不能连线。
    private static class Option extends ShowAblePin {
        private final transient BooleanSupplier visible;

        Option(PinBase value, int title, BooleanSupplier visible) {
            super(value, title);
            this.visible = visible;
        }

        @Override public boolean showAble(Task task) { return visible.getAsBoolean(); }
    }

    // 具名类型可由任务序列化器保存，匿名子类会被 Gson 忽略。
    private static final class Selector extends Option {
        Selector(int array, int title, BooleanSupplier visible) {
            super(new PinSingleSelect(array, 0), title, visible);
        }

        @Override public boolean linkAble() { return false; }
    }

    private Pin selector(int array, int title) {
        return new Selector(array, title, () -> selected() == Mode.CUSTOM);
    }

    private static Pin option(PinBase value, int title, BooleanSupplier visible) {
        return new Option(value, title, visible);
    }

    public Mode selected() {
        int index = mode.getValue(PinSingleSelect.class).getIndex();
        return index < Mode.values().length ? Mode.values()[index] : Mode.SMART;
    }

    private boolean legacy() { return selected() == Mode.LEGACY; }

    private boolean customStrategy(int index) {
        return selected() == Mode.CUSTOM && strategy.getValue(PinSingleSelect.class).getIndex() == index;
    }

    private boolean edges() {
        return selected() == Mode.EDGE || (selected() == Mode.CUSTOM && algorithm.getValue(PinSingleSelect.class).getIndex() == 2);
    }

    // 只在旧任务首次补针脚时加入兼容项，后续复制、撤销和保存按存档恢复。
    void append(boolean oldTask) {
        if (oldTask) {
            PinSingleSelect value = mode.getValue();
            List<String> options = new ArrayList<>(value.getOptions());
            options.add(MainApplication.getInstance().getString(R.string.vision_legacy));
            value.setOptions(options);
            value.setIndex(Mode.LEGACY.ordinal());
        }
        action.reAddPin(mode);
        if (action.getType() != ActionType.TOUCH_IMAGE) action.reAddPin(region);
        action.reAddPins(preference, algorithm, strategy, speed, level, scales, sensitivity, colorCheck, review);
        // 仅保留通过准确率门槛的智能档，存档里的其他值回到首项精度优先。
        preference.getValue(PinSingleSelect.class).setOptions(new ArrayList<>(preferences));
        if (all) action.reAddPin(limit);
        if (action.getType() == ActionType.FIND_IMAGE) action.reAddPin(previous);
        action.reAddPins(elapsed, ratio, reason, engine, lowPower);
        fillScales(scales);
        if (find) fillScales(oldScales);
    }

    // 多选存百分比，空列表在多尺度模式使用三个常用比例，高级组合按原尺寸。
    private static void fillScales(Pin pin) {
        PinMultiSelect list = pin.getValue();
        int[] values = {50, 80, 100, 120, 150};
        var resources = MainApplication.getInstance().getResources();
        String[] names = resources.getStringArray(R.array.image_search_scales);
        String[] details = resources.getStringArray(R.array.image_search_scales_desc);
        list.resetSelectObjects();
        for (int i = 0; i < values.length; i++) {
            list.addSelectObject(new PinMultiSelect.MultiSelectObject(names[i], details[i], values[i]));
        }
    }

    // 预览只读取本地值，不能求值连线或触发上游动作。
    private <T extends PinObject> T read(TaskRunnable task, Pin pin) {
        return task == null || !pin.isLinked() ? pin.getValue() : action.getPinValue(task, pin);
    }

    private int number(TaskRunnable task, Pin pin) {
        PinNumber<?> value = read(task, pin);
        return value.intValue();
    }

    private int index(TaskRunnable task, Pin pin) {
        PinSingleSelect value = read(task, pin);
        return value.getIndex();
    }

    private boolean enabled(TaskRunnable task, Pin pin) {
        PinBoolean value = read(task, pin);
        return value.getValue();
    }

    public boolean isTemplate(Pin pin) { return pin == template; }

    public boolean hasLinkedInputs() {
        return action.getPins().stream().anyMatch(pin -> !pin.isOut() && !pin.isVertical() && pin.isLinked());
    }

    // 预览只需复制匹配参数，保留各方式暂时隐藏的值，不复制图片、任务或连线。
    private List<Pin> previewOptions() {
        List<Pin> fields = new ArrayList<>(Arrays.asList(preference, algorithm, strategy, speed, level,
                sensitivity, review, colorCheck, scales, scale, canny));
        if (find) fields.addAll(Arrays.asList(pyramid, oldLevel, oldScales));
        return fields;
    }

    // 独立针脚让测试、编辑草稿和卡片使用相同的显隐条件与参数解析。
    public static final class Preview {
        private final ImageMatchPins pins;

        public Preview(ImageMatchPins source) {
            pins = new ImageMatchPins(source.action, source.template, new Pin(source.similarity.getValue().copy()));
            pins.engine.setValue(source.engine.getValue().copy());
            pins.lowPower.setValue(source.lowPower.getValue().copy());
            pins.mode.setValue(source.mode.getValue().copy());
            pins.limit.setValue(source.limit.getValue().copy());
            List<Pin> from = source.previewOptions();
            List<Pin> to = pins.previewOptions();
            for (int i = 0; i < from.size(); i++) {
                PinBase value = from.get(i).getValue();
                Pin target = to.get(i);
                if (value instanceof PinList list) {
                    // PinList.copy() 只保留值，候选比例由预览自己的多选针脚提供。
                    fillScales(target);
                    target.getValue(PinMultiSelect.class).addAll(list.copy());
                } else {
                    target.setValue(value.copy());
                }
            }
        }

        // 编辑期间只操作草稿，取消时保留上次应用的参数。
        public Preview copy() {
            return new Preview(pins);
        }

        // 方式决定参与测试的针脚，区域由悬浮窗单独管理。
        public void select(Mode mode) {
            pins.mode.getValue(PinSingleSelect.class).setIndex(mode.ordinal());
        }

        public void setThreshold(int value) {
            pins.similarity.getValue(PinInteger.class).setValue(value);
        }

        public List<Pin> visibleOptions() {
            List<Pin> fields = pins.previewOptions();
            fields.removeIf(pin -> !pin.showAble(null));
            return fields;
        }

        public VisionEngine.Options resolve() {
            return pins.resolve(null, pins.selected());
        }
    }

    // 仅求值当前分支，避免隐藏的旧参数触发连线上的计算卡。
    public VisionEngine.Options resolve(TaskRunnable task, Mode choice) {
        int sample = 1, levels = 0, feature = 0, edge = 0, smart = 0;
        boolean verify = false;
        double[] factors = {1};
        if (choice == Mode.LEGACY) {
            ImageMatchUtil.MatchScale old = ImageMatchUtil.resolve(read(task, scale), find ? read(task, oldScales) : null);
            factors = old.scales();
            sample = old.downsample();
            if (find) levels = ImageMatchUtil.resolvePyramidLevel(enabled(task, pyramid), number(task, oldLevel), 4, 4);
            if (levels > 0) sample = 1;
            if (enabled(task, canny)) {
                feature = 2;
                edge = 2;
            }
        } else {
            if (choice == Mode.SMART) {
                PinSingleSelect selected = read(task, preference);
                smart = preferences.get(1).equals(selected.getValue()) ? 1 : 3;
            }
            if (choice == Mode.EDGE) feature = 2;
            if (choice == Mode.CUSTOM) feature = index(task, algorithm);
            if (choice == Mode.MULTI || choice == Mode.CUSTOM) {
                PinList list = read(task, scales);
                factors = list.isEmpty() && choice == Mode.MULTI ? new double[]{0.8, 1, 1.2}
                        : ImageMatchUtil.resolve(null, list).scales();
            }
            int search = choice == Mode.CUSTOM ? index(task, strategy) :
                    choice == Mode.FAST ? 1 : choice == Mode.PYRAMID ? 2 : 0;
            if (search == 1) {
                sample = switch (index(task, speed)) { case 1 -> 2; case 2 -> 4; default -> 0; };
                if (feature != 2) verify = enabled(task, review);
            } else if (search == 2) {
                levels = number(task, level);
                if (levels <= 0 || levels > 4) levels = 4;
            }
            if (feature == 2) {
                edge = index(task, sensitivity);
                verify = enabled(task, colorCheck);
            }
        }
        PinArea value = read(task, region);
        Rect area = value.getRegionOrNull();
        return new VisionEngine.Options(Math.max(0, Math.min(100, number(task, similarity))),
                sample, factors, levels, feature, edge, verify, smart,
                all ? Math.max(1, Math.min(100, number(task, limit))) : 1, area, index(task, engine) == 1, enabled(task, lowPower));
    }

    // 每次更新诊断输出，避免未命中时残留上次命中的比例。
    VisionEngine.Outcome run(TaskRunnable task, Bitmap bitmap, Bitmap target) {
        boolean local = action.getType() == ActionType.FIND_IMAGE && enabled(task, previous);
        var request = new VisionEngine.Request(bitmap, target, resolve(task, selected()), null,
                task == null ? null : task::isCurrentInterrupt);
        VisionEngine.Outcome result;
        if (task == null || request.options().openCv() || action.getType() == ActionType.TOUCH_IMAGE) {
            result = VisionEngine.search(request);
        } else {
            int id = task.getDisplayId();
            DisplayManager manager = MainApplication.getInstance().getSystemService(DisplayManager.class);
            Display display = manager == null ? null : manager.getDisplay(id);
            result = sequence.search(display == null ? null : task, id, display == null ? 0 : display.getRotation(),
                    local, request);
        }
        diagnostics(result);
        return result;
    }

    // 批量卡按输出首项显示比例，耗时使用整批用时。
    void diagnostics(VisionEngine.Outcome result) {
        MatchResult first = result.first();
        elapsed.getValue(PinInteger.class).setValue(result.elapsed());
        ratio.getValue(PinInteger.class).setValue(first == null ? 0 : Math.round(first.scale * 100));
        reason.getValue(PinString.class).setValue(result.reason());
    }

    // 只检查静态值，连接变量的参数在运行时限制范围。
    void check(ActionCheckResult result) {
        var warning = ActionCheckResult.ResultType.WARNING;
        if (all && !limit.isLinked() && (number(null, limit) < 1 || number(null, limit) > 100))
            result.addResult(warning, R.string.vision_invalid_limit);
        if (level.showAble(null) && !level.isLinked() && (number(null, level) < 0 || number(null, level) > 4))
            result.addResult(warning, R.string.vision_invalid_level);
        if (legacy() && find) {
            if (!oldScales.isLinked() && !oldScales.getValue(PinList.class).isEmpty())
                result.addResult(warning, R.string.vision_legacy_scales);
            if (!oldLevel.isLinked() && number(null, oldLevel) > 0)
                result.addResult(warning, R.string.vision_legacy_level);
        }
        if (edges()) result.addResult(ActionCheckResult.ResultType.INFO, R.string.vision_mask_fallback);
    }
}
