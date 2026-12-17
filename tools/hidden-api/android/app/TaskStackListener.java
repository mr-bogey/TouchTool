package android.app;

// 编译期隐藏 API 桩：运行时由系统的 android.app.TaskStackListener 提供实现。
// 这里只声明我们实际会覆盖/调用的成员，不能打包进 APK（compileOnly）。
public class TaskStackListener {
    public TaskStackListener() {
    }

    public void onTaskStackChanged() {
    }

    public Object getListener() {
        return null;
    }
}
