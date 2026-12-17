package top.bogey.touch_tool.bean.save.setting.special;

import androidx.appcompat.app.AppCompatDelegate;

import top.bogey.touch_tool.bean.save.setting.SettingDef;
import top.bogey.touch_tool.bean.save.setting.SettingSave;

public class NightMode extends SettingSave<Integer> {

    public NightMode(String key, Integer defaultValue) {
        super(key, defaultValue);
    }

    // 用声明表里的定义构造：键与默认值都取自 SettingDef
    public NightMode(SettingDef<Integer> def) {
        this(def.getKey(), def.getDefaultValue());
    }

    @Override
    public void set(Integer value) {
        super.set(value);
        handle();
    }

    public void handle() {
        AppCompatDelegate.setDefaultNightMode(get() - 1);
    }
}
