package top.bogey.touch_tool.service;

// 任务执行观察者（C6）：订阅注册表里的开始/停止/结束事件，供悬浮窗刷新、任务列表状态等使用
public interface ITaskExeObserver {
    default void onStart(TaskExecutionRegistry.TaskExecution execution) {
    }

    default void onStop(TaskExecutionRegistry.TaskExecution execution) {
    }

    default void onFinish(TaskExecutionRegistry.TaskExecution execution) {
    }
}
