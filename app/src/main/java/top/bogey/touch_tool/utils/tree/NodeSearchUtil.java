package top.bogey.touch_tool.utils.tree;

import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import top.bogey.touch_tool.bean.other.NodeInfo;

// 控件树搜索：DFS/BFS、精确 id 快路径、命中校验重试、窗口内容指纹
public class NodeSearchUtil {
    public final static int DEFAULT_MAX_DEPTH = 40;
    public final static int DEFAULT_LIMIT = 200;
    // 简单标识符才走 findAccessibilityNodeInfosByViewId 快路径（带正则元字符时无法精确查找）
    private final static Pattern SIMPLE_ID = Pattern.compile("^[A-Za-z_][A-Za-z0-9_.]*$");

    private NodeSearchUtil() {
    }

    // 全部窗口搜索，返回命中节点
    public static List<NodeInfo> searchWindows(NodeFilter filter, boolean breadthFirst, int maxDepth, int limit) {
        return searchWindows(Display.DEFAULT_DISPLAY, filter, breadthFirst, maxDepth, limit);
    }

    // 按屏搜索：displayId 为主屏时与原逻辑一致，虚拟屏只搜该屏窗口
    public static List<NodeInfo> searchWindows(int displayId, NodeFilter filter, boolean breadthFirst, int maxDepth, int limit) {
        List<NodeInfo> result = new ArrayList<>();
        int depth = maxDepth <= 0 ? DEFAULT_MAX_DEPTH : maxDepth;
        int cap = limit <= 0 ? DEFAULT_LIMIT : limit;
        for (NodeInfo window : NodeInfo.getWindows(displayId)) {
            if (window == null) continue;
            collect(window, filter, breadthFirst, depth, cap, result);
            if (result.size() >= cap) break;
        }
        return result;
    }

    // 首个命中 + 命中校验：节点失效（refresh 失败）时重搜，最多重试 retry 次
    public static NodeInfo findFirstVerified(NodeFilter filter, boolean breadthFirst, int maxDepth, int retry) {
        return findFirstVerified(Display.DEFAULT_DISPLAY, filter, breadthFirst, maxDepth, retry);
    }

    // 按屏的首个命中 + 命中校验
    public static NodeInfo findFirstVerified(int displayId, NodeFilter filter, boolean breadthFirst, int maxDepth, int retry) {
        int tries = Math.max(retry, 0) + 1;
        for (int i = 0; i < tries; i++) {
            List<NodeInfo> nodes = searchWindows(displayId, filter, breadthFirst, maxDepth, 1);
            if (nodes.isEmpty()) return null;
            NodeInfo node = nodes.get(0);
            if (!node.isStale()) return node;
        }
        return null;
    }

    // 精确 id 快路径：每个窗口根先按 viewId 查，命中不了再退回全树遍历
    public static List<NodeInfo> searchByViewId(String viewId, NodeFilter filter, int limit) {
        return searchByViewId(Display.DEFAULT_DISPLAY, viewId, filter, limit);
    }

    // 按屏的 viewId 快路径
    public static List<NodeInfo> searchByViewId(int displayId, String viewId, NodeFilter filter, int limit) {
        List<NodeInfo> result = new ArrayList<>();
        if (viewId == null || !SIMPLE_ID.matcher(viewId).matches()) return result;
        int cap = limit <= 0 ? DEFAULT_LIMIT : limit;

        for (NodeInfo window : NodeInfo.getWindows(displayId)) {
            if (window == null || window.node == null) continue;
            CharSequence packageName = window.node.getPackageName();
            if (packageName == null) continue;

            List<AccessibilityNodeInfo> found;
            try {
                found = window.node.findAccessibilityNodeInfosByViewId(packageName + ":id/" + viewId);
            } catch (Exception e) {
                continue;
            }
            if (found == null) continue;

            for (AccessibilityNodeInfo node : found) {
                if (node == null) continue;
                NodeInfo info = new NodeInfo(node);
                if (filter == null || filter.accept(info, 0)) result.add(info);
                if (result.size() >= cap) return result;
            }
        }
        return result;
    }

    // 窗口内容指纹：文本/描述/类名/id 与子节点数，用于「滚动到底」与「界面稳定」判断
    public static long fingerprint() {
        return fingerprint(Display.DEFAULT_DISPLAY);
    }

    // 按屏的窗口内容指纹
    public static long fingerprint(int displayId) {
        long hash = 1125899906842597L;
        for (NodeInfo window : NodeInfo.getWindows(displayId)) {
            if (window == null) continue;
            hash = 31 * hash + fingerprint(window, 0);
        }
        return hash;
    }

    private static long fingerprint(NodeInfo node, int depth) {
        long hash = nodeHash(node);
        if (depth >= 30) return hash;
        for (NodeInfo child : node.materializedChildren()) {
            hash = 31 * hash + fingerprint(child, depth + 1);
        }
        return hash;
    }

    private static long nodeHash(NodeInfo node) {
        long hash = 17;
        hash = 31 * hash + (node.clazz == null ? 0 : node.clazz.hashCode());
        hash = 31 * hash + (node.id == null ? 0 : node.id.hashCode());
        hash = 31 * hash + (node.text == null ? 0 : node.text.hashCode());
        hash = 31 * hash + (node.desc == null ? 0 : node.desc.hashCode());
        hash = 31 * hash + node.getChildCount();
        return hash;
    }

    private record DepthNode(NodeInfo node, int depth) {
    }

    private static void collect(NodeInfo root, NodeFilter filter, boolean breadthFirst, int maxDepth, int limit, List<NodeInfo> out) {
        if (breadthFirst) {
            ArrayDeque<DepthNode> queue = new ArrayDeque<>();
            queue.add(new DepthNode(root, 0));
            while (!queue.isEmpty() && out.size() < limit) {
                DepthNode current = queue.poll();
                if (filter == null || filter.accept(current.node, current.depth)) out.add(current.node);
                if (current.depth >= maxDepth) continue;
                for (NodeInfo child : current.node.materializedChildren()) {
                    queue.add(new DepthNode(child, current.depth + 1));
                }
            }
        } else {
            ArrayDeque<DepthNode> stack = new ArrayDeque<>();
            stack.push(new DepthNode(root, 0));
            while (!stack.isEmpty() && out.size() < limit) {
                DepthNode current = stack.pop();
                if (filter == null || filter.accept(current.node, current.depth)) out.add(current.node);
                if (current.depth >= maxDepth) continue;
                List<NodeInfo> children = current.node.materializedChildren();
                // 逆序入栈，出栈顺序才是从左到右
                for (int i = children.size() - 1; i >= 0; i--) {
                    stack.push(new DepthNode(children.get(i), current.depth + 1));
                }
            }
        }
    }
}
