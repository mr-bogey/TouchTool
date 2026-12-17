package top.bogey.touch_tool.ui.custom.float_view;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.DisplaySessionPool;
import top.bogey.touch_tool.service.display.DisplaySessionPool.Target;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

// 虚拟屏实时预览：输出线程通过 TextureView 硬件 Canvas 绘制，最高 30 帧/秒。
// 右下角拖动或双指缩放整个悬浮窗。点击穿透时不拦截手势。
public class DisplayPreviewFloatView extends FrameLayout implements FloatInterface {
    private static final long STATE_CHECK_INTERVAL_MS = 1000L;
    private static volatile DisplayPreviewFloatView current;

    private final TaskRunnable runnable;
    private DisplaySession boundSession;
    private final DisplayPreviewChrome chrome;
    private final Target manualTarget;
    private final int viewportColor;
    private final TextureView textureView;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ScaleGestureDetector scaleDetector;
    private final boolean clickThrough;
    private volatile boolean dismissed;
    // 当前窗口尺寸（跟随虚拟屏横竖方向，旋转时用 FloatWindow.setSize 更新）
    private int lastWindowWidth;
    private int lastWindowHeight;

    // 画面通道：TextureView 的 SurfaceTexture 包成 Surface，收帧线程用硬件 Canvas 直绘
    private volatile Surface renderSurface;
    private volatile boolean hasDrawnFrame;
    private volatile boolean textureReady;
    private final AtomicBoolean drawing = new AtomicBoolean(false);
    private final Rect dstRect = new Rect();
    private final DisplaySession.FrameListener frameListener = this::drawFrame;

    public static void show(TaskRunnable runnable) {
        show(runnable, false);
    }

