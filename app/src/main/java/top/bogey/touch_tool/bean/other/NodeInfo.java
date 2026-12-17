package top.bogey.touch_tool.bean.other;

import android.graphics.Rect;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Stack;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.tree.ITreeNodeData;

public class NodeInfo extends SimpleNodeInfo implements ITreeNodeData {
    public final transient AccessibilityNodeInfo node;

    public transient NodeInfo parent;
    private final transient List<NodeInfo> children = new ArrayList<>();

    public String text;
    public String desc;
    public boolean usable;
    public boolean visible;
    public Rect area;

    // 自身无 id 时继承的最近祖先 id，仅用于路径与匹配
    public transient String inheritedId;

    // 控件状态原始标志：从无障碍节点拷贝，供状态过滤器与信息展示使用
    public boolean clickable, longClickable, editable, checkable, checked, focusable, focused, selected, enabled;


    public NodeInfo(AccessibilityNodeInfo node) {
        this.node = node;

        CharSequence className = node.getClassName();
        if (className != null) clazz = className.toString();

        id = node.getViewIdResourceName();

        CharSequence nodeText = node.getText();
        if (nodeText != null) text = nodeText.toString();

        CharSequence nodeDesc = node.getContentDescription();
        if (nodeDesc != null) desc = nodeDesc.toString();

        usable = node.isEnabled() && (node.isClickable() || node.isLongClickable() || node.isEditable());
        visible = node.isVisibleToUser();
        clickable = node.isClickable();
        longClickable = node.isLongClickable();
        editable = node.isEditable();
        checkable = node.isCheckable();
        checked = node.isChecked();
        focusable = node.isFocusable();
        focused = node.isFocused();
        selected = node.isSelected();
        enabled = node.isEnabled();
        area = new Rect();
        node.getBoundsInScreen(area);

        for (int i = 0; i < node.getChildCount(); i++) {
            children.add(null);
        }
    }

    public NodeInfo(SavedNodeInfo savedNodeInfo) {
        parent = null;
        node = null;

        clazz = savedNodeInfo.clazz;
        id = savedNodeInfo.id;
        index = savedNodeInfo.index;

        text = savedNodeInfo.text;
        desc = savedNodeInfo.desc;
        usable = savedNodeInfo.usable;
        visible = savedNodeInfo.visible;
        area = savedNodeInfo.area;
        clickable = savedNodeInfo.clickable;
        longClickable = savedNodeInfo.longClickable;
        editable = savedNodeInfo.editable;
        checkable = savedNodeInfo.checkable;
        checked = savedNodeInfo.checked;
        focusable = savedNodeInfo.focusable;
        focused = savedNodeInfo.focused;
        selected = savedNodeInfo.selected;
        enabled = savedNodeInfo.enabled;

        for (SavedNodeInfo child : savedNodeInfo.children) {
            NodeInfo nodeInfo = new NodeInfo(child);
            children.add(nodeInfo);
            nodeInfo.parent = this;
        }
    }

    // 冻结副本构造：物化子树并断开无障碍引用，只用于展示/命中/匹配
    private NodeInfo(NodeInfo other) {
        node = null;
        clazz = other.clazz;
        id = other.id;
        index = other.index;
        text = other.text;
        desc = other.desc;
        usable = other.usable;
        visible = other.visible;
        area = new Rect(other.area);
        clickable = other.clickable;
        longClickable = other.longClickable;
        editable = other.editable;
        checkable = other.checkable;
        checked = other.checked;
        focusable = other.focusable;
        focused = other.focused;
        selected = other.selected;
        enabled = other.enabled;

        int childCount = other.node != null ? other.node.getChildCount() : other.getChildren().size();
        for (int i = 0; i < childCount; i++) {
            NodeInfo child;
            if (other.node != null) {
                // 直接取无障碍子节点，避开惰性缓存与实时子数量不一致
                AccessibilityNodeInfo childNode = other.node.getChild(i);
                child = childNode == null ? null : new NodeInfo(childNode);
            } else {
                List<NodeInfo> list = other.getChildren();
                child = i < list.size() ? list.get(i) : null;
            }
            if (child == null) continue;
            NodeInfo childCopy = new NodeInfo(child);
            childCopy.index = i + 1;
            childCopy.parent = this;
            children.add(childCopy);
        }
    }

