package top.bogey.touch_tool.bean.save.setting.special;

import android.app.Activity;

import top.bogey.touch_tool.bean.save.setting.SettingDef;
import top.bogey.touch_tool.bean.save.setting.SettingSave;

public class DynamicColorOption extends SettingSave<Integer> {

    public DynamicColorOption(String key, Integer defaultValue) {
        super(key, defaultValue);
    }

    // 用声明表里的定义构造：键与默认值都取自 SettingDef
    public DynamicColorOption(SettingDef<Integer> def) {
        this(def.getKey(), def.getDefaultValue());
    }

    public void set(Activity activity, Integer value) {
        super.set(value);
        handle(activity);
    }

    public void handle(Activity activity) {
        activity.recreate();
    }
}
