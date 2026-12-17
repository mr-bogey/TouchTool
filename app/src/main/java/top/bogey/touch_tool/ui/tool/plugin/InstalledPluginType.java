package top.bogey.touch_tool.ui.tool.plugin;

import androidx.annotation.StringRes;

import top.bogey.touch_tool.R;

// 已安装插件协议：每个 action 对应一类插件；新插件在这里登记后再补清单 <queries>
public enum InstalledPluginType {
    OCR("top.bogey.ocr.OcrService", R.string.installed_plugin_kind_ocr),
    YOLO("top.bogey.yolo", R.string.installed_plugin_kind_yolo);

    private final String action;
    @StringRes
    private final int labelRes;

    InstalledPluginType(String action, @StringRes int labelRes) {
        this.action = action;
        this.labelRes = labelRes;
    }

    public String getAction() {
        return action;
    }

    public int getLabelRes() {
        return labelRes;
    }
}
