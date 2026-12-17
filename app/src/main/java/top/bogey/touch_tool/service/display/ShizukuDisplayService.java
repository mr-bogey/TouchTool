package top.bogey.touch_tool.service.display;

import android.view.MotionEvent;
import android.view.Surface;

import java.util.function.Supplier;

import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.shizuku.IShizukuService;
import top.bogey.touch_tool.utils.AppLog;

// Shizuku 通道的显示能力实现：只做 Binder 调用与异常兜底，建屏/注入的业务逻辑都在服务端
public final class ShizukuDisplayService implements IDisplayService {
    private static final String TAG = "虚拟屏";

    // 每次调用都取当前绑定的服务：Shizuku 断开重连后旧引用不可再用
    private final Supplier<IShizukuService> supplier;

    public ShizukuDisplayService(Supplier<IShizukuService> supplier) {
        this.supplier = supplier;
    }

    private IShizukuService service() {
        return supplier == null ? null : supplier.get();
    }

    @Override
    public int createDisplay(Surface surface, int width, int height, int densityDpi) {
        IShizukuService service = service();
        if (service == null) return -1;
        try {
            return service.createDisplay(surface, width, height, densityDpi);
        } catch (Throwable e) {
            AppLog.e(TAG, "createDisplay 调用失败", e);
            return -1;
        }
    }

