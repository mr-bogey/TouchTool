package top.bogey.touch_tool.runtime.engine;

import java.text.DecimalFormat;
import java.util.Locale;

import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;

/** 与 PinDouble.toString 使用相同模式，只在单个运行实例的执行线程上复用，语言区域变化时重建。 */
public final class NotificationText {
    // 需要独立核对格式化开销的运行器显式提供本实例的格式器。普通 Java 任务保留原数值转换。
    public interface Owner {
        NotificationText notificationText();
    }

    private Locale locale;
    private DecimalFormat formatter;

    public String format(PinObject value) {
        if (value == null) return "";
        if (value.getClass() != PinDouble.class) return value.toString();
        Locale current = Locale.getDefault(Locale.Category.FORMAT);
        if (!current.equals(locale)) {
            formatter = new DecimalFormat("#.####");
            locale = current;
        }
        return formatter.format(((PinDouble) value).getValue());
    }
}
