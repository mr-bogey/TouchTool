package top.bogey.touch_tool.runtime.engine;

import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.PinType;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinLong;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;

/** TTD1 槽位类型。协议编号固定，保留原针脚的类型和子类型。 */
public enum PinStorage {
    NULL(0), EXECUTE(1), BOOL(2), I32(3), I64(4), F32(5), F64(6), RANGE(7), TEXT(8), JAVA(9);

    final int tag;

    PinStorage(int tag) {
        this.tag = tag;
    }

    // 只接受已知值类。图片、节点、集合、动态类型、枚举选择及附带屏幕信息的几何值留在 Java。
    public static PinStorage classify(PinBase value) {
        if (value == null) return NULL;
        Class<?> type = value.getClass();
        PinSubType sub = value.getSubType();
        if (value.getType() == PinType.NUMBER && value instanceof PinNumber<?> number) {
            Number raw = number.getValue();
            if (raw == null) return NULL;
            if (type == PinInteger.class && raw instanceof Integer && sub == PinSubType.INTEGER) return I32;
            if (type == PinLong.class && raw instanceof Long && sub == PinSubType.LONG) return I64;
            if (type == PinFloat.class && raw instanceof Float && sub == PinSubType.FLOAT) return F32;
            if (type == PinDouble.class && raw instanceof Double && sub == PinSubType.DOUBLE) return F64;
        }
        if (sub != PinSubType.NORMAL) return JAVA;
        if (type == PinExecute.class && value.getType() == PinType.EXECUTE) return EXECUTE;
        if (type == PinBoolean.class && value.getType() == PinType.BOOLEAN) return BOOL;
        if (type == PinValueArea.class && value.getType() == PinType.VALUE_AREA) return RANGE;
        if (type == PinString.class && value.getType() == PinType.STRING)
            return ((PinString) value).getValue() == null ? NULL : TEXT;
        return JAVA;
    }
}
