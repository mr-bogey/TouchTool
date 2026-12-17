package top.bogey.touch_tool.service.display;

import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.hardware.display.VirtualDisplayConfig;
import android.os.Build;
import android.util.Log;
import android.view.Surface;

// Root 与 Shizuku 共用建屏参数。系统刷新率只能在建屏时指定，留足预览所需的帧率。
public final class DisplaySurfaceFactory {
    private DisplaySurfaceFactory() {}

    // 部分 ROM 不接受带刷新率的配置，保留原有 flags 和建屏回退逻辑。
    public static VirtualDisplay create(DisplayManager manager, String name, int width, int height,
                                        int density, Surface surface, int flags) {
        // 小米 Android 17 的合成器会按指定刷新率跳过几何更新，静止窗口可能从未送出首帧。
        // 交给系统调度合成，读帧与预览仍由 DisplaySession 限速。
        boolean systemRate = Build.VERSION.SDK_INT >= 37 && ("Xiaomi".equalsIgnoreCase(Build.MANUFACTURER)
                || "Redmi".equalsIgnoreCase(Build.BRAND) || "POCO".equalsIgnoreCase(Build.BRAND));
        if (Build.VERSION.SDK_INT >= 34 && !systemRate) {
            try {
                VirtualDisplayConfig config = new VirtualDisplayConfig.Builder(name, width, height, density)
                        .setFlags(flags).setSurface(surface)
                        .setRequestedRefreshRate(DisplaySession.PREVIEW_MAX_FPS).build();
                VirtualDisplay display = manager.createVirtualDisplay(config);
                if (display != null) return display;
            } catch (SecurityException denied) {
                throw denied;
            } catch (RuntimeException | LinkageError e) {
                Log.w("虚拟屏", "指定刷新率失败，改用系统默认值", e);
            }
        }
        return manager.createVirtualDisplay(name, width, height, density, surface, flags);
    }
}