    @Override
    public boolean resizeDisplay(int displayId, Surface surface, int width, int height, int densityDpi) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.resizeDisplay(displayId, surface, width, height, densityDpi);
        } catch (Throwable e) {
            AppLog.e(TAG, "resizeDisplay 调用失败", e);
            return false;
        }
    }

    @Override
    public void releaseDisplay(int displayId) {
        IShizukuService service = service();
        if (service == null) return;
        try {
            service.releaseDisplay(displayId);
        } catch (Throwable e) {
            AppLog.e(TAG, "releaseDisplay 调用失败", e);
        }
    }

    @Override
    public int releaseAllDisplays() {
        IShizukuService service = service();
        if (service == null) return -1;
        try {
            return service.releaseAllDisplays();
        } catch (Throwable e) {
            AppLog.e(TAG, "releaseAllDisplays 调用失败", e);
            return -1;
        }
    }

    @Override
    public int startApp(int displayId, String packageName) {
        IShizukuService service = service();
        if (service == null) return START_NO_SERVICE;
        try {
            return service.startAppOnDisplay(displayId, packageName);
        } catch (Throwable e) {
            AppLog.e(TAG, "startAppOnDisplay 调用失败", e);
            return START_FAILED;
        }
    }

    @Override
    public boolean moveTaskToDisplay(int taskId, int displayId) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.moveTaskToDisplay(taskId, displayId);
        } catch (Throwable e) {
            AppLog.e(TAG, "moveTaskToDisplay 调用失败", e);
            return false;
        }
    }

    @Override
    public int topTaskId(int displayId) {
        IShizukuService service = service();
        if (service == null) return -1;
        try {
            return service.topTaskId(displayId);
        } catch (Throwable e) {
            AppLog.e(TAG, "topTaskId 调用失败", e);
            return -1;
        }
    }

    @Override
    public WindowTaskInfo topWindowTask(int displayId) {
        IShizukuService service = service();
        if (service == null) return null;
        try {
            return service.topWindowTask(displayId);
        } catch (Throwable e) {
            AppLog.e(TAG, "topWindowTask 调用失败", e);
            return null;
        }
    }

    @Override
    public void registerTaskStackListener(ITaskStackCallback callback) {
        IShizukuService service = service();
        if (service == null) return;
        try {
            service.registerTaskStackListener(callback);
        } catch (Throwable e) {
            AppLog.e(TAG, "registerTaskStackListener 调用失败", e);
        }
    }

    @Override
    public void unregisterTaskStackListener(ITaskStackCallback callback) {
        IShizukuService service = service();
        if (service == null) return;
        try {
            service.unregisterTaskStackListener(callback);
        } catch (Throwable e) {
            AppLog.e(TAG, "unregisterTaskStackListener 调用失败", e);
        }
    }

    @Override
    public boolean injectTouchEvent(int displayId, MotionEvent event) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.injectTouchEvent(displayId, event);
        } catch (Throwable e) {
            AppLog.e(TAG, "定向触摸注入失败", e);
            // Binder 可能已送达但未收到回复，禁止把未知结果当成首帧被拒后重放。
            throw new IllegalStateException(e);
        }
    }

    @Override
    public String openGamepad(int displayId, String deviceName) {
        IShizukuService service = service();
        if (service == null) return "Shizuku 服务未连接";
        try {
            return service.openGamepad(displayId, deviceName);
        } catch (Throwable e) {
            AppLog.e(TAG, "openGamepad 调用失败", e);
            return "Shizuku 服务连接中断";
        }
    }

    @Override
    public boolean sendGamepad(int displayId, int buttons, float lx, float ly,
                               float rx, float ry, float lt, float rt) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.sendGamepad(displayId, buttons, lx, ly, rx, ry, lt, rt);
        } catch (Throwable e) {
            return false;
        }
    }

    @Override
    public void closeGamepad(int displayId) {
        IShizukuService service = service();
        if (service == null) return;
        try {
            service.closeGamepad(displayId);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean injectGamepadKey(int displayId, int keyCode, int durationMs, int targetUid) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.injectGamepadKey(displayId, keyCode, durationMs, targetUid);
        } catch (Throwable e) {
            return false;
        }
    }

    @Override
    public boolean injectGamepadStick(int displayId, float lx, float ly, float rx, float ry,
                                      float lt, float rt, int durationMs, int targetUid) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.injectGamepadStick(displayId, lx, ly, rx, ry, lt, rt, durationMs, targetUid);
        } catch (Throwable e) {
            return false;
        }
    }

    @Override
    public String gamepadCapabilities() {
        IShizukuService service = service();
        if (service == null) return "";
        try {
            return service.gamepadCapabilities();
        } catch (Throwable e) {
            return "";
        }
    }

    @Override
    public boolean injectTap(int displayId, int x, int y) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.injectTap(displayId, x, y);
        } catch (Throwable e) {
            AppLog.e(TAG, "injectTap 调用失败", e);
            return false;
        }
    }

    @Override
    public boolean injectKey(int displayId, int keyCode) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.injectKey(displayId, keyCode);
        } catch (Throwable e) {
            AppLog.e(TAG, "injectKey 调用失败", e);
            return false;
        }
    }

    @Override
    public boolean injectStroke(int displayId, int[] xs, int[] ys, long[] times) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.injectStroke(displayId, xs, ys, times);
        } catch (Throwable e) {
            AppLog.e(TAG, "injectStroke 调用失败", e);
            return false;
        }
    }

    @Override
    public boolean injectDown(int displayId, float x, float y) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.injectDown(displayId, x, y);
        } catch (Throwable e) {
            AppLog.e(TAG, "injectDown 调用失败", e);
            return false;
        }
    }

    @Override
    public boolean injectMove(int displayId, float x, float y) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.injectMove(displayId, x, y);
        } catch (Throwable e) {
            AppLog.e(TAG, "injectMove 调用失败", e);
            return false;
        }
    }

    @Override
    public boolean injectUp(int displayId, float x, float y) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.injectUp(displayId, x, y);
        } catch (Throwable e) {
            AppLog.e(TAG, "injectUp 调用失败", e);
            return false;
        }
    }

    @Override
    public boolean injectCancel(int displayId, float x, float y) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.injectCancel(displayId, x, y);
        } catch (Throwable e) {
            AppLog.e(TAG, "injectCancel 调用失败", e);
            return false;
        }
    }

    @Override
    public boolean setClipboardText(String text) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.setClipboardText(text);
        } catch (Throwable e) {
            AppLog.e(TAG, "setClipboardText 调用失败", e);
            return false;
        }
    }

    @Override
    public String getClipboardText() {
        IShizukuService service = service();
        if (service == null) return "";
        try {
            return service.getClipboardText();
        } catch (Throwable e) {
            AppLog.e(TAG, "getClipboardText 调用失败", e);
            return "";
        }
    }

    @Override
    public void clearClipboard() {
        IShizukuService service = service();
        if (service == null) return;
        try {
            service.clearClipboard();
        } catch (Throwable e) {
            AppLog.e(TAG, "clearClipboard 调用失败", e);
        }
    }

    @Override
    public boolean injectKeyCombination(int displayId, int[] keyCodes) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.injectKeyCombination(displayId, keyCodes);
        } catch (Throwable e) {
            AppLog.e(TAG, "injectKeyCombination 调用失败", e);
            return false;
        }
    }

    @Override
    public int createDisplayEx(Surface surface, int width, int height, int densityDpi,
                               int flagsPreset, boolean destroyContent) {
        IShizukuService service = service();
        if (service == null) return -1;
        try {
            return service.createDisplayEx(surface, width, height, densityDpi, flagsPreset, destroyContent);
        } catch (Throwable e) {
            AppLog.e(TAG, "createDisplayEx 调用失败", e);
            return -1;
        }
    }

    @Override
    public int getDisplayFlags(int displayId) {
        IShizukuService service = service();
        if (service == null) return 0;
        try {
            return service.getDisplayFlags(displayId);
        } catch (Throwable e) {
            AppLog.e(TAG, "getDisplayFlags 调用失败", e);
            return 0;
        }
    }

    // 旧版服务不支持查询时保留未知状态。
    @Override
    public int getDisplayKeepAwakeState(int displayId) {
        IShizukuService service = service();
        if (service == null) return -1;
        try {
            return service.getDisplayKeepAwakeState(displayId);
        } catch (Throwable e) {
            return -1;
        }
    }

    @Override
    public int getDisplayImePolicy(int displayId) {
        IShizukuService service = service();
        if (service == null) return -1;
        try {
            return service.getDisplayImePolicy(displayId);
        } catch (Throwable e) {
            AppLog.e(TAG, "getDisplayImePolicy 调用失败", e);
            return -1;
        }
    }

    @Override
    public CmdResult runCommandOnDisplay(int displayId, String cmd) {
        DisplayCommand.Result result = DisplayCommand.build(displayId, cmd);
        if (!result.allowed) return new CmdResult(false, result.reason);
        IShizukuService service = service();
        if (service == null) return new CmdResult(false, "Shizuku 服务未连接");
        try {
            String output = service.runCommandOnDisplay(displayId, result.command);
            if (output == null) return new CmdResult(false, "命令执行失败");
            return new CmdResult(true, output);
        } catch (Throwable e) {
            AppLog.e(TAG, "runCommandOnDisplay 调用失败", e);
            return new CmdResult(false, "Shizuku 服务连接中断");
        }
    }

    @Override
    public boolean setDisplayRotation(int displayId, int rotation) {
        IShizukuService service = service();
        if (service == null) return false;
        try {
            return service.setDisplayRotation(displayId, rotation);
        } catch (Throwable e) {
            AppLog.e(TAG, "setDisplayRotation 调用失败", e);
            return false;
        }
    }

    @Override
    public CmdResult runCommand(String cmd) {
        IShizukuService service = service();
        if (service == null) return new CmdResult(false, "Shizuku 服务未连接");
        try {
            return service.runCommand(cmd);
        } catch (Throwable e) {
            AppLog.e(TAG, "runCommand 调用失败", e);
            return new CmdResult(false, "Shizuku 服务连接中断");
        }
    }
}
