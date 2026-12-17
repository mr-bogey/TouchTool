package top.bogey.touch_tool.bean.pin.pin_objects;

import android.graphics.PointF;

import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinLong;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;

/** 仅接管已验证的具体类与注册组合，返回 null 时沿用 PinBase 的存档复制逻辑。 */
final class FastPinCopy {
    private FastPinCopy() {}

    static PinBase tryCopy(PinBase source) {
        Class<?> clazz = source.getClass();
        if (source.type == PinType.NUMBER && source instanceof PinNumber<?> number)
            return numberCopy(number, clazz);
        if (source.subType != PinSubType.NORMAL) return null;

        if (clazz == PinBoolean.class && source.type == PinType.BOOLEAN)
            return new PinBoolean(((PinBoolean) source).getValue());
        if (clazz == PinString.class && source.type == PinType.STRING)
            return new PinString(((PinString) source).getValue());
        if (clazz == PinValueArea.class && source.type == PinType.VALUE_AREA) {
            // min/max 的 getter 会原地排序，sync 直接复制原始字段。
            PinValueArea copy = new PinValueArea();
            copy.sync(source);
            return copy;
        }
        if (clazz == PinPoint.class && source.type == PinType.POINT) {
            PointF ratio = ((PinPoint) source).getRatio();
            requireFinite(ratio.x);
            requireFinite(ratio.y);
            PinPoint copy = new PinPoint();
            copy.setRatio(ratio.x, ratio.y);
            return copy;
        }
        if (clazz == PinArea.class && source.type == PinType.AREA)
            return ((PinArea) source).copyStoredArea();
        return null;
    }

    // sync 可以临时写入异种 Number。保留原来的 JSON 数值转换，避免窄化或舍入差异。
    private static PinBase numberCopy(PinNumber<?> number, Class<?> clazz) {
        Number value = number.getValue();
        PinSubType sub = number.subType;
        if (clazz == PinDouble.class && (sub == PinSubType.DOUBLE || sub == PinSubType.NORMAL)) {
            if (value != null && !(value instanceof Double)) return null;
            if (value != null) requireFinite(value.doubleValue());
            return new PinDouble((PinDouble) number);
        }
        if (clazz == PinInteger.class && sub == PinSubType.INTEGER && (value == null || value instanceof Integer))
            return new PinInteger(value == null ? 0 : value.intValue());
        if (clazz == PinLong.class && sub == PinSubType.LONG && (value == null || value instanceof Long))
            return new PinLong(value == null ? 0L : value.longValue());
        if (clazz == PinFloat.class && sub == PinSubType.FLOAT && (value == null || value instanceof Float)) {
            float v = value == null ? 0f : value.floatValue();
            requireFinite(v);
            return new PinFloat(v);
        }
        return null;
    }

    // 与存档编码一样拒绝 NaN 和无穷大，不能把不可保存的值悄悄传到下一张卡。
    private static void requireFinite(double value) {
        if (!Double.isFinite(value))
            throw new IllegalArgumentException(value + " is not a valid double value as per JSON specification. "
                    + "To override this behavior, use GsonBuilder.serializeSpecialFloatingPointValues() method.");
    }
}
