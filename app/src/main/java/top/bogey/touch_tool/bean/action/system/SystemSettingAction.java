package top.bogey.touch_tool.bean.action.system;

import android.Manifest;
import android.content.pm.PackageManager;
import android.provider.Settings;

import com.google.gson.JsonObject;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.utils.AppLog;

/**
 * 系统设置动作：单卡写任意高频系统设置项，通道可选自动（API 优先、失败回退 Shell）/系统 API/Shell（root/Shizuku）。
 * 注意：设置项数组 R.array.system_setting_items 与下方 SETTINGS 列表必须按同一顺序同步维护，顺序错位会写错设置项。
 */
public class SystemSettingAction extends ExecuteAction {
    // 写入通道：1=系统 API 2=Shell（其余按自动：API 优先、失败回退 Shell）
    public final static int CHANNEL_API = 1;
    public final static int CHANNEL_SHELL = 2;

    // 设置项映射表：顺序与 R.array.system_setting_items 一一对应（在 check() 里做长度校验）
    private final static List<SettingDef> SETTINGS = List.of(
            new SettingDef(Settings.System.SCREEN_BRIGHTNESS, "system", SettingType.INT),
            new SettingDef(Settings.System.SCREEN_BRIGHTNESS_MODE, "system", SettingType.INT),
            new SettingDef(Settings.System.SCREEN_OFF_TIMEOUT, "system", SettingType.INT),
            new SettingDef(Settings.System.ACCELEROMETER_ROTATION, "system", SettingType.INT),
            new SettingDef(Settings.System.FONT_SCALE, "system", SettingType.FLOAT),
            new SettingDef(Settings.System.HAPTIC_FEEDBACK_ENABLED, "system", SettingType.INT),
            new SettingDef(Settings.System.SOUND_EFFECTS_ENABLED, "system", SettingType.INT),
            new SettingDef(Settings.System.VIBRATE_ON, "system", SettingType.INT),
            new SettingDef("pointer_speed", "system", SettingType.FLOAT),
            new SettingDef(Settings.System.TIME_12_24, "system", SettingType.STRING),
            new SettingDef(Settings.System.RINGTONE, "system", SettingType.STRING),
            new SettingDef(Settings.System.NOTIFICATION_SOUND, "system", SettingType.STRING),
            new SettingDef(Settings.Global.AUTO_TIME, "global", SettingType.INT),
            new SettingDef("zen_mode", "global", SettingType.INT),
            new SettingDef(Settings.Global.AIRPLANE_MODE_ON, "global", SettingType.INT),
            new SettingDef(Settings.Global.STAY_ON_WHILE_PLUGGED_IN, "global", SettingType.INT),
            new SettingDef(Settings.Global.WINDOW_ANIMATION_SCALE, "global", SettingType.FLOAT),
            new SettingDef(Settings.Global.TRANSITION_ANIMATION_SCALE, "global", SettingType.FLOAT),
            new SettingDef(Settings.Global.ANIMATOR_DURATION_SCALE, "global", SettingType.FLOAT),
            new SettingDef(Settings.Secure.DEFAULT_INPUT_METHOD, "secure", SettingType.STRING)
    );

    private final transient Pin settingPin = new NotLinkAblePin(new PinSingleSelect(R.array.system_setting_items), R.string.system_setting_action_item);
    private final transient Pin valuePin = new Pin(new PinString(), R.string.system_setting_action_value);
    private final transient Pin channelPin = new NotLinkAblePin(new PinSingleSelect(R.array.system_setting_channel), R.string.system_setting_action_channel, false, false, true);

    public SystemSettingAction() {
        super(ActionType.SYSTEM_SETTING);
        addPins(settingPin, valuePin, channelPin);
    }

