package top.bogey.touch_tool.runtime.engine;

import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.view.Surface;

import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.service.super_user.CmdResult;

/** 仅在隔离包使用自有内容私有虚拟屏。绝不投射用户屏幕，不切换应用、操作剪贴板或注入输入。 */
final class PrivateDisplayChannel implements IDisplayService {
    final DisplayManager manager = Bench.app.getSystemService(DisplayManager.class);
    private VirtualDisplay display;

    // DisplaySession 提供实际 ImageReader 的 Surface，本通道只负责创建和销毁自有屏幕。
    @Override public int createDisplay(Surface surface, int width, int height, int densityDpi) {
        if (display != null) throw new IllegalStateException("重复创建虚拟屏");
        display = manager.createVirtualDisplay("TouchTool-R15", width, height, densityDpi, surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION);
        if (display == null) throw new IllegalStateException("无法创建私有虚拟屏");
        return display.getDisplay().getDisplayId();
    }

    @Override public void releaseDisplay(int id) {
        if (display != null && display.getDisplay().getDisplayId() == id) releaseAllDisplays();
    }

    @Override public int releaseAllDisplays() {
        if (display == null) return 0;
        display.release();
        display = null;
        return 1;
    }

    @Override public boolean resizeDisplay(int id, Surface s, int w, int h, int dpi) { return false; }
    @Override public int startApp(int id, String pkg) { return START_NO_SERVICE; }
    @Override public boolean moveTaskToDisplay(int taskId, int id) { return false; }
    @Override public int topTaskId(int id) { return -1; }
    @Override public boolean injectTap(int id, int x, int y) { return false; }
    @Override public boolean injectKey(int id, int key) { return false; }
    @Override public boolean injectStroke(int id, int[] xs, int[] ys, long[] times) { return false; }
    @Override public boolean injectKeyCombination(int id, int[] keys) { return false; }
    @Override public boolean setClipboardText(String text) { return false; }
    @Override public String getClipboardText() { return ""; }
    @Override public void clearClipboard() { }
    @Override public CmdResult runCommand(String cmd) { return new CmdResult(false, "测试通道不支持命令"); }
}