    // 后启动的任务不抢走正在看的画面，点执行悬浮窗上的屏号仍能主动切换。
    public static void show(TaskRunnable runnable, boolean automatic) {
        if (runnable == null) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            if (runnable.isFinished() || runnable.isStopped() || runnable.getDisplayId() <= 0) return;
            if (current != null) {
                if (current.runnable == runnable) {
                    if (!automatic) current.chrome.setCollapsed(false);
                    return;
                }
                if (automatic && current.stillValid()) return;
                current.dismiss();
            }
            MainAccessibilityService service = MainApplication.getInstance().getService();
            if (service == null) return;
            DisplayPreviewFloatView view = new DisplayPreviewFloatView(service, runnable, null);
            current = view;
            view.show();
        });
    }

    // 工具页在主线程切换已有画面。只订阅帧，不申请虚拟屏、改变自动预览设置或接管应用。
    public static void toggleCurrent(Context context) {
        List<Target> targets = DisplaySessionPool.getInstance().targets();
        if (targets.size() > 1) {
            chooseTarget(context, targets, target -> openTarget(context, target));
            return;
        }
        if (current != null && !current.stillValid()) current.dismiss();
        if (targets.isEmpty()) {
            Toast.makeText(context, R.string.display_pool_empty, Toast.LENGTH_SHORT).show();
        } else if (current != null && current.boundSession == targets.get(0).session()) {
            if (current.chrome.isCollapsed()) current.chrome.setCollapsed(false);
            else current.dismiss();
        } else {
            openTarget(context, targets.get(0));
        }
    }

    // 列表保留打开时的屏号和控制者，任务结束后点旧条目不能跳到其他屏。
    public static void chooseTarget(Context context, List<Target> targets, Consumer<Target> select) {
        DisplayPreviewFloatView previous = current;
        String windowTag = DisplayWindowFloatView.class.getName();
        View window = FloatWindow.getView(windowTag);
        if (window != null && !window.isShown()) window = null;
        View previousWindow = window;
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(context);
        ArrayAdapter<Target> adapter = new ArrayAdapter<>(builder.getContext(), R.layout.item_display_preview_target,
                R.id.displayTargetTitle, targets) {
            @NonNull @Override
            public View getView(int position, View convertView, @NonNull ViewGroup parent) {
                View row = super.getView(position, convertView, parent);
                Target target = targets.get(position);
                DisplaySession session = target.session();
                String name = target.taskTitle();
                boolean selected = previous != null && previous.boundSession == session;
                String state = context.getString(selected ? R.string.display_preview_selected
                        : target.controlled() ? R.string.display_pool_controlled : R.string.display_pool_retained);
                TextView title = row.findViewById(R.id.displayTargetTitle);
                title.setText(name == null || name.isEmpty()
                        ? context.getString(R.string.display_preview_screen, session.getDisplayId())
                        : context.getString(R.string.display_preview_target, session.getDisplayId(), name));
                TextView detail = row.findViewById(R.id.displayTargetState);
                detail.setText(context.getString(R.string.display_preview_item, state, session.getWidth(), session.getHeight()));
                return row;
            }
        };
        if (previousWindow != null) FloatWindow.hide(windowTag);
        if (previous != null) {
            FloatWindow.hide(DisplayPreviewFloatView.class.getName());
            builder.setNeutralButton(R.string.display_preview_close, (dialog, which) -> previous.dismiss());
        }
        builder.setTitle(R.string.display_preview_select)
                .setAdapter(adapter, (dialog, which) -> {
                    Target target = targets.get(which);
                    if (DisplaySessionPool.getInstance().isCurrent(target)) select.accept(target);
                    else Toast.makeText(context, R.string.display_preview_changed, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.cancel, null)
                .setOnDismissListener(dialog -> {
                    if (previous != null && previous == current) FloatWindow.show(DisplayPreviewFloatView.class.getName());
                    if (previousWindow != null && previousWindow == FloatWindow.getView(windowTag)) FloatWindow.show(windowTag);
                }).show();
    }

    // 只有选中不同的屏才替换现有预览。
    public static void openTarget(Context context, Target target) {
        if (current != null && current.boundSession == target.session() && current.stillValid()) {
            current.chrome.setCollapsed(false);
            return;
        }
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null || !DisplaySessionPool.getInstance().isCurrent(target)) {
            Toast.makeText(context, R.string.display_preview_changed, Toast.LENGTH_SHORT).show();
            return;
        }
        if (current != null) current.dismiss();
        current = new DisplayPreviewFloatView(service, null, target);
        current.show();
    }

    public static void dismissFor(TaskRunnable runnable) {
        DisplayPreviewFloatView view = current;
        if (view != null && view.runnable == runnable) {
            new Handler(Looper.getMainLooper()).post(view::dismiss);
        }
    }

    private DisplayPreviewFloatView(@NonNull Context context, TaskRunnable runnable, Target target) {
        super(context);
        this.runnable = runnable;
        manualTarget = target;
        boundSession = target == null ? null : target.session();
        this.clickThrough = SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.get();
        chrome = new DisplayPreviewChrome(this, true, clickThrough, this::dismiss, this::updateWindowSize,
                this::onCollapseChanged);
        viewportColor = chrome.viewportColor();
        chrome.setHeader(getContext().getText(R.string.display_preview_compact_title),
                getContext().getString(clickThrough ? R.string.display_preview_passthrough : R.string.display_preview_screen,
                        displayId()), R.drawable.icon_visibility);
        textureView = chrome.binding.displayTexture;
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surfaceTexture, int width, int height) {
                surfaceTexture.setDefaultBufferSize(width, height);
                renderSurface = new Surface(surfaceTexture);
                textureReady = true;
            }

            @Override
            public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surfaceTexture, int width, int height) {
                surfaceTexture.setDefaultBufferSize(width, height);
                // 静止画面也要按新窗口尺寸重绘一次。
                hasDrawnFrame = false;
            }

            @Override
            public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surfaceTexture) {
                textureReady = false;
                hasDrawnFrame = false;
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
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private float initialWidth, initialSpan;

            @Override
            public boolean onScaleBegin(ScaleGestureDetector detector) {
                initialWidth = textureView.getWidth();
                initialSpan = detector.getCurrentSpan();
                return initialSpan > 0 && initialWidth > 0;
            }

            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                chrome.resizeTo(initialWidth * detector.getCurrentSpan() / initialSpan);
                return true;
            }
        });
        scaleDetector.setQuickScaleEnabled(false);
    }

    @Override
    public void show() {
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null) return;
        int[] size = windowSize();
        int flag = clickThrough ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0;
        boolean shown = FloatWindow.with(service)
                .setLayout(this)
                .setTag(DisplayPreviewFloatView.class.getName())
                .setSpecial(true)
                .setDragAble(!clickThrough)
                .setAnimator(null)
                .setFlag(flag)
                .setSize(size[0], size[1])
                .setAnchor(EAnchor.TOP_RIGHT)
                .setLocation(EAnchor.TOP_RIGHT, -Math.round(DisplayUtil.dp2px(getContext(), 12)),
                        Math.round(DisplayUtil.dp2px(getContext(), 48)))
                .show();
        if (!shown) {
            dismiss();
            return;
        }
        lastWindowWidth = size[0];
        lastWindowHeight = size[1];
        // 场景变化时由帧回调驱动画面更新。
        if (runnable == null) boundSession.addFrameListener(frameListener);
        else bindPreview();
        handler.postDelayed(this::tick, STATE_CHECK_INTERVAL_MS);
    }

    // 按钮状态仍跟踪原任务或选中的屏，只暂停预览自己的帧订阅。
    private void onCollapseChanged() {
        if (dismissed) return;
        hasDrawnFrame = false;
        if (chrome.isCollapsed()) {
            if (boundSession != null) boundSession.removeFrameListener(frameListener);
        } else if (!stillValid()) {
            dismiss();
        } else {
            if (runnable == null) boundSession.addFrameListener(frameListener);
            else bindPreview();
            textureView.postOnAnimation(this::refreshFrame);
        }
    }

    // 留池后旧屏仍然可用，必须解绑原监听才能正确回到后台采集。
    private void bindPreview() {
        DisplaySession session = runnable.addFrameListener(frameListener);
        if (session == boundSession) return;
        if (boundSession != null) boundSession.removeFrameListener(frameListener);
        boundSession = session;
    }

    // 自动预览跟随任务，工具预览只绑定打开时的屏。
    private int displayId() {
        return runnable == null ? boundSession.getDisplayId() : runnable.getDisplayId();
    }

    // 逻辑尺寸已包含旋转。
    private int[] windowSize() {
        Rect screen = DisplayUtil.getScreenArea(getContext(), displayId());
        return screen.isEmpty() ? chrome.windowSize(1440, 3200) : chrome.windowSize(screen.width(), screen.height());
    }

    // 横竖屏切换时保留当前窗口档位。
    private void updateWindowSize() {
        if (dismissed) return;
        int[] size = windowSize();
        if (size[0] != lastWindowWidth || size[1] != lastWindowHeight) {
            lastWindowWidth = size[0];
            lastWindowHeight = size[1];
            try {
                chrome.resizeWindow(DisplayPreviewFloatView.class.getName(), size);
            } catch (Throwable ignored) {
            }
        }
    }

    // 预览绑定的是本次控制权，不能跟随屏池槽位复用。
    private boolean stillValid() {
        return manualTarget != null ? DisplaySessionPool.getInstance().isCurrent(manualTarget)
                : !runnable.isFinished() && !runnable.isStopped() && runnable.getDisplayId() > 0;
    }

    // 任务结束、屏释放或工具观察的控制者变更后关闭预览。
    private void tick() {
        if (dismissed) return;
        if (!stillValid()) {
            dismiss();
            return;
        }
        if (!chrome.isCollapsed()) {
            updateWindowSize();
            if (runnable != null) bindPreview();
            refreshFrame();
        }
        handler.postDelayed(this::tick, STATE_CHECK_INTERVAL_MS);
    }

    // 展开静止画面时主动读取最新缓存帧。
    private void refreshFrame() {
        if (dismissed || chrome.isCollapsed() || !stillValid()) return;
        if (!hasDrawnFrame) chrome.checkWaiting(boundSession, textureReady);
        if (textureReady && !hasDrawnFrame) {
            DisplaySession.FrameSnapshot frame = runnable == null ? boundSession.awaitFrame(0) : runnable.getPreviewFrame();
            if (frame != null) {
                drawFrame(frame.bitmap(), frame.info());
                frame.bitmap().recycle();
            }
        }
    }

    // 收帧线程直绘：等比缩放居中（保持整幅画面可见），上一帧没画完就丢新帧
    private void drawFrame(Bitmap frame, DisplaySession.FrameInfo info) {
        if (dismissed || chrome.isCollapsed() || frame == null || frame.isRecycled() || !textureReady) return;
        if (manualTarget != null && !DisplaySessionPool.getInstance().isCurrent(manualTarget)) return;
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
            int frameWidth = frame.getWidth();
            int frameHeight = frame.getHeight();
            if (viewWidth <= 0 || viewHeight <= 0 || frameWidth <= 0 || frameHeight <= 0) return;
            int rotation = info.rotation();
            canvas.drawColor(viewportColor);
            if (rotation == 0) {
                // 窗口切换尺寸期间仍完整显示画面。
                float ratio = Math.min(viewWidth / (float) frameWidth, viewHeight / (float) frameHeight);
                int width = Math.round(frameWidth * ratio);
                int height = Math.round(frameHeight * ratio);
                int left = (viewWidth - width) / 2;
                int top = (viewHeight - height) / 2;
                dstRect.set(left, top, left + width, top + height);
                canvas.drawBitmap(frame, null, dstRect, null);
            } else {
                // 帧是显示输出缓冲的自然方向：user-rotation 锁定后合成器按 rotation 把逻辑画面旋进缓冲，
                // 这里要反向补偿（画布顺时针为正，rotation=1 时转 -90°），否则画面会倒转 180°
                boolean swap = rotation == 1 || rotation == 3;
                // 旋转画布后视图可用宽高对调；dst 仍按帧原始宽高算，否则会再对调一次变成竖条
                float availableWidth = swap ? viewHeight : viewWidth;
                float availableHeight = swap ? viewWidth : viewHeight;
                float ratio = Math.min(availableWidth / (float) frameWidth,
                        availableHeight / (float) frameHeight);
                int width = Math.round(frameWidth * ratio);
                int height = Math.round(frameHeight * ratio);
                dstRect.set(-width / 2, -height / 2, width / 2, height / 2);
                canvas.save();
                canvas.translate(viewWidth / 2f, viewHeight / 2f);
                canvas.rotate(-rotation * 90f);
                canvas.drawBitmap(frame, null, dstRect, null);
                canvas.restore();
            }
            // 提交失败仍保留等待态，下次检查会重绘缓存帧。
            Canvas finished = canvas;
            canvas = null;
            surface.unlockCanvasAndPost(finished);
            if (surface != renderSurface || chrome.isCollapsed()) return;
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

    // 单指留给父窗移动。双指只调整窗体，手势结束后恢复单指拖动。
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (clickThrough) return false;
        if (event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
            requestDisallowInterceptTouchEvent(true);
        }
        scaleDetector.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            requestDisallowInterceptTouchEvent(false);
        }
        return true;
    }

    @Override
    public void dismiss() {
        if (dismissed) return;
        dismissed = true;
        handler.removeCallbacksAndMessages(null);
        if (boundSession != null) boundSession.removeFrameListener(frameListener);
        boundSession = null;
        try {
            FloatWindow.dismiss(DisplayPreviewFloatView.class.getName());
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
