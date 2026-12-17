package top.bogey.touch_tool.service.display;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.PixelFormat;
import android.hardware.HardwareBuffer;
import android.hardware.display.DisplayManager;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Display;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.service.capture.RgbaImagePacker;
import top.bogey.touch_tool.utils.AppLog;

// 任务虚拟屏会话：ImageReader 的 Surface 交给特权进程建屏，画面帧在独立线程收。
// 方案 v3 增强：
//  - A1 建屏参数化：profile + 修复「只改 DPI」时的 early-return（必须下发 resizeDisplay）；
//  - A3 生命周期：建屏时按策略决定是否带 DESTROY_CONTENT_ON_REMOVAL；
//  - C1 帧按需化：消费者引用计数，没人看图时不 copyFrame；
//  - C3 黑屏探测：区分安全窗口、无首帧和持续全黑；
//  - B2 IME 策略结果回传；A5 屏方向锁定。
public final class DisplaySession {
    private static final String TAG = "虚拟屏";
    public static final int PREVIEW_MAX_FPS = 30;
    private static final int FIRST_FRAME_WAIT_MS = 800;
    private static final int GPU_READBACK_FPS = 10;
    private final DisplayAudio audio = new DisplayAudio();
    private final DisplayFrameRate rate = new DisplayFrameRate(SystemClock.uptimeMillis());
    private final Set<FrameListener> previews = ConcurrentHashMap.newKeySet();
    private static final ExecutorService FRAME_OUTPUT = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "display-frame-output");
        thread.setDaemon(true);
        return thread;
    });
    // 尺寸/旋转检查的最小间隔：每次取屏都查一次太频繁，1 秒一次足够
    private static final long GEOMETRY_CHECK_INTERVAL_MS = 1000;
    // 黑屏探测：连续帧数与最短时间窗，避免把深色主题/冷启动首帧误判成「拒绝副屏」
    private static final int PROBE_BLACK_FRAMES = 12;
    private static final long PROBE_BLACK_WINDOW_MS = 1500;
    private static final long PROBE_TIMEOUT_MS = 6000;
    private static final int PROBE_SAMPLE_COLUMNS = 24;
    private static final int PROBE_SAMPLE_ROWS = 24;
    private static final int PROBE_DARK_LUMINANCE = 6;

    // 活跃会话表：特权服务断开时统一标记失效，下一次动作据此重建
    private static final Set<DisplaySession> SESSIONS = Collections.newSetFromMap(new ConcurrentHashMap<>());

    public enum RenderProbe {
        UNKNOWN, RENDERING, NO_FRAME, BLACK, SECURE
    }

    // 帧信息与位图一并发布，帧号在当前会话内单调递增。
    public record FrameInfo(int sessionId, int displayId, int version, long timestampNanos,
                            long wallTimeMillis, long uptimeMillis, int rotation) {}

    // 截图返回独立位图，交给调用方管理生命周期。
    public record FrameSnapshot(Bitmap bitmap, FrameInfo info) {}

    // 回调在输出线程执行，若需在回调外使用位图，须先拷贝。
    public interface FrameListener {
        void onFrame(Bitmap frame, FrameInfo info);
    }

    private final IDisplayService service;
    private final HandlerThread thread;
    private final Handler handler;
    private final int id;
    private final DisplayProfile profile;
    private final int flagsPreset;
    private final DisplayKeepAlivePolicy keepAlivePolicy;
    // 屏尺寸/密度会随主屏旋转、分屏调整变化，resize 时整体替换
    private volatile ImageReader reader;
    private volatile boolean gpuReader;
    private boolean recoveryAttempted;
    private volatile String readError;
    private volatile String previousReadStatus;
    private volatile int acquiredFrames;
    private volatile int width;
    private volatile int height;
    private volatile int densityDpi;
    // 建屏后从特权侧读回的实际 flags 与 IME 策略（A4/B2）
    private volatile int actualFlags = 0;
    private volatile int imePolicy = -1;
    // 方向锁定：-1 未锁定；0..3 对应 0/90/180/270
    private volatile int rotationLock = -1;

    private final Object geometryLock = new Object();
    private long lastGeometryCheckAt = 0;

    private volatile int displayId = -1;
    private volatile boolean released = false;
    // 特权服务断开后旧屏已不可用；不在断开回调里直接 release，只打标记，由下一次动作清理
    private volatile boolean invalidated = false;

    private final Object frameLock = new Object();
    // 整帧位图：宽度就是屏宽（逐行压紧，不再带 rowStride 填充），因此可以零拷贝共享
    private Bitmap fullFrame;
    private byte[] frameBytes;
    private Image pendingImage;
    private FrameInfo pendingInfo;
    private volatile FrameInfo frameInfo;
    private int imageVersion;
    private volatile int displayRotation;

    // 画面消费者：预览/截图/变化检测各算一个；无消费者时只 acquire+close，不做整帧拷贝
    private final Set<Object> consumers = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Object probeToken = new Object();
    private volatile boolean probeActive = false;
    private volatile RenderProbe probeResult = RenderProbe.UNKNOWN;
    private int probeDarkFrames = 0;
    private long probeStartedAt = 0;

    // 帧监听者（预览悬浮窗）：回调在收帧线程上执行，consumer 计数保证有人看时才拷贝整帧
    private final CopyOnWriteArrayList<FrameListener> frameListeners = new CopyOnWriteArrayList<>();
    // 只由输出线程读写，监听者逐个结束后才复用。
    private Bitmap previewBuffer;
    private long lastDispatchAt;
    private final AtomicBoolean outputQueued = new AtomicBoolean();

    private static final AtomicInteger NEXT_ID = new AtomicInteger(0);
    // 最近一次建屏的实际 flags 与参数（A4 自检回显，设置页展示）
    private static volatile int lastCreatedFlags = 0;
    private static volatile String lastCreatedProfile = "";

    public static int getLastCreatedFlags() {
        return lastCreatedFlags;
    }

    public static String getLastCreatedProfile() {
        return lastCreatedProfile;
    }

    private DisplaySession(IDisplayService service, DisplayProfile profile, int flagsPreset,
                           DisplayKeepAlivePolicy keepAlivePolicy, int width, int height, int densityDpi) {
        this.service = service;
        this.profile = profile == null ? DisplayProfile.followMain() : profile;
        this.flagsPreset = DisplayFlags.clampPreset(flagsPreset);
        this.keepAlivePolicy = keepAlivePolicy == null ? DisplayKeepAlivePolicy.destroy() : keepAlivePolicy;
        this.width = Math.max(width, 1);
        this.height = Math.max(height, 1);
        this.densityDpi = densityDpi <= 0 ? 320 : densityDpi;
        this.id = NEXT_ID.incrementAndGet();
        this.reader = ImageReader.newInstance(this.width, this.height, PixelFormat.RGBA_8888, 3);
        this.thread = new HandlerThread("task-display-" + id);
        this.thread.start();
        this.handler = new Handler(thread.getLooper());
        reader.setOnImageAvailableListener(this::onImageAvailable, handler);
        SESSIONS.add(this);
    }

    // 建屏并返回会话（旧签名：跟随主屏 + 默认 flags + 用完销毁），供自检等简单场景使用
    public static DisplaySession create(IDisplayService service, int width, int height, int densityDpi) {
        return create(service, DisplayProfile.followMain(), DisplayFlags.PRESET_DEFAULT,
                DisplayKeepAlivePolicy.destroy(), width, height, densityDpi);
    }

    // 建屏并返回会话：profile 决定尺寸/DPI；flagsPreset 决定 flags；keepAlive 决定是否销毁内容
    public static DisplaySession create(IDisplayService service, DisplayProfile profile, int flagsPreset,
                                        DisplayKeepAlivePolicy keepAlivePolicy,
                                        int mainWidth, int mainHeight, int mainDensityDpi) {
        if (service == null) throw new IllegalStateException("无显示能力通道");
        DisplayProfile safeProfile = profile == null ? DisplayProfile.followMain() : profile;
        DisplayKeepAlivePolicy policy = keepAlivePolicy == null ? DisplayKeepAlivePolicy.destroy() : keepAlivePolicy;
        DisplayProfile.Resolution resolution = safeProfile.resolve(mainWidth, mainHeight, mainDensityDpi);
        DisplaySession session = new DisplaySession(service, safeProfile, flagsPreset, policy,
                resolution.width, resolution.height, resolution.densityDpi);
        try {
            session.ensureDisplay();
            return session;
        } catch (Throwable e) {
            session.release();
            throw e;
        }
    }

    // 懒建屏：已建好直接返回 displayId
    public synchronized int ensureDisplay() {
        if (released) throw new IllegalStateException("会话已释放");
        if (displayId > 0) return displayId;
        // 新进程第一次建屏前先清理上一进程留下的屏（同一服务实例只做一次）
        DisplayBootstrap.ensureClean(service);
        int newDisplayId = service.createDisplayEx(reader.getSurface(), width, height, densityDpi,
                flagsPreset, keepAlivePolicy.destroyContentOnRemoval());
        if (newDisplayId <= 0) {
            // 兼容旧通道实现：没有扩展建屏方法时退回旧方法
            newDisplayId = service.createDisplay(reader.getSurface(), width, height, densityDpi);
        }
        if (newDisplayId <= 0) throw new IllegalStateException("createDisplay 失败：" + newDisplayId);
        displayId = newDisplayId;
        refreshDisplayRotation();
        ImageReader initialReader = reader;
        handler.post(() -> onImageAvailable(initialReader));
        DisplayBootstrap.markDisplayCreated();
        actualFlags = service.getDisplayFlags(displayId);
        imePolicy = service.getDisplayImePolicy(displayId);
        lastCreatedFlags = actualFlags;
        lastCreatedProfile = profile.label() + " " + width + "×" + height + "@" + densityDpi;
        return newDisplayId;
    }

    public int getDisplayId() {
        return displayId;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public int getDensityDpi() {
        return densityDpi;
    }

    // 实际建屏 flags（自检回显；旧通道返回 0）
    public int getActualFlags() {
        return actualFlags;
    }

    // IME 策略：-1 不可用/未知，0 非本屏，1 分屏策略（B2）
    public int getImePolicy() {
        return imePolicy;
    }

    public int getFlagsPreset() {
        return flagsPreset;
    }

    public DisplayKeepAlivePolicy getKeepAlivePolicy() {
        return keepAlivePolicy;
    }

    public DisplayProfile getProfile() {
        return profile;
    }

    public int getRotationLock() {
        return rotationLock;
    }

    public boolean isReleased() {
        return released;
    }

    // 特权服务断开后标记失效：不阻塞断开回调，由任务下一次动作清理并重建
    public void invalidate() {
        invalidated = true;
        audio.end();
        synchronized (frameLock) {
            clearPendingFrame();
            frameLock.notifyAll();
        }
    }

    // 会话是否还能用：已释放或被标记失效都不能再取帧/下发手势
    public boolean isUsable() {
        return !released && !invalidated;
    }

    // 特权服务断开：所有会话统一标记失效（只打标记，不做 Binder 调用）
    public static void invalidateAll() {
        for (DisplaySession session : SESSIONS) {
            session.invalidate();
        }
    }

    // 系统可以先移除逻辑屏，特权通道此时仍然在线。
    static void invalidateDisplay(int displayId) {
        for (DisplaySession session : SESSIONS) {
            if (session.displayId == displayId) session.invalidate();
        }
    }

    // 随系统屏幕变化更新实际旋转，丢弃旧坐标系的缓存。
    static void refreshDisplay(int displayId) {
        for (DisplaySession session : SESSIONS) {
            if (session.displayId == displayId && session.isUsable()) session.refreshDisplayRotation();
        }
    }

    // 跟随主屏尺寸/旋转（A1）：profile 优先于主屏；方向锁定只作用在显示旋转（user-rotation）上，
    // 不在这里对调宽高——对调后应用窗口会以兼容模式落在横屏帧的一侧，帧内容只剩局部。
    public boolean syncGeometry(boolean force) {
        if (released) return false;
        if (displayId <= 0) return false;
        long now = SystemClock.uptimeMillis();
        if (!force && now - lastGeometryCheckAt < GEOMETRY_CHECK_INTERVAL_MS) return false;
        lastGeometryCheckAt = now;
        try {
            int[] main = mainMetrics();
            DisplayProfile.Resolution target = profile.resolve(main[0], main[1], main[2]);
            int targetWidth = target.width;
            int targetHeight = target.height;
            int targetDpi = target.densityDpi;
            if (targetWidth == width && targetHeight == height && targetDpi == densityDpi) {
                return false;
            }
            return resize(targetWidth, targetHeight, targetDpi);
        } catch (Throwable e) {
            AppLog.e(TAG, "同步虚拟屏尺寸失败", e);
            return false;
        }
    }

    // 主屏真实尺寸与密度
    public static int[] mainMetrics() {
        int width = 0;
        int height = 0;
        int dpi = 0;
        try {
            DisplayManager manager = (DisplayManager) MainApplication.getInstance().getSystemService(Context.DISPLAY_SERVICE);
            if (manager != null) {
                Display display = manager.getDisplay(Display.DEFAULT_DISPLAY);
                DisplayMetrics metrics = new DisplayMetrics();
                if (display != null) display.getRealMetrics(metrics);
                width = metrics.widthPixels;
                height = metrics.heightPixels;
                dpi = metrics.densityDpi;
            }
        } catch (Throwable e) {
            AppLog.e(TAG, "取主屏尺寸失败", e);
        }
        if (width <= 0 || height <= 0) {
            DisplayMetrics metrics = MainApplication.getInstance().getResources().getDisplayMetrics();
            width = metrics.widthPixels;
            height = metrics.heightPixels;
            dpi = metrics.densityDpi;
        }
        return new int[]{Math.max(width, 1), Math.max(height, 1), dpi <= 0 ? 320 : dpi};
    }

    // 换尺寸/密度（A1）：新建 ImageReader 把 Surface 交给特权进程 resize，再关闭旧 reader。
    // 只改 DPI（尺寸不变）也必须下发 resizeDisplay —— 旧实现直接 return 导致 dpi-only 无效。
    public boolean resize(int newWidth, int newHeight, int newDensityDpi) {
        if (released) return false;
        if (newWidth <= 0 || newHeight <= 0) return false;
        synchronized (geometryLock) {
            if (released) return false;
            int id = displayId;
            if (id <= 0) return false;
            int dpi = newDensityDpi <= 0 ? densityDpi : newDensityDpi;
            if (newWidth == width && newHeight == height && dpi == densityDpi) return true;
            if (newWidth == width && newHeight == height) {
                // 只改 DPI：复用当前 reader 的 Surface，但仍要透传给特权侧
                boolean ok = service.resizeDisplay(id, reader.getSurface(), width, height, dpi);
                if (ok) {
                    densityDpi = dpi;
                    AppLog.d(TAG, "虚拟屏 DPI " + width + "x" + height + " -> " + dpi);
                } else {
                    AppLog.e(TAG, "虚拟屏 DPI 调整失败，保持 " + densityDpi);
                }
                return ok;
            }
            return replaceReader(newWidth, newHeight, dpi, false, false);
        }
    }

    // 必须持有 geometryLock。特权侧确认换面后才交接 reader，失败继续使用原屏。
    private boolean replaceReader(int newWidth, int newHeight, int dpi, boolean gpu, boolean recovery) {
        ImageReader newReader = null;
        try {
            if (gpu && Build.VERSION.SDK_INT >= 30) {
                newReader = ImageReader.newInstance(newWidth, newHeight, ImageFormat.PRIVATE, 3,
                        HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE);
            } else {
                newReader = ImageReader.newInstance(newWidth, newHeight, PixelFormat.RGBA_8888, 3);
            }
            newReader.setOnImageAvailableListener(this::onImageAvailable, handler);
            if (!service.resizeDisplay(displayId, newReader.getSurface(), newWidth, newHeight, dpi)) {
                closeQuietly(newReader);
                AppLog.e(TAG, "虚拟屏 resize 失败，保持原尺寸 " + width + "x" + height);
                return false;
            }
        } catch (RuntimeException | LinkageError e) {
            closeQuietly(newReader);
            AppLog.e(TAG, "虚拟屏绑定取帧通道失败", e);
            return false;
        }
        ImageReader oldReader;
        if (!recovery) AppLog.d(TAG, "虚拟屏尺寸 " + width + "x" + height + " -> " + newWidth + "x" + newHeight);
        synchronized (frameLock) {
            oldReader = reader;
            clearPendingFrame();
            width = newWidth;
            height = newHeight;
            densityDpi = dpi;
            if (!recovery) previousReadStatus = null;
            gpuReader = gpu;
            recoveryAttempted = recovery;
            acquiredFrames = 0;
            readError = null;
            lastAcquireAt = 0;
            reader = newReader;
            if (fullFrame != null && !fullFrame.isRecycled()) fullFrame.recycle();
            fullFrame = null;
            frameBytes = null;
            frameInfo = null;
        }
        closeQuietly(oldReader);
        ImageReader resizedReader = newReader;
        handler.post(() -> onImageAvailable(resizedReader));
        if (gpu || (!recovery && !consumers.isEmpty())) scheduleFrameCheck();
        return true;
    }

    // 屏方向锁定（A5）：先下发 user-rotation 命令，再按锁定方向调整 surface 尺寸；低版本返回 false 由调用方降级
    public boolean applyRotationLock(int rotation) {
        if (released || displayId <= 0) return false;
        if (!DisplayRotation.isSupported(android.os.Build.VERSION.SDK_INT)) {
            AppLog.e(TAG, "当前系统不支持按屏方向锁定（需要 Android 12+）");
            return false;
        }
        boolean sent = rotation < 0
                ? service.setDisplayRotation(displayId, -1)
                : service.setDisplayRotation(displayId, rotation);
        if (!sent) {
            AppLog.e(TAG, "方向锁定命令下发失败，保持跟随主屏");
            return false;
        }
        rotationLock = rotation;
        refreshDisplayRotation();
        // 锁定后只下发 user-rotation，不改变虚拟屏尺寸：尺寸跟着应用方向对调后，
        // 竖屏启动画面（如游戏的 TIMI 页）会在横屏帧里只占局部，截图/预览/识别都受影响。
        return true;
    }

    // 复用保留屏时，任务可能直接操作已在运行的应用。
    public void beginTask(boolean reused) {
        rate.reset(SystemClock.uptimeMillis());
        audio.begin();
        if (!isUsable()) {
            audio.end();
            return;
        }
        if (reused) {
            try {
                WindowTaskInfo info = service.topWindowTask(displayId);
                if (info != null) audio.track(info.packageName);
            } catch (RuntimeException e) {
                AppLog.e(TAG, "读取保留屏应用失败", e);
            }
        }
    }

    public void endTask() {
        audio.end();
    }

    // 启动失败仅撤销本次新增的包。主屏正在使用的目标由原有冲突检查处理。
    public boolean launch(String name, java.util.function.BooleanSupplier start) {
        boolean added = false;
        boolean started = false;
        try {
            if (name != null && !name.isEmpty()) {
                WindowTaskInfo main = service.topWindowTask(Display.DEFAULT_DISPLAY);
                if (main == null || !name.equals(main.packageName)) added = audio.prepare(name);
            }
            started = isUsable() && start.getAsBoolean();
            if (started) {
                noteActivity();
                audio.track(name);
            }
            return started;
        } finally {
            if (added && !started) audio.forget(name);
        }
    }

    // 仅处理本工具的虚拟屏和主屏，外接显示器不参与。
    public static void onAppWindow(int screen, String name) {
        if (name == null || name.isEmpty() || SESSIONS.isEmpty()) return;
        for (DisplaySession session : SESSIONS) {
            if (!session.isUsable()) continue;
            if (screen == Display.DEFAULT_DISPLAY) session.audio.forget(name);
            else if (screen > 0 && screen == session.displayId) session.audio.track(name);
        }
    }

    // 高频按键、手势与截图共用升档窗口。
    public void noteActivity() {
        int previous = captureFps();
        rate.request(SystemClock.uptimeMillis());
        if (captureFps() > previous && handler.hasCallbacks(drainFrame)) handler.post(drainFrame);
    }

    // 没有消费者时只保留最新的原始帧，静止画面的按需截图也能立即取得当前画面。
    public void addConsumer(Object token) {
        if (token == null || !isUsable() || !consumers.add(token)) return;
        handler.post(drainFrame);
        // 并发建屏时部分设备只给其中一块屏出帧，后台任务读图也需要各自的首帧恢复。
        if (frameInfo == null && !handler.hasCallbacks(checkFirstFrame)) scheduleFrameCheck();
    }

    public void removeConsumer(Object token) {
        if (token != null) consumers.remove(token);
    }

    public int getDisplayRotation() {
        return displayRotation;
    }

    private void refreshDisplayRotation() {
        try {
            DisplayManager manager = (DisplayManager) MainApplication.getInstance()
                    .getSystemService(Context.DISPLAY_SERVICE);
            Display display = manager == null ? null : manager.getDisplay(displayId);
            if (display == null) return;
            int rotation = display.getRotation();
            synchronized (frameLock) {
                if (rotation == displayRotation) return;
                displayRotation = rotation;
                clearPendingFrame();
                frameInfo = null;
            }
        } catch (RuntimeException e) {
            AppLog.e(TAG, "读取虚拟屏旋转失败", e);
        }
    }

    // 预览窗口可能重复绑定；录制只订阅画面，不算可见窗口。
    public synchronized void addFrameListener(FrameListener listener) {
        if (listener == null || !isUsable() || !previews.add(listener)) return;
        audio.preview(true);
        subscribe(listener);
    }

    // 只检查首帧。静止画面不持续出帧，也无需反复换面。
    private void scheduleFrameCheck() {
        handler.removeCallbacks(checkFirstFrame);
        handler.postDelayed(checkFirstFrame, FIRST_FRAME_WAIT_MS);
    }

    private final Runnable checkFirstFrame = this::recoverFirstFrame;

    // 先主动取一次队列，仍没有可读画面时换用硬件缓冲。兼容路径也失败则退回普通读屏。
    private void recoverFirstFrame() {
        synchronized (geometryLock) {
            if (!isUsable() || displayId <= 0 || (!gpuReader && consumers.isEmpty())) return;
            synchronized (frameLock) {
                if (frameInfo != null || (recoveryAttempted && !gpuReader)) return;
                consumePendingFrame(true);
                if (frameInfo != null) return;
                recoveryAttempted = true;
            }
            if (!isUsable()) return;
            boolean tryGpu = !gpuReader && Build.VERSION.SDK_INT >= 30;
            String status = currentReadStatus();
            AppLog.e(TAG, "屏 #" + displayId + " 首帧超时，尝试" + (tryGpu ? "硬件缓冲" : "重新绑定 RGBA") + "，" + status);
            previousReadStatus = previousReadStatus == null ? status : previousReadStatus + " → " + status;
            if (!replaceReader(width, height, densityDpi, tryGpu, true) && tryGpu && isUsable()) {
                previousReadStatus += " → 硬件缓冲绑定失败";
                replaceReader(width, height, densityDpi, false, true);
            }
        }
    }

    // 预览等待提示只读帧状态，不在主线程等待取帧锁。
    public boolean hasReadableFrame() {
        return frameInfo != null;
    }

    // 保留切换前的失败阶段，便于自检和导出诊断区分无帧与解码失败。
    public String frameStatus() {
        String previous = previousReadStatus;
        return "屏 #" + displayId + " " + (previous == null ? "" : previous + " → ") + currentReadStatus();
    }

    // 只记录通道、帧数和错误，不包含画面内容。
    private String currentReadStatus() {
        String error = readError;
        return (gpuReader ? "硬件缓冲" : "RGBA") + "，收到 " + acquiredFrames + " 帧，"
                + (hasReadableFrame() ? "已有可读帧" : "无可读帧") + (error == null ? "" : "，" + error);
    }

    // 后台录制不会改变应用声音。
    synchronized void addRecordingListener(FrameListener listener) {
        subscribe(listener);
    }

    private void subscribe(FrameListener listener) {
        if (!isUsable() || !frameListeners.addIfAbsent(listener)) return;
        addConsumer(listener);
    }

    public synchronized void removeFrameListener(FrameListener listener) {
        if (listener == null) return;
        frameListeners.remove(listener);
        removeConsumer(listener);
        if (previews.remove(listener) && previews.isEmpty()) {
            rate.reset(SystemClock.uptimeMillis());
            audio.preview(false);
        }
    }

    // 预览优先，只有录制订阅时保持录制的采样频率。
    int captureFps() {
        int fps = rate.fps(SystemClock.uptimeMillis(), !previews.isEmpty(), !frameListeners.isEmpty(), probeActive);
        return gpuReader ? Math.min(fps, GPU_READBACK_FPS) : fps;
    }

    private final Runnable drainFrame = () -> consumePendingFrame(false);
    private long lastAcquireAt;

    // 在获取缓冲区之前限速。多个回调合并为一次取最新帧，静止前的尾帧也会被处理。
    private void onImageAvailable(ImageReader source) {
        if (source != reader || handler.hasCallbacks(drainFrame)) return;
        consumePendingFrame(false);
    }

    private void consumePendingFrame(boolean requested) {
        synchronized (frameLock) {
            if (!isUsable() || displayId <= 0) return;
            long now = SystemClock.uptimeMillis();
            long wait = lastAcquireAt + 1000 / captureFps() - now;
            handler.removeCallbacks(drainFrame);
            if (!requested && wait > 0) {
                handler.postDelayed(drainFrame, wait);
                return;
            }
            try {
                Image image = reader.acquireLatestImage();
                if (image != null) {
                    acquiredFrames++;
                    clearPendingFrame();
                    pendingImage = image;
                    pendingInfo = new FrameInfo(id, displayId, ++imageVersion, image.getTimestamp(),
                            System.currentTimeMillis(), now, displayRotation);
                    lastAcquireAt = now;
                }
                if (pendingImage == null || !requested && consumers.isEmpty() && !probeActive) return;
                try {
                    if (!copyPendingFrame()) {
                        if (readError == null) recordReadError("帧数据不可读，格式 " + pendingImage.getFormat());
                        return;
                    }
                    if (frameInfo == null && recoveryAttempted) AppLog.d(TAG, "已恢复取帧 " + displayId
                            + (gpuReader ? " 硬件缓冲" : " RGBA"));
                    readError = null;
                    frameInfo = pendingInfo;
                    frameLock.notifyAll();
                    if (probeActive) analyzeProbeFrame();
                } finally {
                    clearPendingFrame();
                }
            } catch (RuntimeException | LinkageError e) {
                if (isUsable()) recordReadError(e.getClass().getSimpleName() + " " + e.getMessage());
                return;
            }
        }
        requestPreviewDispatch();
    }

    // 同一段连续失败只记一次，避免每帧写日志挤掉建屏信息。
    private void recordReadError(String error) {
        if (readError == null) AppLog.e(TAG, "采集虚拟屏帧失败 " + displayId + "，" + error);
        readError = error;
    }

    private void clearPendingFrame() {
        if (pendingImage != null) {
            pendingImage.close();
            pendingImage = null;
        }
        pendingInfo = null;
    }

    // RGBA 行宽可能含填充；按实际宽度压紧，与主屏截图共用行拷贝实现。
    private boolean copyPendingFrame() {
        if (gpuReader && Build.VERSION.SDK_INT >= 30) return copyHardwareFrame();
        Image.Plane[] planes = pendingImage.getPlanes();
        if (planes.length == 0) return false;
        Image.Plane plane = planes[0];
        ByteBuffer buffer = plane.getBuffer();
        int imageWidth = pendingImage.getWidth();
        int imageHeight = pendingImage.getHeight();
        int rowBytes = imageWidth * 4;
        int rowStride = plane.getRowStride();
        int bytes = rowBytes * imageHeight;
        if (plane.getPixelStride() != 4 || rowStride < rowBytes
                || buffer.limit() < (long) (imageHeight - 1) * rowStride + rowBytes) {
            recordReadError("像素步长 " + plane.getPixelStride() + "，行跨度 " + rowStride + "，长度 " + buffer.limit());
            return false;
        }
        buffer.rewind();
        if (rowStride != rowBytes) {
            if (frameBytes == null || frameBytes.length < bytes) frameBytes = new byte[bytes];
            if (RgbaImagePacker.pack(buffer, imageWidth, imageHeight, 4, rowStride, frameBytes) != bytes) {
                return false;
            }
            buffer = ByteBuffer.wrap(frameBytes, 0, bytes);
        }
        if (buffer.remaining() < bytes) return false;
        if (fullFrame == null || fullFrame.getWidth() != imageWidth || fullFrame.getHeight() != imageHeight) {
            if (fullFrame != null) fullFrame.recycle();
            fullFrame = Bitmap.createBitmap(imageWidth, imageHeight, Bitmap.Config.ARGB_8888);
        }
        fullFrame.copyPixelsFromBuffer(buffer);
        return true;
    }

    // PRIVATE 帧没有 CPU 像素平面，在归还 Image 前将硬件位图读回独立的软件位图。
    @androidx.annotation.RequiresApi(30)
    private boolean copyHardwareFrame() {
        try (HardwareBuffer buffer = pendingImage.getHardwareBuffer()) {
            if (buffer == null) return false;
            Bitmap hardware = Bitmap.wrapHardwareBuffer(buffer, null);
            if (hardware == null) return false;
            try {
                Bitmap copy = hardware.copy(Bitmap.Config.ARGB_8888, false);
                if (copy == null) return false;
                if (fullFrame != null) fullFrame.recycle();
                fullFrame = copy;
                return true;
            } finally {
                hardware.recycle();
            }
        }
    }

    // 输出线程只取最近的一帧，慢预览不会把收帧线程或队列拖住。
    private void requestPreviewDispatch() {
        if (isUsable() && !frameListeners.isEmpty() && outputQueued.compareAndSet(false, true)) {
            FRAME_OUTPUT.execute(this::dispatchPreviewFrame);
        }
    }

    private void dispatchPreviewFrame() {
        FrameInfo sent = null;
        try {
            synchronized (frameLock) {
                if (!isUsable() || fullFrame == null || frameInfo == null || frameListeners.isEmpty()) return;
                long now = SystemClock.uptimeMillis();
                long wait = lastDispatchAt + 1000 / captureFps() - now;
                handler.removeCallbacks(dispatchFrame);
                if (wait > 0) {
                    handler.postDelayed(dispatchFrame, wait);
                    return;
                }
                if (previewBuffer == null || previewBuffer.getWidth() != fullFrame.getWidth()
                        || previewBuffer.getHeight() != fullFrame.getHeight()) {
                    if (previewBuffer != null) previewBuffer.recycle();
                    previewBuffer = Bitmap.createBitmap(fullFrame.getWidth(), fullFrame.getHeight(), Bitmap.Config.ARGB_8888);
                }
                new Canvas(previewBuffer).drawBitmap(fullFrame, 0, 0, null);
                sent = frameInfo;
                lastDispatchAt = now;
            }
            for (FrameListener listener : frameListeners) {
                if (!isUsable()) break;
                try {
                    listener.onFrame(previewBuffer, sent);
                } catch (RuntimeException e) {
                    AppLog.e(TAG, "处理虚拟屏帧失败", e);
                }
            }
        } finally {
            outputQueued.set(false);
            synchronized (frameLock) {
                if (sent != null && frameInfo != sent) requestPreviewDispatch();
            }
        }
    }

    private final Runnable dispatchFrame = this::requestPreviewDispatch;

    // 管理页缩略图直接从最新帧转正并缩小，避免每秒复制多张全分辨率位图。
    public Bitmap thumbnail(int limit) {
        synchronized (frameLock) {
            if (!isUsable()) return null;
            consumePendingFrame(true);
            if (frameInfo == null || fullFrame == null) return null;
            float scale = Math.min(1f, (float) limit / Math.max(fullFrame.getWidth(), fullFrame.getHeight()));
            Matrix matrix = new Matrix();
            matrix.setRotate(-90f * frameInfo.rotation());
            matrix.postScale(scale, scale);
            Bitmap image = Bitmap.createBitmap(fullFrame, 0, 0, fullFrame.getWidth(), fullFrame.getHeight(), matrix, true);
            return image == fullFrame ? image.copy(Bitmap.Config.ARGB_8888, false) : image;
        }
    }

    // 有待处理的较新帧时等待它，屏幕静止时复用已经确认的最后一帧。
    public FrameSnapshot awaitFrame(long timeoutMillis) {
        return awaitFrame(timeoutMillis, false);
    }

    // 任务按应用看到的屏幕坐标读图；预览和录制仍消费自然方向的帧，自行处理旋转。
    public FrameSnapshot awaitTaskFrame(long timeoutMillis) {
        return awaitFrame(timeoutMillis, true);
    }

    // 在同一把锁内取帧和方向，直接生成独立副本，避免先复制再旋转两张整屏图。
    private FrameSnapshot awaitFrame(long timeoutMillis, boolean forTask) {
        long deadline = SystemClock.uptimeMillis() + timeoutMillis;
        synchronized (frameLock) {
            // 截图、取色、找图直接取队列中最新一帧，跳过后台采样间隔。
            if (timeoutMillis > 0) {
                noteActivity();
                consumePendingFrame(true);
            }
            while (isUsable()) {
                if (frameInfo != null && fullFrame != null && (pendingImage == null || timeoutMillis == 0)) {
                    Bitmap copy = copyFrame(fullFrame, forTask ? frameInfo.rotation() : 0);
                    return copy == null ? null : new FrameSnapshot(copy, frameInfo);
                }
                long remaining = deadline - SystemClock.uptimeMillis();
                if (remaining <= 0) break;
                try {
                    frameLock.wait(remaining);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return null;
        }
    }

    // 合成器把逻辑画面旋进固定尺寸的缓冲区，按帧反向转正，不插值以保留取色像素。
    static Bitmap copyFrame(Bitmap source, int rotation) {
        if (rotation == 0) return source.copy(Bitmap.Config.ARGB_8888, false);
        Matrix matrix = new Matrix();
        matrix.setRotate(-90f * rotation);
        return Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), matrix, false);
    }

    // 接管前先排空旧帧，后续必须拿到迁移后生成且可读取的画面。仅在工作线程调用。
    public int takeoverFrameVersion() {
        synchronized (frameLock) {
            consumePendingFrame(true);
            return imageVersion;
        }
    }

    public boolean hasTakeoverFrame(int afterVersion) {
        synchronized (frameLock) {
            consumePendingFrame(true);
            return isUsable() && frameInfo != null && frameInfo.version() > afterVersion
                    && fullFrame != null && !fullFrame.isRecycled() && !isDarkFrame(fullFrame);
        }
    }

    private final Runnable probeTimeout = this::finishProbeByTimeout;

    // 黑屏探测只报告症状，亮帧会结束当前探测。
    public void startRenderProbe() {
        synchronized (frameLock) {
            if (!isUsable()) return;
            probeActive = true;
            probeResult = RenderProbe.UNKNOWN;
            probeDarkFrames = 0;
            probeStartedAt = SystemClock.uptimeMillis();
            addConsumer(probeToken);
            handler.removeCallbacks(probeTimeout);
            handler.postDelayed(probeTimeout, PROBE_TIMEOUT_MS);
        }
    }

    public RenderProbe getRenderProbeResult() {
        return probeResult;
    }

    public boolean isRenderProbeActive() {
        return probeActive;
    }

    // 顶层窗口带 FLAG_SECURE：安全页只能黑屏，直接判定为 SECURE（不算建屏失败）
    public void markSecureWindow() {
        synchronized (frameLock) {
            resolveProbe(RenderProbe.SECURE);
        }
    }

    private void analyzeProbeFrame() {
        Bitmap bitmap = fullFrame;
        if (bitmap == null || bitmap.isRecycled()) return;
        long now = SystemClock.uptimeMillis();
        boolean dark = isDarkFrame(bitmap);
        if (dark) {
            probeDarkFrames++;
            if (probeDarkFrames >= PROBE_BLACK_FRAMES && now - probeStartedAt >= PROBE_BLACK_WINDOW_MS) {
                resolveProbe(RenderProbe.BLACK);
            }
        } else {
            resolveProbe(RenderProbe.RENDERING);
        }
    }

    private void finishProbeByTimeout() {
        synchronized (frameLock) {
            if (!probeActive) return;
            if (probeDarkFrames >= PROBE_BLACK_FRAMES) resolveProbe(RenderProbe.BLACK);
            else resolveProbe(frameInfo == null ? RenderProbe.NO_FRAME : RenderProbe.UNKNOWN);
        }
    }

    private void resolveProbe(RenderProbe result) {
        probeActive = false;
        probeResult = result;
        consumers.remove(probeToken);
        handler.removeCallbacks(probeTimeout);
        if (result == RenderProbe.BLACK) {
            AppLog.e(TAG, "虚拟屏连续 " + probeDarkFrames + " 帧全黑");
        }
    }

    // 稀疏采样亮度：全黑判定用，不做全图统计
    private static boolean isDarkFrame(Bitmap bitmap) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        long max = 0;
        for (int row = 0; row < PROBE_SAMPLE_ROWS; row++) {
            for (int column = 0; column < PROBE_SAMPLE_COLUMNS; column++) {
                int x = (int) ((column + 0.5) * width / PROBE_SAMPLE_COLUMNS);
                int y = (int) ((row + 0.5) * height / PROBE_SAMPLE_ROWS);
                x = Math.max(0, Math.min(width - 1, x));
                y = Math.max(0, Math.min(height - 1, y));
                int color = bitmap.getPixel(x, y);
                long luminance = (int) (((color >> 16 & 0xFF) * 299 + (color >> 8 & 0xFF) * 587 + (color & 0xFF) * 114) / 1000.0);
                if (luminance > max) max = luminance;
                if (max > PROBE_DARK_LUMINANCE) return false;
            }
        }
        return max <= PROBE_DARK_LUMINANCE;
    }

    // 释放：先放屏（DESTROY_CONTENT_ON_REMOVAL 会结束屏上的 App 窗口）再关 reader 与线程
    public void release() {
        synchronized (geometryLock) {
            if (released) return;
            released = true;
            audio.end();
            SESSIONS.remove(this);
            int id = displayId;
            displayId = -1;
            if (id > 0 && service != null) {
                try {
                    service.releaseDisplay(id);
                } catch (Throwable e) {
                    AppLog.e(TAG, "释放虚拟屏失败", e);
                }
            }
            synchronized (frameLock) {
                clearPendingFrame();
                ImageReader current = reader;
                reader = null;
                if (current != null) {
                    current.setOnImageAvailableListener(null, null);
                    closeQuietly(current);
                }
                if (fullFrame != null) fullFrame.recycle();
                fullFrame = null;
                frameInfo = null;
                frameBytes = null;
                frameLock.notifyAll();
            }
            handler.removeCallbacksAndMessages(null);
            FRAME_OUTPUT.execute(() -> {
                if (previewBuffer != null) previewBuffer.recycle();
                previewBuffer = null;
            });
            previews.clear();
            frameListeners.clear();
            consumers.clear();
            try {
                thread.quitSafely();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void closeQuietly(ImageReader imageReader) {
        if (imageReader == null) return;
        try {
            imageReader.close();
        } catch (Throwable ignored) {
        }
    }
}
