package top.bogey.touch_tool.utils.tree;

import top.bogey.touch_tool.bean.other.NodeInfo;

// 节点过滤条件：可组合，深度由遍历方传入
public interface NodeFilter {
    boolean accept(NodeInfo node, int depth);
}
