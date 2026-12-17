package top.bogey.touch_tool.ui.custom.float_view;

import android.content.Context;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.display.DisplayBootstrap;
import top.bogey.touch_tool.service.display.DisplayCapability;
import top.bogey.touch_tool.service.display.DisplayFlags;
import top.bogey.touch_tool.service.display.DisplayKeepAlivePolicy;
import top.bogey.touch_tool.service.display.DisplayProfile;
import top.bogey.touch_tool.service.display.DisplayRotation;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.DisplaySessionPool;
import top.bogey.touch_tool.service.display.DisplayTouchMap;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

// 可操作窗口仅向自己控制的屏发送触摸。选择已有任务屏时只读镜像。
// 帧走 DisplaySession 的帧监听 + TextureView 硬件 Canvas 直绘：绘制在收帧线程，主线程不参与，按会话帧率分发。
public class DisplayWindowFloatView extends FrameLayout implements FloatInterface {
    private static final String TAG = "虚拟屏";
    // 会话状态兜底检查（画面走帧回调，这里只处理重建/释放）
    private static final long STATE_CHECK_INTERVAL_MS = 1000L;
    // 屏失效后最多重建几次，避免通道一直不可用时无限重试
    private static final int MAX_REBIND_ATTEMPTS = 3;
    private static volatile DisplayWindowFloatView current;
    private static final ExecutorService OPERATIONS = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "display-window");
        thread.setDaemon(true);
        return thread;
    });

    private final String packageName;
    private final DisplaySessionPool.Target mirrorTarget;
    private final TextureView textureView;
    private final DisplayPreviewChrome chrome;
    private final int viewportColor;
    private final CharSequence appLabel;
    private final Handler handler = new Handler(Looper.getMainLooper());
    // 任务已控制屏幕时，悬浮窗持有只读租约。
    private volatile DisplaySessionPool.Leased ownedLease;
    private volatile DisplaySession session;
    private volatile boolean dismissed;
    private final long epoch = DisplayBootstrap.epoch();
    private boolean bindingSession;
    private int bindAttempts;
    // 当前窗口尺寸（跟随虚拟屏横竖方向，旋转时用 FloatWindow.setSize 更新）
    private int lastWindowWidth;
    private int lastWindowHeight;
    // 主线程只封装坐标，工作线程串行注入并合并积压的 MOVE。
    private Gesture gesture;

    private record DrawnFrame(DisplaySession.FrameInfo info, int width, int height) {}

    private static final class Gesture {
        final IDisplayService service;
        final DisplaySession session;
        final int displayId;
        final int rotation;
        final int width;
        final int height;
        final long startedAt;
        final int[] start;
        final AtomicReference<int[]> pending = new AtomicReference<>();
        final AtomicBoolean moveQueued = new AtomicBoolean();
        int[] last;
        boolean downSent;

        Gesture(IDisplayService service, DisplaySession session, int rotation, int width, int height,
                long startedAt, int[] start) {
            this.service = service;
            this.session = session;
            this.displayId = session.getDisplayId();
            this.rotation = rotation;
            this.width = width;
            this.height = height;
            this.startedAt = startedAt;
            this.start = start;
            this.last = start;
        }
    }

    // 画面通道：TextureView 的 SurfaceTexture 包成 Surface，收帧线程用硬件 Canvas 直绘
    private volatile Surface renderSurface;
    private volatile DrawnFrame renderedFrame;
    private volatile boolean textureReady;
    private volatile boolean hasDrawnFrame;
    private final AtomicBoolean drawing = new AtomicBoolean(false);
    private final Rect dstRect = new Rect();
    private final DisplaySession.FrameListener frameListener = this::drawFrame;

    public static void show(String packageName) {
        if (packageName == null || packageName.isEmpty()) return;
        show(packageName, null);
    }

    // 选择已有屏时不启动应用。
    public static void showMirror(DisplaySessionPool.Target target) {
        if (current != null && current.session == target.session()) return;
        show(null, target);
    }

    // 指定现有会话时以空串区分手动控制和只读镜像，不启动新应用。
    public static void control(DisplaySessionPool.Target target) {
        show("", target);
    }

    public static boolean controls(DisplaySessionPool.Target target) {
        return current != null && current.ownedLease != null && current.ownedLease.controls
                && current.ownedLease == target.controller();
    }

    // 在主线程切换可操作窗口和只读镜像。
    private static void show(String packageName, DisplaySessionPool.Target target) {
        new Handler(Looper.getMainLooper()).post(() -> {
            if (current != null) current.dismiss();
            MainAccessibilityService service = MainApplication.getInstance().getService();
            if (service == null) {
                Toast.makeText(MainApplication.getInstance(),
                        R.string.display_window_a11y_missing, Toast.LENGTH_SHORT).show();
                return;
            }
            DisplayWindowFloatView view = new DisplayWindowFloatView(service, packageName, target);
            current = view;
            view.show();
        });
    }

    public static void dismissWindow() {
        DisplayWindowFloatView view = current;
        if (view != null) new Handler(Looper.getMainLooper()).post(view::dismiss);
    }

    private DisplayWindowFloatView(@NonNull Context context, String packageName, DisplaySessionPool.Target target) {
        super(context);
        this.packageName = packageName;
        mirrorTarget = target;
        appLabel = target == null ? applicationLabel(context, packageName) : packageName == null
                ? context.getText(R.string.display_preview_mirror) : "屏 " + target.session().getDisplayId();
        chrome = new DisplayPreviewChrome(this, false, false, this::dismiss, this::resizeWindow,
                this::onCollapseChanged);
        viewportColor = chrome.viewportColor();
        chrome.setHeader(appLabel, getContext().getText(R.string.display_preview_waiting), R.drawable.icon_touch_app);
        textureView = chrome.binding.displayTexture;
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surfaceTexture, int width, int height) {
                // buffer 尺寸必须跟视图一致，否则硬件 Canvas 只有一小块可画区
                surfaceTexture.setDefaultBufferSize(Math.max(1, width), Math.max(1, height));
                renderSurface = new Surface(surfaceTexture);
                textureReady = true;
            }

            @Override
            public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surfaceTexture, int width, int height) {
                surfaceTexture.setDefaultBufferSize(Math.max(1, width), Math.max(1, height));
                hasDrawnFrame = false;
            }

            @Override
            public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surfaceTexture) {
                textureReady = false;
                hasDrawnFrame = false;
                renderedFrame = null;
                chrome.setFrameReady(false);
                Surface old = renderSurface;
                renderSurface = null;
                if (old != null) {
                    try {
                        old.release();
                    } catch (Throwable ignored) {
                    }
                }
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surfaceTexture) {
            }
        });
    }

    // 找不到应用标签时保留包名，避免等待期间出现空标题。
    private static CharSequence applicationLabel(Context context, String packageName) {
        PackageManager manager = context.getPackageManager();
        try {
            return manager.getApplicationLabel(manager.getApplicationInfo(packageName, 0));
        } catch (PackageManager.NameNotFoundException ignored) {
            return packageName;
        }
    }

    @Override
    public void show() {
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null) return;
        DisplaySession initial = mirrorTarget == null ? DisplaySessionPool.getInstance().currentSession() : mirrorTarget.session();
        int[] size = windowSize(initial);
        boolean shown = FloatWindow.with(service)
                .setLayout(this)
                .setTag(DisplayWindowFloatView.class.getName())
                .setSpecial(true)
                .setDragAble(true)
                .setAnimator(null)
                .setSize(size[0], size[1])
                .setLocation(EAnchor.CENTER, 0, 0)
                .show();
        if (!shown) {
            toast(R.string.display_window_a11y_missing);
            dismiss();
            return;
        }
        lastWindowWidth = size[0];
        lastWindowHeight = size[1];
        textureView.setOnTouchListener(this::onTouch);
        bindSession();
        handler.postDelayed(checkSession, STATE_CHECK_INTERVAL_MS);
    }

    // 窗口尺寸：跟随虚拟屏当前方向（横屏时窗口横过来），比例取旋转后的逻辑宽高
    private int[] windowSize(DisplaySession target) {
        int rotation = target == null ? 0 : target.getDisplayRotation();
        int[] oriented = target == null ? new int[]{1440, 3200}
                : DisplayRotation.orientedSize(target.getWidth(), target.getHeight(), rotation);
        return chrome.windowSize(Math.max(1, oriented[0]), Math.max(1, oriented[1]));
    }

    // 按钮不持有预览帧订阅，原有租约和应用仍然保留。
    private void onCollapseChanged() {
        hasDrawnFrame = false;
        renderedFrame = null;
        DisplaySession active = session;
        if (dismissed || active == null) return;
        if (chrome.isCollapsed()) active.removeFrameListener(frameListener);
        else {
            active.addFrameListener(frameListener);
            textureView.postOnAnimation(() -> refreshFrame(active));
        }
    }

    // 切换窗口大小时结束旧坐标系下的手势。
    private void resizeWindow() {
        if (dismissed) return;
        cancelGesture();
        updateWindowSize(session);
    }

    // 方向变化（应用横竖屏切换）时同步窗口尺寸
    private void updateWindowSize(DisplaySession target) {
        int[] size = windowSize(target);
        if (size[0] == lastWindowWidth && size[1] == lastWindowHeight) return;
        lastWindowWidth = size[0];
        lastWindowHeight = size[1];
        try {
            chrome.resizeWindow(DisplayWindowFloatView.class.getName(), size);
        } catch (Throwable ignored) {
        }
    }

    // 读取目标应用声明的方向，把虚拟屏锁到对应显示方向（只改 user-rotation，不改屏尺寸）
    private void applyAppOrientation(DisplaySession target, String targetPackage) {
        if (target == null || targetPackage == null) return;
        try {
            PackageManager manager = getContext().getPackageManager();
            Intent launch = manager.getLaunchIntentForPackage(targetPackage);
            if (launch == null || launch.getComponent() == null) return;
            ComponentName component = launch.getComponent();
            ActivityInfo info = manager.getActivityInfo(component, 0);
            int rotation = DisplayRotation.fromScreenOrientation(info.screenOrientation);
            if (rotation == DisplayRotation.ROTATION_UNKNOWN) return;
            boolean landscape = rotation == DisplayRotation.ROTATION_90 || rotation == DisplayRotation.ROTATION_270;
            boolean portrait = rotation == DisplayRotation.ROTATION_0 || rotation == DisplayRotation.ROTATION_180;
            if (!landscape && !portrait) return;
            target.applyRotationLock(landscape ? DisplayRotation.ROTATION_90 : DisplayRotation.ROTATION_0);
        } catch (Throwable e) {
            AppLog.e(TAG, "读取应用方向失败：" + targetPackage, e);
        }
    }

    // 建屏、启动、方向锁定和归还都在工作线程执行。
    private void bindSession() {
        if (bindingSession || dismissed) return;
        if (bindAttempts > MAX_REBIND_ATTEMPTS) {
            toast(R.string.display_window_released);
            dismiss();
            return;
        }
        bindAttempts++;
        bindingSession = true;
        DisplaySessionPool.Leased stale = detachSession();
        OPERATIONS.execute(() -> {
            DisplaySessionPool pool = DisplaySessionPool.getInstance();
            pool.release(stale);
            DisplaySessionPool.Leased lease = null;
            int code = IDisplayService.START_NO_SERVICE;
            try {
                IDisplayService service = DisplayCapability.displayService();
                if (!dismissed && service != null) {
                    lease = mirrorTarget != null ? (packageName == null ? pool.acquireMirror(mirrorTarget, epoch)
                            : pool.takeControl(mirrorTarget, epoch, "手动控制"))
                            : pool.acquireControl(DisplayProfile.fromJson(SettingSaver.TASK_DISPLAY_PROFILE.get()),
                            DisplayFlags.clampPreset(SettingSaver.TASK_DISPLAY_FLAGS_PRESET.get()),
                            DisplayKeepAlivePolicy.destroy(), epoch, true);
                    if (lease != null && !dismissed && lease.controls) {
                        code = mirrorTarget != null ? IDisplayService.START_OK : service.startApp(lease.getDisplayId(), packageName);
                        if (mirrorTarget == null && code == IDisplayService.START_OK) applyAppOrientation(lease.session, packageName);
                    }
                }
            } catch (RuntimeException e) {
                AppLog.e(TAG, "窗口化虚拟屏绑定失败", e);
            }
            DisplaySessionPool.Leased acquired = lease;
            int result = code;
            handler.post(() -> finishBind(acquired, result));
        });
    }

    private void finishBind(DisplaySessionPool.Leased acquired, int result) {
        bindingSession = false;
        if (dismissed || epoch != DisplayBootstrap.epoch()) {
            OPERATIONS.execute(() -> DisplaySessionPool.getInstance().release(acquired));
            if (!dismissed) dismiss();
            return;
        }
        if (acquired == null) {
            if (bindAttempts > MAX_REBIND_ATTEMPTS) {
                toast(result == IDisplayService.START_NO_SERVICE && !DisplayCapability.hasDisplayService()
                        ? R.string.display_window_no_channel : R.string.display_window_build_failed);
                dismiss();
            }
            return;
        }
        ownedLease = acquired;
        DisplaySession live = acquired.session;
        session = live;
        if (!chrome.isCollapsed()) live.addFrameListener(frameListener);
        updateWindowSize(live);
        chrome.setHeader(acquired.controls ? appLabel : getContext().getText(R.string.display_preview_mirror),
                getContext().getString(acquired.controls ? R.string.display_preview_controls
                        : R.string.display_window_mirror_title, live.getDisplayId()),
                acquired.controls ? R.drawable.icon_touch_app : R.drawable.icon_visibility);
        if (acquired.controls && result != IDisplayService.START_OK && result != IDisplayService.START_IN_USE_ON_MAIN) {
            toast(getContext().getString(R.string.display_window_app_failed, packageName));
        }
    }

    private DisplaySessionPool.Leased detachSession() {
        cancelGesture();
        DisplaySession previous = session;
        session = null;
        if (previous != null) previous.removeFrameListener(frameListener);
        hasDrawnFrame = false;
        chrome.setFrameReady(false);
        renderedFrame = null;
        DisplaySessionPool.Leased stale = ownedLease;
        ownedLease = null;
        return stale;
    }

    // 屏被手动释放时关闭；系统回收或断连时可尝试改绑。
    private final Runnable checkSession = this::tick;

    private boolean controlsLease() {
        var lease = ownedLease;
        return lease != null && lease.controls && lease.session.isUsable();
    }

    private void tick() {
        if (dismissed) return;
        if (epoch != DisplayBootstrap.epoch() || (mirrorTarget != null
                && !DisplaySessionPool.getInstance().isCurrent(mirrorTarget)
                && !controlsLease())) {
            toast(R.string.display_window_released);
            dismiss();
            return;
        }
        DisplaySession active = session;
        // 任务销毁屏幕时只读镜像随之关闭。
        if (active != null && active.isReleased() && ownedLease != null && !ownedLease.controls) {
            toast(R.string.display_window_released);
            dismiss();
            return;
        }
        if (active == null || !active.isUsable()) {
            bindSession();
        } else if (!chrome.isCollapsed()) {
            updateWindowSize(active);
            refreshFrame(active);
        }
        handler.postDelayed(checkSession, STATE_CHECK_INTERVAL_MS);
    }

    // 展开后即使应用静止也要重画一次。
    private void refreshFrame(DisplaySession active) {
        if (dismissed || session != active || chrome.isCollapsed() || hasDrawnFrame) return;
        chrome.checkWaiting(active, textureReady);
        if (!textureReady) return;
        OPERATIONS.execute(() -> {
            if (session != active || chrome.isCollapsed() || hasDrawnFrame) return;
            DisplaySession.FrameSnapshot frame = active.awaitFrame(0);
            if (frame != null) {
                try {
                    drawFrame(frame.bitmap(), frame.info());
                } finally {
                    frame.bitmap().recycle();
                }
            }
        });
    }

    // 收帧线程直绘到 TextureView：硬件 Canvas 零拷贝 blit，主线程不参与；上一帧没画完就丢新帧
    private void drawFrame(Bitmap frame, DisplaySession.FrameInfo info) {
        if (mirrorTarget != null && !DisplaySessionPool.getInstance().isCurrent(mirrorTarget)
                && !controlsLease()) return;
        if (dismissed || chrome.isCollapsed() || session == null || session.getDisplayId() != info.displayId() || frame == null || frame.isRecycled() || !textureReady) return;
        Surface surface = renderSurface;
        if (surface == null || !surface.isValid()) return;
        if (!drawing.compareAndSet(false, true)) return;
        Canvas canvas = null;
        try {
            try {
                canvas = surface.lockHardwareCanvas();
            } catch (Throwable ignored) {
            }
            if (canvas == null) {
                try {
                    canvas = surface.lockCanvas(null);
                } catch (Throwable ignored) {
                }
            }
            if (canvas == null) return;
            int viewWidth = canvas.getWidth();
            int viewHeight = canvas.getHeight();
            int rotation = info.rotation();
            canvas.drawColor(viewportColor);
            if (rotation == 0) {
                dstRect.set(0, 0, viewWidth, viewHeight);
                canvas.drawBitmap(frame, null, dstRect, null);
            } else {
                // 帧是显示输出缓冲的自然方向：user-rotation 锁定后合成器按 rotation 把逻辑画面旋进缓冲，
                // 这里要反向补偿（画布顺时针为正，rotation=1 时转 -90°），否则画面会倒转 180°
                boolean swap = rotation == 1 || rotation == 3;
                // 旋转画布后视图可用宽高对调；dst 仍按帧原始宽高算，否则会再对调一次变成竖条
                float availableWidth = swap ? viewHeight : viewWidth;
                float availableHeight = swap ? viewWidth : viewHeight;
                float ratio = Math.min(availableWidth / (float) frame.getWidth(),
                        availableHeight / (float) frame.getHeight());
                int width = Math.round(frame.getWidth() * ratio);
                int height = Math.round(frame.getHeight() * ratio);
                dstRect.set(-width / 2, -height / 2, width / 2, height / 2);
                canvas.save();
                canvas.translate(viewWidth / 2f, viewHeight / 2f);
                canvas.rotate(-rotation * 90f);
                canvas.drawBitmap(frame, null, dstRect, null);
                canvas.restore();
            }
            // 只有成功提交到当前窗口的画面才能解除等待并允许按画面坐标操作。
            Canvas finished = canvas;
            canvas = null;
            surface.unlockCanvasAndPost(finished);
            if (surface != renderSurface || chrome.isCollapsed() || session == null || session.getDisplayId() != info.displayId()) return;
            renderedFrame = new DrawnFrame(info, frame.getWidth(), frame.getHeight());
            if (!hasDrawnFrame) {
                hasDrawnFrame = true;
                handler.post(() -> {
                    if (!dismissed && hasDrawnFrame) chrome.setFrameReady(true);
                });
            }
        } catch (Throwable ignored) {
        } finally {
            if (canvas != null) {
                try {
                    surface.unlockCanvasAndPost(canvas);
                } catch (Throwable ignored) {
                }
            }
            drawing.set(false);
        }
    }

    // 手势期间使用按下时的会话和画面几何，旋转或释放时收尾。
    private boolean onTouch(View view, MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            cancelGesture();
            DisplaySession active = session;
            DrawnFrame frame = renderedFrame;
            IDisplayService service = DisplayCapability.displayService();
            if (active == null || !active.isUsable() || ownedLease == null || !ownedLease.controls
                    || frame == null || frame.info().displayId() != active.getDisplayId() || service == null) return false;
            int[] point = DisplayTouchMap.map(event.getX(), event.getY(), view.getWidth(), view.getHeight(),
                    frame.width(), frame.height(), frame.info().rotation());
            Gesture next = new Gesture(service, active, frame.info().rotation(), frame.width(), frame.height(),
                    event.getEventTime(), point);
            gesture = next;
            // 画面手势交给副屏，整窗拖动保留给标题栏。
            view.getParent().requestDisallowInterceptTouchEvent(true);
            OPERATIONS.execute(() -> {
                if (isCurrent(next)) next.downSent = service.injectDown(next.displayId, point[0], point[1]);
            });
            return true;
        }
        Gesture active = gesture;
        if (active == null) return false;
        if (!isCurrent(active) || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            cancelGesture();
            return true;
        }
        int[] point = DisplayTouchMap.map(event.getX(), event.getY(), view.getWidth(), view.getHeight(),
                active.width, active.height, active.rotation);
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            active.pending.set(point);
            enqueueMove(active);
        } else if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            gesture = null;
            active.pending.set(null);
            long duration = Math.max(50, event.getEventTime() - active.startedAt);
            float tapDistance = DisplayUtil.dp2px(getContext(), 8);
            OPERATIONS.execute(() -> completeGesture(active, point, duration, tapDistance));
        }
        return true;
    }

    private boolean isCurrent(Gesture active) {
        return !dismissed && session == active.session && active.session.isUsable()
                && active.rotation == active.session.getDisplayRotation()
                && active.width == active.session.getWidth() && active.height == active.session.getHeight();
    }

    private void enqueueMove(Gesture active) {
        if (!active.moveQueued.compareAndSet(false, true)) return;
        OPERATIONS.execute(() -> {
            int[] point = active.pending.getAndSet(null);
            if (point != null && active.downSent && isCurrent(active)) {
                active.service.injectMove(active.displayId, point[0], point[1]);
                active.last = point;
            }
            active.moveQueued.set(false);
            if (active.pending.get() != null) enqueueMove(active);
        });
    }

    private void completeGesture(Gesture active, int[] end, long duration, float tapDistance) {
        if (!isCurrent(active)) {
            abortGesture(active);
        } else if (active.downSent) {
            if (!active.service.injectUp(active.displayId, end[0], end[1])) abortGesture(active);
        } else if (Math.hypot(end[0] - active.start[0], end[1] - active.start[1]) < tapDistance) {
            active.service.injectTap(active.displayId, end[0], end[1]);
        } else {
            active.service.injectStroke(active.displayId, new int[]{active.start[0], end[0]},
                    new int[]{active.start[1], end[1]}, new long[]{0, duration});
        }
    }

    private void cancelGesture() {
        Gesture active = gesture;
        gesture = null;
        if (active != null) {
            active.pending.set(null);
            OPERATIONS.execute(() -> abortGesture(active));
        }
    }

    private void abortGesture(Gesture active) {
        if (active.downSent && active.session.isUsable()) {
            active.service.injectCancel(active.displayId, active.last[0], active.last[1]);
            active.downSent = false;
        }
    }

    private void toast(int res) {
        toast(getContext().getString(res));
    }

    private void toast(String message) {
        try {
            Toast.makeText(getContext(), message, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        // 窗口被系统（无障碍重启/后台清理）移出窗口树时也把屏还掉，
        // 否则池里的屏会一直挂着、应用继续在后台跑
        if (!dismissed) dismiss();
    }

    @Override
    public void dismiss() {
        if (dismissed) return;
        dismissed = true;
        handler.removeCallbacks(checkSession);
        DisplaySessionPool.Leased leased = detachSession();
        OPERATIONS.execute(() -> DisplaySessionPool.getInstance().release(leased));
        try {
            FloatWindow.dismiss(DisplayWindowFloatView.class.getName());
        } catch (Throwable ignored) {
        }
        Surface surface = renderSurface;
        renderSurface = null;
        if (surface != null) {
            try {
                surface.release();
            } catch (Throwable ignored) {
            }
        }
        textureReady = false;
        if (current == this) current = null;
    }
}
