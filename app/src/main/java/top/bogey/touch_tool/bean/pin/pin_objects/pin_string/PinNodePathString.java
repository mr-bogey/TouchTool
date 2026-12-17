package top.bogey.touch_tool.bean.pin.pin_objects.pin_string;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Stack;

import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.other.SimpleNodeInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;

public class PinNodePathString extends PinString {

    // 打分回退的深度上限，防止深层 WebView 树失控
    private static final int MAX_MATCH_DEPTH = 30;
    // 总分为 30 时代表至少有一段 id 强匹配，作为回退的接受门槛
    private static final int MIN_MATCH_SCORE = 30;

    public PinNodePathString() {
        super(PinSubType.NODE_PATH);
    }

    protected PinNodePathString(PinSubType subType) {
        super(subType);
    }

    protected PinNodePathString(PinSubType subType, String value) {
        super(subType, value);
    }

    public PinNodePathString(String str) {
        super(PinSubType.NODE_PATH, str);
    }

    public PinNodePathString(JsonObject jsonObject) {
        super(jsonObject);
    }

    public NodeInfo findNode(List<NodeInfo> roots, boolean fullPath) {
        if (value == null || value.isEmpty()) return null;
        String[] paths = value.split("\n");
        if (paths.length == 0) return null;
        List<SimpleNodeInfo> pathNodes = new ArrayList<>();
        for (String string : paths) {
            SimpleNodeInfo nodeInfo = new SimpleNodeInfo(string);
            pathNodes.add(nodeInfo);
        }

        for (NodeInfo window : roots) {
            int index = 0;
            SimpleNodeInfo nodeInfo = pathNodes.get(index);
            // 先判断根节点是否匹配
            if (nodeInfo.matchRootNode(window, fullPath)) {
                index++;

                while (index < pathNodes.size() && window != null) {
                    nodeInfo = pathNodes.get(index);
                    window = window.findChild(nodeInfo, fullPath);
                    index++;
                }
                if (window != null) return window;
            }
        }
        // 精确匹配失败后，打分回退（仅非全路径模式，兼容 Compose/Web 的 index 漂移）
        if (!fullPath) return findNodeScored(roots, pathNodes);
        return null;
    }

    // 单段打分：同 id（含继承 id）强匹配 30；class 相同 3；index 相同 +1；不可比 -1
    private static int scoreSegment(SimpleNodeInfo target, NodeInfo candidate) {
        String targetId = target.id;
        if (targetId != null && !targetId.isEmpty()) {
            if (Objects.equals(targetId, candidate.id) || Objects.equals(targetId, candidate.getInheritedId())) return 30;
            return -1;
        }
        int score = 0;
        if (Objects.equals(target.clazz, candidate.clazz)) score += 3;
        if (target.index > 1 && target.index == candidate.index) score += 1;
        return score;
    }

    // 从候选节点沿父链对齐目标路径段（ti 为当前目标段下标，自叶向根）；out[0] 记录是否出现 id 锚点
    private static int matchPath(NodeInfo node, List<SimpleNodeInfo> targets, int ti, int depth, int[] out) {
        if (ti < 0) return 0;
        if (node == null || depth > MAX_MATCH_DEPTH) return -1;
        int score = scoreSegment(targets.get(ti), node);
        if (score < 0) {
            // 本段不可比：跳过候选树上多出来的祖先，继续对齐同一目标段
            return matchPath(node.getParent(), targets, ti, depth + 1, out);
        }
        if (score == 30) out[0] = 1;
        NodeInfo parent = node.getParent();
        if (parent == null) return ti == 0 ? score : -1;   // 到根仍未对齐完 → 失败
        int rest = matchPath(parent, targets, ti - 1, depth + 1, out);
        return rest < 0 ? -1 : rest + score;
    }

    // 打分回退：枚举整棵候选树，取全局最高分（须含 id 锚点）
    private NodeInfo findNodeScored(List<NodeInfo> roots, List<SimpleNodeInfo> targets) {
        NodeInfo best = null;
        int bestScore = 0;
        SimpleNodeInfo last = targets.get(targets.size() - 1);
        for (NodeInfo root : roots) {
            // DFS 枚举，只对「能作为路径叶段的节点」向上对齐
            Stack<NodeInfo> stack = new Stack<>();
            stack.push(root);
            int depth = 0;
            while (!stack.isEmpty() && depth <= MAX_MATCH_DEPTH) {
                depth++;
                int size = stack.size();
                for (int i = 0; i < size; i++) {
                    NodeInfo node = stack.pop();
                    if (node == null) continue;
                    if (scoreSegment(last, node) >= 0) {
                        int[] anchor = new int[1];
                        int score = matchPath(node, targets, targets.size() - 1, 0, anchor);
                        if (anchor[0] == 1 && score >= MIN_MATCH_SCORE && score > bestScore) { best = node; bestScore = score; }
                    }
                    stack.addAll(node.getChildren());
                }
            }
        }
        return best;
    }

    public void setValue(NodeInfo nodeInfo) {
        StringBuilder builder = new StringBuilder();
        int index = 0;
        while (nodeInfo != null) {
            builder.insert(0, nodeInfo.toPathString() + "\n");
            index++;
            if (index > Byte.MAX_VALUE) {
                setValue((String) null);
                return;
            }
            nodeInfo = nodeInfo.getParent();
        }
        setValue(builder.toString().trim());
    }

    public String getSimpleValue() {
        return getSimpleValue(1, false);
    }

    public String getSimpleValue(int lines, boolean ellipsis) {
        if (value == null) return "";
        String[] strings = value.split("\n");
        if (lines >= strings.length) return value;
        StringBuilder builder = new StringBuilder();
        if (ellipsis) builder.append("…");
        for (int i = lines; i >= 1; i--) {
            builder.append(strings[strings.length - i]).append("\n");
        }
        return builder.toString().trim();
    }
}
