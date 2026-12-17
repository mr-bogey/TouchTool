package top.bogey.touch_tool.utils;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;

public class ImageMatchUtil {
    private static final double[] ORIGINAL = {1.0};

    // 匹配尺度：downsample 为整体降采样倍数（和图和模板一起缩），scales 为模板缩放比例数组
    public record MatchScale(int downsample, double[] scales) {
    }

    // 多选优先（勾了几个比例就按模板缩放逐个搜索），留空时回落到单选取值
    public static MatchScale resolve(PinSingleSelect singleSelect, PinList multiSelect) {
        List<Double> checked = new ArrayList<>();
        if (multiSelect != null) {
            for (PinObject object : multiSelect) {
                if (object instanceof PinNumber<?> number) {
                    // 多选里存的是百分比整数：80 表示模板缩到 0.8 倍
                    double value = number.intValue() / 100.0;
                    if (value > 0 && !checked.contains(value)) checked.add(value);
                }
            }
        }
        if (!checked.isEmpty()) {
            double[] scales = new double[checked.size()];
            for (int i = 0; i < scales.length; i++) scales[i] = checked.get(i);
            return new MatchScale(1, scales);
        }

        // 单选取值：0/1/2 保持旧语义（整体降采样 1/2/4 倍），3/4/5 为模板缩放
        int index = singleSelect == null ? 0 : singleSelect.getIndex();
        return resolveIndex(index);
    }

    // 旧单选的后三项只缩放模板，不能把下标当作降采样指数。
    public static MatchScale resolveIndex(int index) {
        return switch (index) {
            case 1 -> new MatchScale(2, ORIGINAL);
            case 2 -> new MatchScale(4, ORIGINAL);
            case 3 -> new MatchScale(1, new double[]{0.8});
            case 4 -> new MatchScale(1, new double[]{1.2});
            case 5 -> new MatchScale(1, new double[]{1.5});
            default -> new MatchScale(1, ORIGINAL);
        };
    }

    // 金字塔层数解析（G9）：层数 0 且开关为真按自动档（autoLevel），显式 1–maxLevel 按层数，越界收敛
    public static int resolvePyramidLevel(boolean pyramidEnabled, int level, int autoLevel, int maxLevel) {
        int resolved = Math.max(0, Math.min(maxLevel, level));
        if (resolved == 0 && pyramidEnabled) resolved = Math.max(0, Math.min(maxLevel, autoLevel));
        return resolved;
    }
}
