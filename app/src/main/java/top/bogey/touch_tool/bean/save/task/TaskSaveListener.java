package top.bogey.touch_tool.bean.save.task;

import top.bogey.touch_tool.bean.task.Task;

public interface TaskSaveListener {
    void onCreate(Task task);

    void onUpdate(Task task);

    void onRemove(Task task);

    /** 老任务摘要补完：列表可以按摘要重排/补充（默认空实现，兼容既有监听者） */
    default void onMigrated() {
    }
}
