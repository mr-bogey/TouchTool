package top.bogey.touch_tool.service.display;

import android.view.Surface;
import android.view.MotionEvent;

import top.bogey.touch_tool.service.display.WindowTaskInfo;
import top.bogey.touch_tool.service.display.ITaskStackCallback;

// Root 模式常驻显示服务：由 su 拉起的 app_process 进程实现，App 通过广播拿到 Binder
interface IRootDisplayService {
    int createDisplay(in Surface surface, int width, int height, int densityDpi);

    boolean resizeDisplay(int displayId, in Surface surface, int width, int height, int densityDpi);

    void releaseDisplay(int displayId);

    int releaseAllDisplays();

    int startApp(int displayId, String packageName);

    boolean moveTaskToDisplay(int taskId, int displayId);

    int topTaskId(int displayId);

    boolean injectTap(int displayId, int x, int y);

    boolean injectKey(int displayId, int keyCode);

    boolean injectStroke(int displayId, in int[] xs, in int[] ys, in long[] times);

    boolean setClipboardText(String text);

    String getClipboardText();

    void clearClipboard();

    boolean injectKeyCombination(int displayId, in int[] keyCodes);

    // 方案 v3 新增：建屏预设/释放策略、flags 回显、IME 状态、按屏命令、方向锁定
    int createDisplayEx(in Surface surface, int width, int height, int densityDpi, int flagsPreset, boolean destroyContent);

    int getDisplayFlags(int displayId);

    int getDisplayImePolicy(int displayId);

    String runCommandOnDisplay(int displayId, String command);

    boolean setDisplayRotation(int displayId, int rotation);

    // 指定屏顶部可见任务的窗口信息（P0）：小窗（freeform）检测用，取不到返回 null
    WindowTaskInfo topWindowTask(int displayId);

    // 任务栈变化回调（H1）：特权进程注册 TaskStackListener，变化时把主屏顶部任务推回 App
    void registerTaskStackListener(ITaskStackCallback callback);
    void unregisterTaskStackListener(ITaskStackCallback callback);

    // 分步触摸注入（预览悬浮窗实时拖拽用）；Root 通道没有 InputManager 注入，返回 false 由客户端回退 tap/stroke
    boolean injectDown(int displayId, float x, float y);
    boolean injectMove(int displayId, float x, float y);
    boolean injectUp(int displayId, float x, float y);
    // 定向注入任务手势的一帧，支持多指。
    boolean injectTouchEvent(int displayId, in MotionEvent event);

    // 虚拟手柄：按屏打开可枚举的 UHID 手柄，返回空串表示成功，否则是失败原因
    String openGamepad(int displayId, String deviceName);
    boolean sendGamepad(int displayId, int buttons, float lx, float ly, float rx, float ry, float lt, float rt);
    void closeGamepad(int displayId);
    boolean injectGamepadKey(int displayId, int keyCode, int durationMs, int targetUid);
    boolean injectGamepadStick(int displayId, float lx, float ly, float rx, float ry,
                               float lt, float rt, int durationMs, int targetUid);
    String gamepadCapabilities();

    // 按屏保活任务：1 运行中，0 未运行，-1 未知。
    int getDisplayKeepAwakeState(int displayId);
}
