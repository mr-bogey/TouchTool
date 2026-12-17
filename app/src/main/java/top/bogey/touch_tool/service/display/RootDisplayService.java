package top.bogey.touch_tool.service.display;

import android.view.MotionEvent;
import android.view.Surface;

import java.util.function.Function;
import java.util.function.Supplier;

import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.utils.AppLog;

// Root 模式显示能力：只做 Binder 调用与异常兜底，业务逻辑在 su 拉起的 RootDisplayServer 进程
public final class RootDisplayService implements IDisplayService {
    private static final String TAG = "虚拟屏";

    private final Supplier<IRootDisplayService> supplier;
    private final Function<String, CmdResult> commandSupplier;

    public RootDisplayService(Supplier<IRootDisplayService> supplier, Function<String, CmdResult> commandSupplier) {
        this.supplier = supplier;
        this.commandSupplier = commandSupplier;
    }

    private IRootDisplayService service() {
        return supplier == null ? null : supplier.get();
    }

    @Override
    public int createDisplay(Surface surface, int width, int height, int densityDpi) {
        IRootDisplayService service = service();
        if (service == null) return -1;
        try {
            return service.createDisplay(surface, width, height, densityDpi);
        } catch (Throwable e) {
            AppLog.e(TAG, "root createDisplay 调用失败", e);
            return -1;
        }
    }

    @Override
    public boolean resizeDisplay(int displayId, Surface surface, int width, int height, int densityDpi) {
        IRootDisplayService service = service();
        if (service == null) return false;
        try {
            return service.resizeDisplay(displayId, surface, width, height, densityDpi);
        } catch (Throwable e) {
            AppLog.e(TAG, "root resizeDisplay 调用失败", e);
            return false;
        }
    }

    @Override
    public void releaseDisplay(int displayId) {
        IRootDisplayService service = service();
        if (service == null) return;
        try {
            service.releaseDisplay(displayId);
        } catch (Throwable e) {
            AppLog.e(TAG, "root releaseDisplay 调用失败", e);
        }
    }

    @Override
    public int releaseAllDisplays() {
        IRootDisplayService service = service();
        if (service == null) return -1;
        try {
            return service.releaseAllDisplays();
        } catch (Throwable e) {
            AppLog.e(TAG, "root releaseAllDisplays 调用失败", e);
            return -1;
        }
    }

    @Override
    public int startApp(int displayId, String packageName) {
        IRootDisplayService service = service();
        if (service == null) return START_NO_SERVICE;
        try {
            return service.startApp(displayId, packageName);
        } catch (Throwable e) {
            AppLog.e(TAG, "root startApp 调用失败", e);
            return START_FAILED;
        }
    }

    @Override
    public boolean moveTaskToDisplay(int taskId, int displayId) {
        IRootDisplayService service = service();
        if (service == null) return false;
        try {
            return service.moveTaskToDisplay(taskId, displayId);
        } catch (Throwable e) {
            AppLog.e(TAG, "root moveTaskToDisplay 调用失败", e);
            return false;
        }
    }

    @Override
    public int topTaskId(int displayId) {
        IRootDisplayService service = service();
        if (service == null) return -1;
        try {
            return service.topTaskId(displayId);
        } catch (Throwable e) {
            AppLog.e(TAG, "root topTaskId 调用失败", e);
            return -1;
        }
    }

    @Override
    public WindowTaskInfo topWindowTask(int displayId) {
        IRootDisplayService service = service();
        if (service == null) return null;
        try {
            return service.topWindowTask(displayId);
        } catch (Throwable e) {
            AppLog.e(TAG, "root topWindowTask 调用失败", e);
            return null;
        }
    }

    @Override
    public void registerTaskStackListener(ITaskStackCallback callback) {
        IRootDisplayService service = service();
        if (service == null) return;
        try {
            service.registerTaskStackListener(callback);
        } catch (Throwable e) {
            AppLog.e(TAG, "root registerTaskStackListener 调用失败", e);
        }
    }

