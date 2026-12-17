package top.bogey.touch_tool.bean.other;

import java.util.function.Predicate;

// 控件状态过滤器：供节点选择器过滤命中与树展示；同时实现 Predicate 以便直接传给过滤入口
public enum NodeFilter implements Predicate<NodeInfo> {
    ALL(node -> true),
    CLICKABLE(node -> node.clickable),
    EDITABLE(node -> node.editable),
    CHECKABLE(node -> node.checkable),
    CHECKED(node -> node.checked),
    FOCUSABLE(node -> node.focusable),
    FOCUSED(node -> node.focused),
    SELECTED(node -> node.selected),
    ENABLED(node -> node.enabled),
    DISABLED(node -> !node.enabled),
    VISIBLE(node -> node.visible),
    INVISIBLE(node -> !node.visible);

    private final Predicate<NodeInfo> predicate;

    NodeFilter(Predicate<NodeInfo> predicate) {
        this.predicate = predicate;
    }

    @Override
    public boolean test(NodeInfo nodeInfo) {
        return predicate.test(nodeInfo);
    }
}
