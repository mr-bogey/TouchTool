package top.bogey.touch_tool.ui.blueprint.undo;

import java.util.ArrayDeque;
import java.util.Deque;

// 命令 + 双栈：历史是编辑会话级，切任务/退出页面时由 BlueprintView 清空
public class BlueprintUndoManager {
    public interface OnChangedListener {
        void onChanged();
    }

    private static final int MAX_HISTORY = 50;

    private final Deque<UndoCommand> undoStack = new ArrayDeque<>();
    private final Deque<UndoCommand> redoStack = new ArrayDeque<>();

    // 命令执行期间抑制新的记录：命令内部会复用 addCard/removeCard 等单入口
    private boolean applying = false;
    private OnChangedListener listener;

    public void setOnChangedListener(OnChangedListener listener) {
        this.listener = listener;
    }

    public boolean isApplying() {
        return applying;
    }

    // 记录一条新命令；同一个针脚的连续值编辑合并为一条（只更新 after）
    public void record(UndoCommand command) {
        if (applying || command == null) return;

        if (command instanceof PinValueCommand next
                && !undoStack.isEmpty()
                && undoStack.peek() instanceof PinValueCommand previous
                && previous.merge(next)) {
            redoStack.clear();
            notifyChanged();
            return;
        }
        if (command instanceof PropertyCommand next
                && !undoStack.isEmpty()
                && undoStack.peek() instanceof PropertyCommand previous
                && previous.merge(next)) {
            redoStack.clear();
            notifyChanged();
            return;
        }

        undoStack.push(command);
        while (undoStack.size() > MAX_HISTORY) {
            undoStack.removeLast();
        }
        redoStack.clear();
        notifyChanged();
    }

    public boolean undo() {
        if (applying || undoStack.isEmpty()) return false;
        UndoCommand command = undoStack.pop();
        applying = true;
        try {
            command.undo();
        } finally {
            applying = false;
        }
        // 任务代码撤销会整树替换，redo 栈里引用的旧对象已失效
        if (command instanceof TaskCodeApplyCommand) redoStack.clear();
        redoStack.push(command);
        notifyChanged();
        return true;
    }

    public boolean redo() {
        if (applying || redoStack.isEmpty()) return false;
        UndoCommand command = redoStack.pop();
        applying = true;
        try {
            command.redo();
        } finally {
            applying = false;
        }
        undoStack.push(command);
        notifyChanged();
        return true;
    }

    public boolean canUndo() {
        return !undoStack.isEmpty();
    }

    public boolean canRedo() {
        return !redoStack.isEmpty();
    }

    public String getUndoLabel() {
        UndoCommand command = undoStack.peek();
        return command == null ? "" : command.getLabel();
    }

    public String getRedoLabel() {
        UndoCommand command = redoStack.peek();
        return command == null ? "" : command.getLabel();
    }

    public void clear() {
        if (undoStack.isEmpty() && redoStack.isEmpty()) return;
        undoStack.clear();
        redoStack.clear();
        notifyChanged();
    }

    private void notifyChanged() {
        if (listener != null) listener.onChanged();
    }
}
