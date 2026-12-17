package top.bogey.touch_tool.ui.blueprint.undo;

// 蓝图编辑的一步可撤销操作：只操作内存模型，视图刷新由 CardLayoutView 统一处理
public interface UndoCommand {
    // 反向应用，可重复执行
    void undo();

    // 正向应用，可重复执行
    void redo();

    // 供历史提示/无障碍使用
    default String getLabel() {
        return "";
    }
}
