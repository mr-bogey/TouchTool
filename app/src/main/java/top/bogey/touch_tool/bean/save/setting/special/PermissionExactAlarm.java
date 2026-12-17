package top.bogey.touch_tool.bean.save.setting.special;

import android.os.Build;

import top.bogey.touch_tool.bean.save.setting.SettingDef;
import top.bogey.touch_tool.bean.save.setting.SettingSave;

public class PermissionExactAlarm extends SettingSave<Boolean> {

    public PermissionExactAlarm(String key, Boolean defaultValue) {
        super(key, defaultValue);
    }

    // 用声明表里的定义构造：键与默认值都取自 SettingDef
    public PermissionExactAlarm(SettingDef<Boolean> def) {
        this(def.getKey(), def.getDefaultValue());
    }

    @Override
    public Boolean get() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        return super.get();
    }
}