    public int getChildCount() {
        if (node == null) return children.size();
        return node.getChildCount();
    }

    public List<NodeInfo> getChildren() {
        List<NodeInfo> children = new ArrayList<>();
        for (int i = 0; i < getChildCount(); i++) {
            NodeInfo child = getChild(i);
            if (child != null) children.add(child);
        }
        return children;
    }

    // 物化索引遍历：实时子节点数可能比缓存列表长（遍历期间控件树会变），越界一律当没有子节点，
    // 避免 getChildCount 与 getChild(i) 错位导致的跳节点/返回兄弟节点
    public List<NodeInfo> materializedChildren() {
        int size = Math.min(getChildCount(), children.size());
        List<NodeInfo> result = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            NodeInfo child = getChild(i);
            if (child != null) result.add(child);
        }
        return result;
    }

    // 命中校验：refresh 失败说明控件已从窗口移除，调用方应重新搜索
    public boolean isStale() {
        if (node == null) return false;
        try {
            return !node.refresh();
        } catch (Exception e) {
            return true;
        }
    }

    public List<NodeInfo> getCacheChildren() {
        return children;
    }

    public NodeInfo getChild(int index) {
        if (children.isEmpty()) return null;
        NodeInfo nodeInfo = children.get(index);
        if (nodeInfo == null && node != null) {
            AccessibilityNodeInfo child = node.getChild(index);
            if (child != null) {
                nodeInfo = new NodeInfo(child);
                nodeInfo.index = index + 1;
                children.set(index, nodeInfo);
            }
        }
        return nodeInfo;
    }

    public NodeInfo findUsableChild(int x, int y) {
        for (int i = getChildCount() - 1; i >= 0; i--) {
            NodeInfo child = getChild(i);
            if (child == null) continue;
            NodeInfo result = child.findUsableChild(x, y);
            if (result != null) return result;
        }
        if (area.contains(x, y) && usable && visible) return this;
        return null;
    }

    public NodeInfo getParent() {
        if (parent != null) return parent;

        if (node == null) return null;
        AccessibilityNodeInfo nodeParent = node.getParent();
        if (nodeParent == null) return null;
        parent = new NodeInfo(nodeParent);

        // 获取索引
        AccessibilityNodeInfo grandParent = nodeParent.getParent();
        if (grandParent != null) {
            for (int i = 0; i < grandParent.getChildCount(); i++) {
                AccessibilityNodeInfo child = grandParent.getChild(i);
                if (nodeParent.equals(child)) {
                    parent.index = i + 1;
                    break;
                }
            }
        }
        return parent;
    }

    // 取路径用 id：自身有 id 用自身，否则向上找最近的祖先 id
    public String getInheritedId() {
        if (inheritedId == null) {
            if (id != null && !id.isEmpty()) {
                inheritedId = id;
            } else {
                NodeInfo ancestor = getParent();
                while (ancestor != null) {
                    if (ancestor.id != null && !ancestor.id.isEmpty()) {
                        inheritedId = ancestor.id;
                        break;
                    }
                    ancestor = ancestor.getParent();
                }
            }
        }
        return inheritedId;
    }

    public NodeInfo findUsableParent() {
        NodeInfo parent = this;
        while (parent != null) {
            if (parent.usable) return parent;
            parent = parent.getParent();
        }
        return null;
    }

    public static List<NodeInfo> getWindows() {
        return getWindows(Display.DEFAULT_DISPLAY);
    }

    // 按屏取窗口根节点：蓝图选择器/预览固定用主屏，任务动作传 runnable.getDisplayId()
    public static List<NodeInfo> getWindows(int displayId) {
        List<NodeInfo> rootNodes = new ArrayList<>();
        for (AccessibilityNodeInfo window : AppUtil.getWindows(MainApplication.getInstance().getService(), displayId)) {
            rootNodes.add(new NodeInfo(window));
        }
        return rootNodes;
    }

    // 物化整棵树为冻结副本（不引用无障碍节点），供选择/展示使用
    public NodeInfo snapshot() {
        return new NodeInfo(this);
    }

    public static List<NodeInfo> snapshotWindows() {
        return snapshotWindows(Display.DEFAULT_DISPLAY);
    }

    // 按屏物化整棵树，供读取当前屏快照的动作使用
    public static List<NodeInfo> snapshotWindows(int displayId) {
        List<NodeInfo> roots = new ArrayList<>();
        for (AccessibilityNodeInfo window : AppUtil.getWindows(MainApplication.getInstance().getService(), displayId)) {
            roots.add(new NodeInfo(window).snapshot());
        }
        return roots;
    }

    public static NodeInfo getActiveWindow() {
        return getActiveWindow(Display.DEFAULT_DISPLAY);
    }

    // 按屏取活动窗口：主屏用 getRootInActiveWindow，副屏从该屏窗口里挑激活/最上层 App 窗口
    public static NodeInfo getActiveWindow(int displayId) {
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null || !service.isEnabled()) return null;
        AccessibilityNodeInfo window = AppUtil.getActiveWindow(service, displayId);
        return window == null ? null : new NodeInfo(window);
    }

    // 路径段 id 允许命中节点的继承 id（针对无 id 节点），不动共享基类
    private boolean matchNodeIdOrInherited(SimpleNodeInfo target, NodeInfo candidate) {
        if (target.matchNodeId(candidate)) return true;
        return target.id != null && Objects.equals(target.id, candidate.getInheritedId());
    }

    public NodeInfo findChild(SimpleNodeInfo nodeInfo, boolean fullPath) {
        // 先根据class，id，index一起查找
        if (nodeInfo.index > 0 && nodeInfo.index <= getChildCount()) {
            NodeInfo child = getChild(nodeInfo.index - 1);
            if (child != null) {
                if (nodeInfo.matchNodeClass(child) && matchNodeIdOrInherited(nodeInfo, child)) return child;
            }
        }

        //带标记，却没有找到，不再继续
        if (fullPath) return null;

        // 如果没找到，再根据class，id查找
        for (int i = 0; i < getChildCount(); i++) {
            NodeInfo child = getChild(i);
            if (child != null) {
                if (nodeInfo.matchNodeClass(child) && matchNodeIdOrInherited(nodeInfo, child)) return child;
            }
        }

        // 如果还是没找到，再根据class，index查找
        if (nodeInfo.index > 0 && nodeInfo.index <= getChildCount()) {
            NodeInfo child = getChild(nodeInfo.index - 1);
            if (child != null) {
                if (nodeInfo.matchNodeClass(child)) return child;
            }
        }

        //如果还是没找到，再根据class查找
        for (int i = 0; i < getChildCount(); i++) {
            NodeInfo child = getChild(i);
            if (child != null) {
                if (nodeInfo.matchNodeClass(child)) return child;
            }
        }

        return null;
    }

    public NodeInfo findChild(String className) {
        Class<?> viewClazz;
        try {
            viewClazz = Class.forName(className);
        } catch (ClassNotFoundException e) {
            return null;
        }

        Stack<NodeInfo> stack = new Stack<>();
        if (area.contains(this.area) || Rect.intersects(area, this.area)) stack.push(this);
        while (!stack.isEmpty()) {
            NodeInfo node = stack.pop();
            if (node == null) continue;

            try {
                Class<?> clazz = Class.forName(node.clazz);
                if (viewClazz.isAssignableFrom(clazz)) return node;
            } catch (ClassNotFoundException ignored) {
            }

            for (NodeInfo child : node.getChildren()) {
                if (area.contains(child.area) || Rect.intersects(area, child.area)) {
                    stack.push(child);
                }
            }
        }
        return null;
    }

    public List<NodeInfo> findChildren(Rect area, boolean justUsable) {
        List<NodeInfo> nodes = new ArrayList<>();
        Queue<NodeInfo> queue = new LinkedList<>();
        if (area.contains(this.area) || Rect.intersects(area, this.area)) queue.add(this);
        while (!queue.isEmpty()) {
            NodeInfo node = queue.poll();
            if (node == null) continue;
            if (!node.visible) continue;

            if (node.usable || !justUsable) {
                nodes.add(node);
            }

            for (NodeInfo child : node.getChildren()) {
                if (area.contains(child.area) || Rect.intersects(area, child.area)) {
                    queue.add(child);
                }
            }
        }
        return nodes;
    }

    // 按状态过滤器收集命中节点：在现有逻辑上叠加一层过滤，供选择器使用
    public List<NodeInfo> findChildren(Rect area, boolean justUsable, Predicate<NodeInfo> filter) {
        List<NodeInfo> nodes = new ArrayList<>();
        Queue<NodeInfo> queue = new LinkedList<>();
        if (area.contains(this.area) || Rect.intersects(area, this.area)) queue.add(this);
        while (!queue.isEmpty()) {
            NodeInfo node = queue.poll();
            if (node == null) continue;
            if (!node.visible) continue;

            if ((node.usable || !justUsable) && (filter == null || filter.test(node))) {
                nodes.add(node);
            }

            for (NodeInfo child : node.getChildren()) {
                if (area.contains(child.area) || Rect.intersects(area, child.area)) {
                    queue.add(child);
                }
            }
        }
        return nodes;
    }

    public void mapChildrenDepth(Map<NodeInfo, Integer> map, Rect area, int depth) {
        for (NodeInfo child : getChildren()) {
            if (area.contains(child.area) || Rect.intersects(area, child.area)) {
                map.put(child, depth);
                child.mapChildrenDepth(map, area, depth + 1);
            }
        }
    }

    public List<NodeInfo> findChildrenByText(String text, Rect area) {
        List<NodeInfo> nodes = new ArrayList<>();

        String regexMetaChars = ".*+?^$|\\[]{}()";
        boolean flag = node != null;
        for (char c : regexMetaChars.toCharArray()) {
            if (text.indexOf(c) != -1) {
                flag = false;
                break;
            }
        }

        if (flag) {
            if (area.contains(this.area) || Rect.intersects(area, this.area)) {
                if (this.text != null && this.text.contains(text)) nodes.add(this);

                List<AccessibilityNodeInfo> list = node.findAccessibilityNodeInfosByText(text);
                for (AccessibilityNodeInfo node : list) {
                    if (node == null) continue;
                    NodeInfo nodeInfo = new NodeInfo(node);
                    if (area.contains(nodeInfo.area) || Rect.intersects(area, nodeInfo.area)) {
                        nodes.add(nodeInfo);
                    }
                }
            }
        }

        if (!flag || nodes.isEmpty()) {
            Stack<NodeInfo> stack = new Stack<>();
            Pattern pattern = AppUtil.getPattern(text);
            if (area.contains(this.area) || Rect.intersects(area, this.area)) stack.push(this);
            while (!stack.isEmpty()) {
                NodeInfo node = stack.pop();
                if (node == null) continue;

                if (node.text != null) {
                    if (pattern == null) {
                        if (node.text.toLowerCase().contains(text.toLowerCase())) nodes.add(node);
                    } else {
                        if (pattern.matcher(node.text).find()) nodes.add(node);
                    }
                }

                for (NodeInfo child : node.getChildren()) {
                    if (area.contains(child.area) || Rect.intersects(area, child.area)) {
                        stack.push(child);
                    }
                }
            }
        }

        return nodes;
    }

    public List<NodeInfo> findChildrenById(String id, Rect area) {
        List<NodeInfo> nodes = new ArrayList<>();
        if (area.contains(this.area) || Rect.intersects(area, this.area)) {
            if (id.equals(this.id)) nodes.add(this);

            List<AccessibilityNodeInfo> list = new ArrayList<>();
            if (node != null) list = node.findAccessibilityNodeInfosByViewId(id);
            if (list == null || list.isEmpty()) {
                Stack<NodeInfo> stack = new Stack<>();
                stack.push(this);
                Pattern pattern = AppUtil.getPattern(id);
                while (!stack.isEmpty()) {
                    NodeInfo node = stack.pop();
                    if (node == null) continue;

                    if (node.id != null) {
                        if (pattern == null) {
                            if (node.id.toLowerCase().contains(id.toLowerCase())) nodes.add(node);
                        } else {
                            if (pattern.matcher(node.id).find()) nodes.add(node);
                        }
                    }

                    for (NodeInfo child : node.getChildren()) {
                        if (area.contains(child.area) || Rect.intersects(area, child.area)) {
                            stack.push(child);
                        }
                    }
                }
            } else {
                for (AccessibilityNodeInfo node : list) {
                    if (node == null) continue;
                    NodeInfo nodeInfo = new NodeInfo(node);
                    if (area.contains(nodeInfo.area) || Rect.intersects(area, nodeInfo.area)) {
                        nodes.add(nodeInfo);
                    }
                }
            }
        }

        return nodes;
    }

    public List<NodeInfo> findChildrenByClass(String className, Rect area) {
        List<NodeInfo> nodes = new ArrayList<>();
        Class<?> viewClazz = null;
        try {
            viewClazz = Class.forName(className);
        } catch (ClassNotFoundException ignored) {
        }

        Stack<NodeInfo> stack = new Stack<>();
        if (area.contains(this.area) || Rect.intersects(area, this.area)) stack.push(this);
        while (!stack.isEmpty()) {
            NodeInfo node = stack.pop();
            if (node == null) continue;

            if (viewClazz == null) {
                if (AppUtil.isStringContains(node.clazz, className)) nodes.add(node);
            } else {
                try {
                    Class<?> clazz = Class.forName(node.clazz);
                    if (viewClazz.isAssignableFrom(clazz)) nodes.add(node);
                } catch (ClassNotFoundException ignored) {
                }
            }

            for (NodeInfo child : node.getChildren()) {
                if (area.contains(child.area) || Rect.intersects(area, child.area)) {
                    stack.push(child);
                }
            }
        }
        return nodes;
    }


    public List<NodeInfo> findChildrenByDesc(String desc, Rect area) {
        List<NodeInfo> nodes = new ArrayList<>();

        Stack<NodeInfo> stack = new Stack<>();
        Pattern pattern = AppUtil.getPattern(desc);
        if (area.contains(this.area) || Rect.intersects(area, this.area)) stack.push(this);
        while (!stack.isEmpty()) {
            NodeInfo node = stack.pop();
            if (node == null) continue;

            if (node.desc != null) {
                if (pattern == null) {
                    if (node.desc.toLowerCase().contains(desc.toLowerCase())) nodes.add(node);
                } else {
                    if (pattern.matcher(node.desc).find()) nodes.add(node);
                }
            }

            for (NodeInfo child : node.getChildren()) {
                if (area.contains(child.area) || Rect.intersects(area, child.area)) {
                    stack.push(child);
                }
            }
        }

        return nodes;
    }

    @NonNull
    @Override
    public String toString() {
        StringBuilder builder = new StringBuilder();
        builder.append(clazz);
        if (id != null && !id.isEmpty()) builder.append("[id=").append(id).append("]");
        if (index > 1) builder.append("[").append(index).append("]");
        return builder.toString();
    }

    public String getPath() {
        StringBuilder builder = new StringBuilder();
        builder.append(clazz);
        if (id != null && !id.isEmpty()) builder.append("[id=").append(id).append("]");
        builder.append("[").append(index).append("]");
        return builder.toString();
    }

    // 生成节点路径行：与 getPath 一致，但 id 缺失时回退到继承 id，提升跨刷新匹配成功率
    public String toPathString() {
        StringBuilder builder = new StringBuilder();
        builder.append(clazz);
        String pathId = getInheritedId();
        if (pathId != null && !pathId.isEmpty()) builder.append("[id=").append(pathId).append("]");
        builder.append("[").append(index).append("]");
        return builder.toString();
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;
        NodeInfo nodeInfo = (NodeInfo) o;
        return usable == nodeInfo.usable && visible == nodeInfo.visible && Objects.equals(text, nodeInfo.text) && Objects.equals(desc, nodeInfo.desc) && Objects.equals(area, nodeInfo.area);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), text, desc, usable, visible, area);
    }

    @Override
    public List<ITreeNodeData> getChildrenData() {
        return new ArrayList<>(getChildren());
    }
}
