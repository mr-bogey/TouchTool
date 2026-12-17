package top.bogey.touch_tool.bean.save.setting;


import android.os.Parcelable;

import com.tencent.mmkv.MMKV;

public class SettingSave<T> {
    private final String key;
    private T value = null;
    private final T defaultValue;

    private final static MMKV mmkv = MMKV.defaultMMKV();

    public SettingSave(String key, T defaultValue) {
        this.key = key;
        this.defaultValue = defaultValue;
    }

    // 用声明表里的定义构造：键与默认值都取自 SettingDef，保证默认值单一事实源
    public SettingSave(SettingDef<T> def) {
        this(def.getKey(), def.getDefaultValue());
    }

    // 键名
    public String getKey() {
        return key;
    }

    // 默认值（与 SettingKeys 声明表一致）
    public T getDefaultValue() {
        return defaultValue;
    }

    public T get() {
        if (value != null) return value;
        Object object = switch (defaultValue) {
            case String stringValue -> mmkv.decodeString(key, stringValue);
            case Integer integerValue -> mmkv.decodeInt(key, integerValue);
            case Boolean booleanValue -> mmkv.decodeBool(key, booleanValue);
            case Float floatValue -> mmkv.decodeFloat(key, floatValue);
            case Parcelable parcelableValue -> {
                Parcelable parcelable = mmkv.decodeParcelable(key, parcelableValue.getClass());
                if (parcelable == null) yield defaultValue;
                yield parcelable;
            }
            default -> defaultValue;
        };
        value = (T) object;
        return value;
    }

    public void set(T value) {
        this.value = value;
        switch (value) {
            case String stringValue -> mmkv.encode(key, stringValue);
            case Integer integerValue -> mmkv.encode(key, integerValue);
            case Boolean booleanValue -> mmkv.encode(key, booleanValue);
            case Float floatValue -> mmkv.encode(key, floatValue);
            case Parcelable parcelableValue -> mmkv.encode(key, parcelableValue);
            default -> {
            }
        }
    }
}