    @Override
    public void unregisterTaskStackListener(ITaskStackCallback callback) {
        IRootDisplayService service = service();
        if (service == null) return;
        try {
            service.unregisterTaskStackListener(callback);
        } catch (Throwable e) {
            AppLog.e(TAG, "root unregisterTaskStackListener 调用失败", e);
        }
    }

    @Override
    public boolean injectTouchEvent(int displayId, MotionEvent event) {
        IRootDisplayService service = service();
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
        IRootDisplayService service = service();
        if (service == null) return "Root 显示服务未连接";
        try {
            return service.openGamepad(displayId, deviceName);
        } catch (Throwable e) {
            AppLog.e(TAG, "root openGamepad 调用失败", e);
            return "Root 显示服务连接中断";
        }
    }

    @Override
    public boolean sendGamepad(int displayId, int buttons, float lx, float ly,
                               float rx, float ry, float lt, float rt) {
        IRootDisplayService service = service();
        if (service == null) return false;
        try {
            return service.sendGamepad(displayId, buttons, lx, ly, rx, ry, lt, rt);
        } catch (Throwable e) {
            return false;
        }
    }

    @Override
    public void closeGamepad(int displayId) {
        IRootDisplayService service = service();
        if (service == null) return;
        try {
            service.closeGamepad(displayId);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean injectGamepadKey(int displayId, int keyCode, int durationMs, int targetUid) {
        IRootDisplayService service = service();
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
        IRootDisplayService service = service();
        if (service == null) return false;
        try {
            return service.injectGamepadStick(displayId, lx, ly, rx, ry, lt, rt, durationMs, targetUid);
        } catch (Throwable e) {
            return false;
        }
    }

    @Override
    public String gamepadCapabilities() {
        IRootDisplayService service = service();
        if (service == null) return "";
        try {
            return service.gamepadCapabilities();
        } catch (Throwable e) {
            return "";
        }
    }

    @Override
    public boolean injectTap(int displayId, int x, int y) {
        IRootDisplayService service = service();
        if (service == null) return false;
        try {
            return service.injectTap(displayId, x, y);
        } catch (Throwable e) {
            AppLog.e(TAG, "root injectTap 调用失败", e);
            return false;
        }
    }

    @Override
    public boolean injectKey(int displayId, int keyCode) {
        IRootDisplayService service = service();
        if (service == null) return false;
        try {
            return service.injectKey(displayId, keyCode);
        } catch (Throwable e) {
            AppLog.e(TAG, "root injectKey 调用失败", e);
            return false;
        }
    }

    @Override
    public boolean injectStroke(int displayId, int[] xs, int[] ys, long[] times) {
        IRootDisplayService service = service();
        if (service == null) return false;
        try {
            return service.injectStroke(displayId, xs, ys, times);
        } catch (Throwable e) {
            AppLog.e(TAG, "root injectStroke 调用失败", e);
            return false;
        }
    }

    @Override
    public boolean injectDown(int displayId, float x, float y) {
        IRootDisplayService service = service();
        if (service == null) return false;
        try {
            return service.injectDown(displayId, x, y);
        } catch (Throwable e) {
            AppLog.e(TAG, "root injectDown 调用失败", e);
            return false;
        }
    }

    @Override
    public boolean injectMove(int displayId, float x, float y) {
        IRootDisplayService service = service();
        if (service == null) return false;
        try {
            return service.injectMove(displayId, x, y);
        } catch (Throwable e) {
            AppLog.e(TAG, "root injectMove 调用失败", e);
            return false;
        }
    }

    @Override
    public boolean injectUp(int displayId, float x, float y) {
        IRootDisplayService service = service();
        if (service == null) return false;
        try {
            return service.injectUp(displayId, x, y);
        } catch (Throwable e) {
            AppLog.e(TAG, "root injectUp 调用失败", e);
            return false;
        }
    }

    @Override
    public boolean setClipboardText(String text) {
        IRootDisplayService service = service();
        if (service == null) return false;
        try {
            return service.setClipboardText(text);
        } catch (Throwable e) {
            AppLog.e(TAG, "root setClipboardText 调用失败", e);
            return false;
        }
    }

    @Override
    public String getClipboardText() {
        IRootDisplayService service = service();
        if (service == null) return "";
        try {
            return service.getClipboardText();
        } catch (Throwable e) {
            AppLog.e(TAG, "root getClipboardText 调用失败", e);
            return "";
        }
    }

    @Override
    public void clearClipboard() {
        IRootDisplayService service = service();
        if (service == null) return;
        try {
            service.clearClipboard();
        } catch (Throwable e) {
            AppLog.e(TAG, "root clearClipboard 调用失败", e);
        }
    }

    @Override
    public boolean injectKeyCombination(int displayId, int[] keyCodes) {
        IRootDisplayService service = service();
        if (service == null) return false;
        try {
            return service.injectKeyCombination(displayId, keyCodes);
        } catch (Throwable e) {
            AppLog.e(TAG, "root injectKeyCombination 调用失败", e);
            return false;
        }
    }

    @Override
    public int createDisplayEx(Surface surface, int width, int height, int densityDpi,
                               int flagsPreset, boolean destroyContent) {
        IRootDisplayService service = service();
        if (service == null) return -1;
        try {
            return service.createDisplayEx(surface, width, height, densityDpi, flagsPreset, destroyContent);
        } catch (Throwable e) {
            AppLog.e(TAG, "root createDisplayEx 调用失败", e);
            return -1;
        }
    }

    @Override
    public int getDisplayFlags(int displayId) {
        IRootDisplayService service = service();
        if (service == null) return 0;
        try {
            return service.getDisplayFlags(displayId);
        } catch (Throwable e) {
            AppLog.e(TAG, "root getDisplayFlags 调用失败", e);
            return 0;
        }
    }

    // 旧版服务不支持查询时保留未知状态。
    @Override
    public int getDisplayKeepAwakeState(int displayId) {
        IRootDisplayService service = service();
        if (service == null) return -1;
        try {
            return service.getDisplayKeepAwakeState(displayId);
        } catch (Throwable e) {
            return -1;
        }
    }

    @Override
    public int getDisplayImePolicy(int displayId) {
        IRootDisplayService service = service();
        if (service == null) return -1;
        try {
            return service.getDisplayImePolicy(displayId);
        } catch (Throwable e) {
            AppLog.e(TAG, "root getDisplayImePolicy 调用失败", e);
            return -1;
        }
    }

    @Override
    public CmdResult runCommandOnDisplay(int displayId, String cmd) {
        DisplayCommand.Result result = DisplayCommand.build(displayId, cmd);
        if (!result.allowed) return new CmdResult(false, result.reason);
        IRootDisplayService service = service();
        if (service == null) return new CmdResult(false, "Root 通道不可用");
        try {
            String output = service.runCommandOnDisplay(displayId, result.command);
            if (output == null) return new CmdResult(false, "命令执行失败");
            return new CmdResult(true, output);
        } catch (Throwable e) {
            AppLog.e(TAG, "root runCommandOnDisplay 调用失败", e);
            return new CmdResult(false, "命令执行失败");
        }
    }

    @Override
    public boolean setDisplayRotation(int displayId, int rotation) {
        IRootDisplayService service = service();
        if (service == null) return false;
        try {
            return service.setDisplayRotation(displayId, rotation);
        } catch (Throwable e) {
            AppLog.e(TAG, "root setDisplayRotation 调用失败", e);
            return false;
        }
    }

    @Override
    public CmdResult runCommand(String cmd) {
        if (commandSupplier == null) return new CmdResult(false, "Root 通道不可用");
        return commandSupplier.apply(cmd);
    }
}
