// IShizukuService.aidl
package top.bogey.touch_tool.service.super_user.shizuku;

import android.view.Surface;
import android.view.MotionEvent;

import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.shizuku.IStreamCallback;
import top.bogey.touch_tool.service.display.WindowTaskInfo;
import top.bogey.touch_tool.service.display.ITaskStackCallback;

interface IShizukuService {
    void destory() = 16777114;

    CmdResult runCommand(String cmd) = 1;
    CmdResult runCommandWithTimeout(String cmd, int timeoutSeconds) = 2;

    // 流式执行：返回流 id（0 表示启动失败），输出通过回调逐行推回
    int startStream(String cmd, IStreamCallback callback) = 3;
    void stopStream(int id) = 4;
    boolean writeStream(int id, String text) = 5;

    // 连接已配对的蓝牙设备（A2DP/HFP），返回是否已连接
    CmdResult connectBluetooth(String target, int timeoutSeconds) = 6;
    // 连接 WiFi：securityIndex 对应客户端 R.array.connect_wifi_security
    CmdResult connectWifi(String ssid, String password, int securityIndex, int timeoutSeconds) = 7;

    // 虚拟屏：surface 来自 App 进程的 ImageReader，displayId 由 shell 身份创建（0 表示失败）
    int createDisplay(in Surface surface, int width, int height, int densityDpi) = 8;
    boolean resizeDisplay(int displayId, in Surface surface, int width, int height, int densityDpi) = 9;
    void releaseDisplay(int displayId) = 10;
    // 启动包到指定屏：0 成功、-2 无启动入口、-3 启动失败、-4 用户正在主屏使用
    int startAppOnDisplay(int displayId, String packageName) = 11;
    boolean moveTaskToDisplay(int taskId, int displayId) = 12;
    int topTaskId(int displayId) = 13;
    boolean injectTap(int displayId, int x, int y) = 14;
    boolean injectKey(int displayId, int keyCode) = 15;
    boolean injectStroke(int displayId, in int[] xs, in int[] ys, in long[] times) = 16;
    // 释放全部虚拟屏：App 进程重启后清理残留
    int releaseAllDisplays() = 17;

    // 剪贴板通道：shell/root 身份设置与读回，避免普通剪贴板浮层/权限限制
    boolean setClipboardText(String text) = 18;
    String getClipboardText() = 19;
    void clearClipboard() = 20;
    // 组合键（如 Ctrl+A/Ctrl+V），仅用于输入通道
    boolean injectKeyCombination(int displayId, in int[] keyCodes) = 21;

    // 以下为虚拟屏能力移植（方案 v3）新增接口，编号从 22 起，旧版本服务不认识这些事务
    // 建屏（扩展）：flagsPreset 0 兼容 / 1 默认 / 2 独占；destroyContent 决定释放时是否销毁屏上内容
    int createDisplayEx(in Surface surface, int width, int height, int densityDpi, int flagsPreset, boolean destroyContent) = 22;
    // 本次建屏实际使用的 flags（取不到返回 0），供自检回显
    int getDisplayFlags(int displayId) = 23;
    // 屏输入法策略：-1 不可用/未知，0 非本屏，1 分屏策略（结果回传 App，方案 B2）
    int getDisplayImePolicy(int displayId) = 24;
    // 按屏执行白名单命令（E3）：服务端再校验一次白名单与元字符
    String runCommandOnDisplay(int displayId, String command) = 25;
    // 锁定/恢复屏方向（A5）：rotation 0/1/2/3，-1 表示恢复自由旋转
    boolean setDisplayRotation(int displayId, int rotation) = 26;
    // 指定屏顶部可见任务的窗口信息（P0）：小窗（freeform）检测用，取不到返回 null
    WindowTaskInfo topWindowTask(int displayId) = 27;
    // 任务栈变化回调（H1）：特权进程注册 TaskStackListener，变化时把主屏顶部任务推回 App
    void registerTaskStackListener(ITaskStackCallback callback) = 28;
    void unregisterTaskStackListener(ITaskStackCallback callback) = 29;

    // 分步触摸注入（预览悬浮窗实时拖拽用）：DOWN/MOVE/UP 由客户端按序调用，MOVE 由客户端节流
    boolean injectDown(int displayId, float x, float y) = 30;
    boolean injectMove(int displayId, float x, float y) = 31;
    boolean injectUp(int displayId, float x, float y) = 32;
    boolean injectCancel(int displayId, float x, float y) = 33;
    // 定向注入任务手势的一帧，支持多指。
    boolean injectTouchEvent(int displayId, in MotionEvent event) = 34;

    // 虚拟手柄：按屏打开可枚举的 UHID 手柄，返回空串表示成功，否则是失败原因
    String openGamepad(int displayId, String deviceName) = 35;
    // 发送一帧手柄状态：buttons 是 GamepadButton 规范位，摇杆 [-1,1]，扳机 [0,1]
    boolean sendGamepad(int displayId, int buttons, float lx, float ly, float rx, float ry, float lt, float rt) = 36;
    void closeGamepad(int displayId) = 37;
    // 兼容通道：SOURCE_GAMEPAD 的数字点按（durationMs 有界），13+ 可带目标 uid
    boolean injectGamepadKey(int displayId, int keyCode, int durationMs, int targetUid) = 38;
    // 兼容通道：SOURCE_JOYSTICK 的摇杆一帧，durationMs 后自动回中
    boolean injectGamepadStick(int displayId, float lx, float ly, float rx, float ry,
                               float lt, float rt, int durationMs, int targetUid) = 39;
    // 能力探测：uhid/assoc/inject/vgamepad/sdk
    String gamepadCapabilities() = 40;

    // 按屏保活任务：1 运行中，0 未运行，-1 未知。
    int getDisplayKeepAwakeState(int displayId) = 41;
}