    public SystemSettingAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(settingPin, valuePin, channelPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        int index = settingPin.getValue(PinSingleSelect.class).getIndex();
        if (index < 0 || index >= SETTINGS.size()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.system_setting_action_fail, "设置项无效"));
            executeNext(runnable, outPin);
            return;
        }

        SettingDef def = SETTINGS.get(index);
        PinString valueObject = getPinValue(runnable, valuePin);
        String value = valueObject.getValue();
        if (value == null || value.isEmpty()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.system_setting_action_fail, "设置值为空"));
            executeNext(runnable, outPin);
            return;
        }

        int channel = channelPin.getValue(PinSingleSelect.class).getIndex();

        // 自动：API 优先，失败回退 Shell；API：只走系统接口；Shell：只走 root/Shizuku
        boolean apiOk = writeApi(def, value);
        if (channel == CHANNEL_API) {
            runnable.addLog(apiOk ? successLog(def, value) : MainApplication.getInstance().getString(R.string.system_setting_action_api_no_permission));
        } else if (channel == CHANNEL_SHELL) {
            writeShell(runnable, def, value);
        } else {
            if (apiOk) {
                runnable.addLog(successLog(def, value));
            } else {
                writeShell(runnable, def, value);
            }
        }
        executeNext(runnable, outPin);
    }

    // 系统 API 写入：System 需要 WRITE_SETTINGS，Secure/Global 需要 WRITE_SECURE_SETTINGS
    private boolean writeApi(SettingDef def, String value) {
        try {
            if ("system".equals(def.namespace)) {
                if (!Settings.System.canWrite(MainApplication.getInstance())) return false;
                switch (def.type) {
                    case INT -> Settings.System.putInt(MainApplication.getInstance().getContentResolver(), def.key, Integer.parseInt(value.trim()));
                    case FLOAT -> Settings.System.putFloat(MainApplication.getInstance().getContentResolver(), def.key, Float.parseFloat(value.trim()));
                    case STRING -> Settings.System.putString(MainApplication.getInstance().getContentResolver(), def.key, value);
                }
            } else {
                if (MainApplication.getInstance().checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) {
                    return false;
                }
                if ("global".equals(def.namespace)) {
                    switch (def.type) {
                        case INT -> Settings.Global.putInt(MainApplication.getInstance().getContentResolver(), def.key, Integer.parseInt(value.trim()));
                        case FLOAT -> Settings.Global.putFloat(MainApplication.getInstance().getContentResolver(), def.key, Float.parseFloat(value.trim()));
                        case STRING -> Settings.Global.putString(MainApplication.getInstance().getContentResolver(), def.key, value);
                    }
                } else {
                    switch (def.type) {
                        case INT -> Settings.Secure.putInt(MainApplication.getInstance().getContentResolver(), def.key, Integer.parseInt(value.trim()));
                        case FLOAT -> Settings.Secure.putFloat(MainApplication.getInstance().getContentResolver(), def.key, Float.parseFloat(value.trim()));
                        case STRING -> Settings.Secure.putString(MainApplication.getInstance().getContentResolver(), def.key, value);
                    }
                }
            }
            return true;
        } catch (Exception e) {
            AppLog.e("系统设置", "API 写入失败", e);
            return false;
        }
    }

    // Shell 通道：settings put <namespace> <key> <value>（root/Shizuku 二选一由 SuperUser 决定）
    private void writeShell(TaskRunnable runnable, SettingDef def, String value) {
        if (!SuperUser.getInstance().isValid()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.system_setting_action_shell_invalid));
            return;
        }
        CmdResult result = SuperUser.getInstance().runCommand("settings put " + def.namespace + " " + def.key + " " + value);
        if (result != null && result.getResult()) {
            runnable.addLog(successLog(def, value));
        } else {
            runnable.addLog(MainApplication.getInstance().getString(R.string.system_setting_action_fail, result == null ? "" : result.getOutput()));
        }
    }

    private String successLog(SettingDef def, String value) {
        return MainApplication.getInstance().getString(R.string.system_setting_action_success, def.key, value);
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        // 数组与映射表必须同长：条目数不一致时说明两侧没同步维护，会按错位写错设置项
        if (settingPin.getValue(PinSingleSelect.class).getOptions().size() != SETTINGS.size()) {
            result.addResult(ActionCheckResult.ResultType.ERROR, R.string.system_setting_action_items_mismatch);
        }
    }

    // 设置项定义：key + 命名空间 + 值类型
    private static class SettingDef {
        final String key;
        final String namespace;
        final SettingType type;

        SettingDef(String key, String namespace, SettingType type) {
            this.key = key;
            this.namespace = namespace;
            this.type = type;
        }
    }

    private enum SettingType {
        INT, FLOAT, STRING
    }
}
