package top.bogey.touch_tool.service.display;

import android.view.Surface;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.service.super_user.CmdResult;

// 测试夹具（方案 6.5）：JVM 下 Android API 是空壳，Surface 只能传 null，fake 里不能调用它的任何方法。
// 建屏失败场景用 createResult = -1，不要靠 throw（throw 走的是 trusted 降级路径，与失败语义不同）。
public class FakeDisplayService implements IDisplayService {
    public final List<String> calls = new ArrayList<>();
    public int createResult = 7;
    public boolean resizeResult = true;
    public boolean injectResult = true;
    public boolean throwOnCreate = false;
    public long createDelayMs = 0;
    public int flagsResult = 0;
    public int imePolicyResult = -1;
    public boolean rotateResult = true;
    public CmdResult commandResult = new CmdResult(true, "");
    public WindowTaskInfo windowTaskInfo;

    @Override
    public int createDisplay(Surface surface, int width, int height, int densityDpi) {
        calls.add("create " + width + "x" + height + "@" + densityDpi);
        if (throwOnCreate) throw new SecurityException("no ADD_TRUSTED_DISPLAY");
        sleep(createDelayMs);
        return createResult;
    }

    @Override
    public int createDisplayEx(Surface surface, int width, int height, int densityDpi,
                               int flagsPreset, boolean destroyContent) {
        calls.add("createEx preset=" + flagsPreset + " destroy=" + destroyContent);
        return createDisplay(surface, width, height, densityDpi);
    }

    @Override
    public boolean resizeDisplay(int displayId, Surface surface, int width, int height, int densityDpi) {
        calls.add("resize " + displayId + " " + width + "x" + height + "@" + densityDpi);
        return resizeResult;
    }

    @Override
    public void releaseDisplay(int displayId) {
        calls.add("release " + displayId);
    }

    @Override
    public int releaseAllDisplays() {
        calls.add("releaseAll");
        return 0;
    }

    @Override
    public int startApp(int displayId, String packageName) {
        calls.add("startApp " + displayId + " " + packageName);
        return START_OK;
    }

    @Override
    public boolean moveTaskToDisplay(int taskId, int displayId) {
        calls.add("moveTask " + taskId + " " + displayId);
        return true;
    }

    @Override
    public int topTaskId(int displayId) {
        calls.add("topTaskId " + displayId);
        return 1;
    }

    @Override
    public WindowTaskInfo topWindowTask(int displayId) {
        calls.add("topWindowTask " + displayId);
        return windowTaskInfo;
    }

    @Override
    public boolean injectTap(int displayId, int x, int y) {
        calls.add("injectTap " + displayId + " " + x + "," + y);
        return injectResult;
    }

    @Override
    public boolean injectKey(int displayId, int keyCode) {
        calls.add("injectKey " + displayId + " " + keyCode);
        return injectResult;
    }

    @Override
    public boolean injectStroke(int displayId, int[] xs, int[] ys, long[] times) {
        calls.add("injectStroke " + displayId);
        return injectResult;
    }

    @Override
    public boolean setClipboardText(String text) {
        calls.add("setClipboard " + text);
        return true;
    }

    @Override
    public String getClipboardText() {
        calls.add("getClipboard");
        return "clip";
    }

    @Override
    public void clearClipboard() {
        calls.add("clearClipboard");
    }

    @Override
    public boolean injectKeyCombination(int displayId, int[] keyCodes) {
        calls.add("injectKeyCombination " + displayId);
        return injectResult;
    }

    @Override
    public CmdResult runCommand(String cmd) {
        calls.add("runCommand " + cmd);
        return commandResult;
    }

    @Override
    public int getDisplayFlags(int displayId) {
        calls.add("getDisplayFlags " + displayId);
        return flagsResult;
    }

    @Override
    public int getDisplayImePolicy(int displayId) {
        calls.add("getDisplayImePolicy " + displayId);
        return imePolicyResult;
    }

    @Override
    public CmdResult runCommandOnDisplay(int displayId, String cmd) {
        DisplayCommand.Result result = DisplayCommand.build(displayId, cmd);
        if (!result.allowed) return new CmdResult(false, result.reason);
        calls.add("runCommandOnDisplay " + result.command);
        return commandResult;
    }

    @Override
    public boolean setDisplayRotation(int displayId, int rotation) {
        calls.add("setDisplayRotation " + displayId + " " + rotation);
        return rotateResult;
    }

    private static void sleep(long ms) {
        if (ms <= 0) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
