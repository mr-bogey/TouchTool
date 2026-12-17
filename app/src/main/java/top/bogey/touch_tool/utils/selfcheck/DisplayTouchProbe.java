package top.bogey.touch_tool.utils.selfcheck;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Display;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.service.display.DisplayGesture;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.service.display.DisplaySessionPool;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck.CheckResult;

// 仅在自检独占的新屏放置临时接收窗口，不能用命令退出码代替实际触摸。
public final class DisplayTouchProbe {
    private final CountDownLatch ready = new CountDownLatch(1);
    private final CountDownLatch received = new CountDownLatch(1);
    private final Rect bounds = new Rect();
    private WindowManager manager;
    private View target;
    private String error;
    private float downY;
    private boolean moved;

    private DisplayTouchProbe() {
    }

    // 后台等待窗口就绪和完整回执。所有退出路径都在主线程关闭窗口。
    public static CheckResult run(IDisplayService service, DisplaySessionPool.Leased lease) throws InterruptedException {
        if (lease.reused || !lease.controls) {
            return CheckResult.skip("正在复用虚拟屏，未发送手势。释放虚拟屏后可重新自检");
        }
        DisplaySession session = lease.session;
        int id = session.getDisplayId();
        if (id <= 0 || Looper.myLooper() == Looper.getMainLooper()) return CheckResult.skip("测试屏不可用");
        if (!Settings.canDrawOverlays(MainApplication.getInstance())) {
            return CheckResult.skip("缺少悬浮窗权限，无法创建测试窗口");
        }
        DisplayTouchProbe probe = new DisplayTouchProbe();
        Handler main = new Handler(Looper.getMainLooper());
        // 布局完成时输入窗口可能尚未注册，等待测试色实际出现在副屏帧中。
        CountDownLatch visible = new CountDownLatch(1);
        AtomicBoolean receivedFrame = new AtomicBoolean();
        DisplaySession.FrameListener listener = (frame, info) -> {
            receivedFrame.set(true);
            int color = frame.getPixel(frame.getWidth() / 2, frame.getHeight() / 2);
            if (Color.green(color) > 200 && Color.red(color) < 50 && Color.blue(color) < 50) {
                visible.countDown();
            }
        };
        session.addFrameListener(listener);
        main.post(() -> probe.show(id));
        try {
            if (!probe.ready.await(2, TimeUnit.SECONDS)) return CheckResult.skip("测试窗口未就绪");
            if (probe.error != null) return CheckResult.skip(probe.error);
            if (!visible.await(4, TimeUnit.SECONDS)) {
                String reason = receivedFrame.get() ? "已收到画面，但未识别到测试窗口" : "未收到可读画面";
                return CheckResult.skip(reason + "，未发送手势。" + session.frameStatus());
            }
            // 给系统输入分发器留出同步新窗口的时间。
            Thread.sleep(100);
            Rect area = probe.bounds;
            DisplayGesture.Result result = DisplayGesture.run(service, id, area,
                    DisplayGesture.swipe(area.centerX(), area.centerY() + area.height() / 6,
                            area.centerY() - area.height() / 6, 220), 1f, () -> !session.isUsable());
            if (!result.ok()) return CheckResult.fail(result.detail());
            if (!probe.received.await(1, TimeUnit.SECONDS)) {
                return CheckResult.fail("测试窗口未收到完整滑动，通道返回：" + result.detail());
            }
            String detail = "测试窗口收到滑动，" + result.detail();
            return result.attempts().size() == 1 ? CheckResult.pass(detail) : CheckResult.warn(detail);
        } finally {
            session.removeFrameListener(listener);
            main.post(() -> {
                if (probe.target != null && probe.target.isAttachedToWindow()) {
                    probe.manager.removeViewImmediate(probe.target);
                }
            });
        }
    }

    // 在副屏上直接接收事件，不启动或操作任何目标应用。
    private void show(int id) {
        Context context = MainApplication.getInstance();
        Display display = context.getSystemService(DisplayManager.class).getDisplay(id);
        if (display == null || !display.isValid()) {
            error = "测试屏已失效";
            ready.countDown();
            return;
        }
        try {
            int type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
            Context window = context.createDisplayContext(display).createWindowContext(type, null);
            manager = window.getSystemService(WindowManager.class);
            target = new View(window) {
                @Override
                public boolean onTouchEvent(MotionEvent event) {
                    switch (event.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN -> {
                            downY = event.getY();
                            moved = false;
                        }
                        case MotionEvent.ACTION_MOVE -> moved |= downY - event.getY() > getHeight() / 8f;
                        case MotionEvent.ACTION_UP -> {
                            if (moved) received.countDown();
                        }
                    }
                    return true;
                }
            };
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.OPAQUE);
            params.setTitle("TouchTool 滑动实测");
            target.setBackgroundColor(Color.GREEN);
            target.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
                if (ready.getCount() == 0 || target.getDisplay() == null || target.getDisplay().getDisplayId() != id
                        || target.getWidth() <= 0 || target.getHeight() <= 0) return;
                int[] pos = new int[2];
                target.getLocationOnScreen(pos);
                bounds.set(pos[0], pos[1], pos[0] + target.getWidth(), pos[1] + target.getHeight());
                ready.countDown();
            });
            manager.addView(target, params);
        } catch (RuntimeException e) {
            error = "测试窗口不可用：" + e.getClass().getSimpleName();
            ready.countDown();
        }
    }
}
