package top.bogey.touch_tool.bean.action.node;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.AppUtil;

public class ExportUiTreeAction extends ExecuteAction {
    private final transient Pin xmlPin = new Pin(new PinString(), R.string.export_ui_tree_action_xml, true);

    public ExportUiTreeAction() {
        super(ActionType.EXPORT_UI_TREE);
        addPins(xmlPin);
    }

    public ExportUiTreeAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(xmlPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null) {
            xmlPin.getValue(PinString.class).setValue("");
            executeNext(runnable, outPin);
            return;
        }

        AccessibilityNodeInfo root = AppUtil.getActiveWindow(service, runnable.requireDisplay());
        if (root == null) {
            xmlPin.getValue(PinString.class).setValue("");
            executeNext(runnable, outPin);
            return;
        }

        // 自行序列化无障碍树为 uiautomator 风格的 XML，不使用隐藏接口
        StringBuilder builder = new StringBuilder("<?xml version='1.0' encoding='UTF-8'?>\n");
        builder.append("<hierarchy>\n");
        dumpNode(root, 1, builder, 0);
        builder.append("</hierarchy>\n");
        xmlPin.getValue(PinString.class).setValue(builder.toString());
        executeNext(runnable, outPin);
    }

    // 递归序列化单个节点：depth 控制缩进，index 为兄弟节点序号
    private void dumpNode(AccessibilityNodeInfo node, int depth, StringBuilder builder, int index) {
        if (node == null) return;

        // 元素名用 className，清洗成合法 XML 标签名
        String name = tagName(node.getClassName());

        // 缩进与开标签
        appendIndent(builder, depth);
        builder.append("<").append(name);
        appendAttribute(builder, "index", String.valueOf(index));
        appendAttribute(builder, "text", text(node.getText()));
        appendAttribute(builder, "resource-id", node.getViewIdResourceName());
        appendAttribute(builder, "class", text(node.getClassName()));
        appendAttribute(builder, "package", text(node.getPackageName()));
        appendAttribute(builder, "content-desc", text(node.getContentDescription()));
        appendAttribute(builder, "checkable", String.valueOf(node.isCheckable()));
        appendAttribute(builder, "checked", String.valueOf(node.isChecked()));
        appendAttribute(builder, "clickable", String.valueOf(node.isClickable()));
        appendAttribute(builder, "enabled", String.valueOf(node.isEnabled()));
        appendAttribute(builder, "focusable", String.valueOf(node.isFocusable()));
        appendAttribute(builder, "focused", String.valueOf(node.isFocused()));
        appendAttribute(builder, "scrollable", String.valueOf(node.isScrollable()));
        appendAttribute(builder, "long-clickable", String.valueOf(node.isLongClickable()));
        appendAttribute(builder, "password", String.valueOf(node.isPassword()));
        appendAttribute(builder, "selected", String.valueOf(node.isSelected()));

        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        appendAttribute(builder, "bounds", "[" + bounds.left + "," + bounds.top + "][" + bounds.right + "," + bounds.bottom + "]");
        builder.append(">\n");

        // 直接用原生 getChildCount/getChild 遍历，避开 NodeInfo 缓存与实时子数量错位的问题
        for (int i = 0; i < node.getChildCount(); i++) {
            dumpNode(node.getChild(i), depth + 1, builder, i);
        }

        // 缩进与闭标签
        appendIndent(builder, depth);
        builder.append("</").append(name).append(">\n");
    }

    // 追加缩进，每层两个空格
    private static void appendIndent(StringBuilder builder, int depth) {
        for (int i = 0; i < depth; i++) {
            builder.append("  ");
        }
    }

    // 追加属性，值为空则跳过
    private static void appendAttribute(StringBuilder builder, String key, String value) {
        if (value == null || value.isEmpty()) return;
        builder.append(" ").append(key).append("=\"").append(escape(value)).append("\"");
    }

    // 转义 XML 特殊字符
    private static String escape(String value) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&': builder.append("&amp;"); break;
                case '<': builder.append("&lt;"); break;
                case '>': builder.append("&gt;"); break;
                case '"': builder.append("&quot;"); break;
                case '\'': builder.append("&apos;"); break;
                default: builder.append(c);
            }
        }
        return builder.toString();
    }

    // CharSequence 转字符串，null 返回 null
    private static String text(CharSequence value) {
        return value == null ? null : value.toString();
    }

    // className 清洗成合法 XML 标签名：非法字符替换为下划线，数字开头补 n 前缀，null/空回退 node
    private static String tagName(CharSequence className) {
        String name = className == null ? null : className.toString();
        if (name == null || name.isEmpty()) return "node";

        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (i == 0 && Character.isDigit(c)) builder.append('n');
            if (Character.isLetterOrDigit(c) || c == '-' || c == '_' || c == '.') {
                builder.append(c);
            } else {
                builder.append('_');
            }
        }
        return builder.toString();
    }
}
