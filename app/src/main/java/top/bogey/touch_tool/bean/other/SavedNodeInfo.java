package top.bogey.touch_tool.bean.other;

import android.graphics.Rect;

import java.util.ArrayList;
import java.util.List;

public class SavedNodeInfo {
    public final List<SavedNodeInfo> children = new ArrayList<>();

    public String clazz;
    public String id;
    public int index;

    public String text;
    public String desc;
    public boolean usable;
    public boolean visible;
    public Rect area;

    // 控件状态标志：老 .ttl 存档缺省这些字段（Gson 取 false），导入后过滤显示可能不准确，但执行链路不受影响
    public boolean clickable, longClickable, editable, checkable, checked, focusable, focused, selected, enabled;

    public SavedNodeInfo(NodeInfo nodeInfo) {
        clazz = nodeInfo.clazz;
        id = nodeInfo.id;
        index = nodeInfo.index;

        text = nodeInfo.text;
        desc = nodeInfo.desc;
        usable = nodeInfo.usable;
        visible = nodeInfo.visible;
        area = nodeInfo.area;
        clickable = nodeInfo.clickable;
        longClickable = nodeInfo.longClickable;
        editable = nodeInfo.editable;
        checkable = nodeInfo.checkable;
        checked = nodeInfo.checked;
        focusable = nodeInfo.focusable;
        focused = nodeInfo.focused;
        selected = nodeInfo.selected;
        enabled = nodeInfo.enabled;

        for (NodeInfo child : nodeInfo.getChildren()) {
            children.add(new SavedNodeInfo(child));
        }
    }
}
