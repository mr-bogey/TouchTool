package top.bogey.touch_tool.bean.save.setting.special;

import top.bogey.touch_tool.bean.save.setting.SettingDef;
import top.bogey.touch_tool.bean.save.setting.SettingSave;

public class AppRunTimes extends SettingSave<Integer> {

    public AppRunTimes(String key, Integer defaultValue) {
        super(key, defaultValue);
    }

    // 用声明表里的定义构造：键与默认值都取自 SettingDef
    public AppRunTimes(SettingDef<Integer> def) {
        this(def.getKey(), def.getDefaultValue());
    }

    public void add() {
        set(get() + 1);
    }
}
