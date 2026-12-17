package top.bogey.touch_tool.service.display;

import android.view.MotionEvent;
import android.view.Surface;

import top.bogey.touch_tool.service.super_user.CmdResult;

// 显示能力通道：把「建屏 / 启动到屏 / 注入 / 任务跨屏」这些必须由 shell 身份做的事收敛成一个接口。
// Shizuku 通道实现它；没有长驻特权进程的通道返回 null（虚拟屏不可用）。
public interface IDisplayService {
    int START_OK = 0;
    int START_NO_SERVICE = -1;
    int START_NO_LAUNCH_INTENT = -2;
    int START_FAILED = -3;
    // 用户正在主屏使用该应用：不把用户正在看的界面挪走（方案阶段 5）
    int START_IN_USE_ON_MAIN = -4;

    // 建屏：surface 由 App 进程的 ImageReader 提供，返回 displayId（<0 表示失败）
    int createDisplay(Surface surface, int width, int height, int densityDpi);

    // 建屏（A4/A3）：flagsPreset 见 DisplayFlags.PRESET_*；destroyContent 决定释放屏时是否销毁屏上内容。
    // 默认退回旧建屏方法，老实现不需要立刻支持扩展参数。
    default int createDisplayEx(Surface surface, int width, int height, int densityDpi,
                                int flagsPreset, boolean destroyContent) {
        return createDisplay(surface, width, height, densityDpi);
    }

    // 本次建屏实际使用的 flags（A4 自检回显），取不到返回 0
    default int getDisplayFlags(int displayId) {
        return 0;
    }

    // 按屏保活任务：1 运行中，0 未运行，-1 未知。
    default int getDisplayKeepAwakeState(int displayId) {
        return -1;
    }

    // 屏输入法策略（B2）：-1 不可用/未知，0 非本屏，1 分屏策略
    default int getDisplayImePolicy(int displayId) {
        return -1;
    }

    // 按屏执行白名单命令（E3）：先做白名单与命令注入校验，再转给特权通道执行
    default CmdResult runCommandOnDisplay(int displayId, String cmd) {
        DisplayCommand.Result result = DisplayCommand.build(displayId, cmd);
        if (!result.allowed) return new CmdResult(false, result.reason);
        return runCommand(result.command);
    }

    // 锁定/恢复屏方向（A5）：rotation 0/1/2/3，-1 表示恢复自由旋转；返回是否已下发
    default boolean setDisplayRotation(int displayId, int rotation) {
        return false;
    }

    // 换尺寸/换 surface（分屏调整、旋转），返回是否成功
    boolean resizeDisplay(int displayId, Surface surface, int width, int height, int densityDpi);

    // 释放单块屏：建屏带 DESTROY_CONTENT_ON_REMOVAL，屏上的 App 窗口随屏结束
    void releaseDisplay(int displayId);

    // 释放全部屏：App 进程重启后清理残留（对应 Mika 的 IMikaShell.releaseAll）
    int releaseAllDisplays();

    // 把包启动到指定屏：START_OK / START_NO_LAUNCH_INTENT / START_FAILED
    int startApp(int displayId, String packageName);

    // 把任务挪到指定屏（运行中切屏/接管用）
    boolean moveTaskToDisplay(int taskId, int displayId);

    // 指定屏顶部任务 id，取不到返回 -1
    int topTaskId(int displayId);

    // 指定屏顶部可见任务的窗口信息（P0）：包名/Activity/任务 id/窗口模式；取不到返回 null
    default WindowTaskInfo topWindowTask(int displayId) {
        return null;
    }

    // 任务栈变化回调（H1）：不支持事件通道的实现保持空实现，App 仍走无障碍/轮询兜底
    default void registerTaskStackListener(ITaskStackCallback callback) {
    }

    default void unregisterTaskStackListener(ITaskStackCallback callback) {
    }

    boolean injectTap(int displayId, int x, int y);

    boolean injectKey(int displayId, int keyCode);

    // 虚拟手柄：按屏打开可枚举的 UHID 手柄；返回空串表示成功，否则是失败原因
    default String openGamepad(int displayId, String deviceName) {
        return "当前通道不支持虚拟手柄";
    }

    default boolean sendGamepad(int displayId, int buttons, float lx, float ly,
                                float rx, float ry, float lt, float rt) {
        return false;
    }

    default void closeGamepad(int displayId) {
    }

    default boolean injectGamepadKey(int displayId, int keyCode, int durationMs, int targetUid) {
        return false;
    }

    default boolean injectGamepadStick(int displayId, float lx, float ly, float rx, float ry,
                                       float lt, float rt, int durationMs, int targetUid) {
        return false;
    }

    // 能力探测：uhid/assoc/inject/vgamepad/sdk
    default String gamepadCapabilities() {
        return "";
    }

    // 任务手势使用完整的多指事件，按屏注入。
    default boolean injectTouchEvent(int displayId, MotionEvent event) {
        return false;
    }

    // 一笔有节奏的滑动：xs/ys 为轨迹点，times 为相对起点的时间（毫秒）
    boolean injectStroke(int displayId, int[] xs, int[] ys, long[] times);

    // 分步触摸注入（预览悬浮窗实时拖拽用）：DOWN/MOVE/UP 按序调用，MOVE 由客户端节流。
    // 通道不支持或注入失败返回 false，客户端在 UP 时回退 injectTap/injectStroke。
    default boolean injectDown(int displayId, float x, float y) {
        return false;
    }

    default boolean injectMove(int displayId, float x, float y) {
        return false;
    }

    default boolean injectUp(int displayId, float x, float y) {
        return false;
    }

    // 取消已开始的分步手势，不发送可能触发点击的 UP。
    default boolean injectCancel(int displayId, float x, float y) {
        return false;
    }

    // 剪贴板通道：shell/root 身份设置与读回；不支持时返回 false/空串
    boolean setClipboardText(String text);

    String getClipboardText();

    void clearClipboard();

    // 组合键（如 Ctrl+A / Ctrl+V），只用于目标输入通道
    boolean injectKeyCombination(int displayId, int[] keyCodes);

    // 逃生通道：任意 shell 命令
    CmdResult runCommand(String cmd);
}
