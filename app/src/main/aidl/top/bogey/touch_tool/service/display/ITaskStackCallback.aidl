// ITaskStackCallback.aidl
package top.bogey.touch_tool.service.display;

// 特权进程 → App：任务栈变化（主屏顶部任务）。oneway 避免查询/回调把 Binder 线程卡住。
oneway interface ITaskStackCallback {
    void onTaskStackChanged(int displayId, int taskId, String packageName, String activityName);
    void onTaskEvent(int taskId, boolean restartFromHome);
}
