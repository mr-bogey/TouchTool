package top.bogey.touch_tool.bean.save.setting;

// 设置键的类型化声明表条目：键名、中文分类、默认值、标题资源与可选校验器集中一处，
// 纯 Java 实现（不依赖 Android 类型），保证 JVM 单测可反射
public class SettingDef<T> {
    // 校验器：返回 null 表示合法，非 null 为错误描述（仅作元数据，运行时不强制）
    public interface Validator<T> {
        String validate(T value);
    }

    private final String key;
    private final String category;
    private final T defaultValue;
    // 标题字符串资源 id，没有合适文案时为 0
    private final int titleRes;
    private final Validator<T> validator;

    public SettingDef(String key, String category, T defaultValue, int titleRes) {
        this(key, category, defaultValue, titleRes, null);
    }

    public SettingDef(String key, String category, T defaultValue, int titleRes, Validator<T> validator) {
        this.key = key;
        this.category = category;
        this.defaultValue = defaultValue;
        this.titleRes = titleRes;
        this.validator = validator;
    }

    // 键名（与 MMKV 落盘键一致）
    public String getKey() {
        return key;
    }

    // 中文分类（自动记录/应用/权限/任务/LLM/快捷/蓝图/偏好/悬浮窗）
    public String getCategory() {
        return category;
    }

    // 默认值：默认值的单一事实源，SettingSaver 构造时从这里读取
    public T getDefaultValue() {
        return defaultValue;
    }

    // 标题字符串资源 id
    public int getTitleRes() {
        return titleRes;
    }

    // 可选校验器（当前全部为 null，预留能力）
    public Validator<T> getValidator() {
        return validator;
    }
}
