package top.bogey.touch_tool.utils.float_window_manager;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.button.MaterialButton;

import org.json.JSONObject;
import org.junit.Test;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.node.NodeTouchAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinNode;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;

import static org.junit.Assert.*;

/** R15 仅在本包 Activity 令牌下挂载真实悬浮容器。无需悬浮权限、无障碍服务或全局输入。 */
public final class EngineWindowDeviceTest {
    private static final int PANEL = WindowManager.LayoutParams.TYPE_APPLICATION_PANEL;

    private static <T> T main(Callable<T> action) throws Exception {
        FutureTask<T> future = new FutureTask<>(action);
        assertTrue(new Handler(Looper.getMainLooper()).post(future));
        return future.get(10, TimeUnit.SECONDS);
    }

    // 只替换加窗时的系统窗口类型与令牌，布局、移动、显示和移除沿用产品组件。
    private static FloatWindowHelper attach(Activity activity, String marker, Runnable click) {
        FloatConfig config = new FloatConfig();
        config.tag = marker;
        MaterialButton button = new MaterialButton(activity);
        button.setText(marker);
        button.setContentDescription(marker);
        button.setOnClickListener(v -> click.run());
        config.layoutView = button;
        FloatWindowHelper helper = new FloatWindowHelper(activity, config);
        helper.manager = activity.getWindowManager();
        helper.params = new WindowManager.LayoutParams(config.width, config.height, PANEL,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.RGBA_8888);
        helper.params.token = activity.getWindow().getDecorView().getWindowToken();
        assertNotNull(helper.params.token);
        helper.params.gravity = Gravity.START | Gravity.TOP;
        helper.viewParent = new FloatViewParent(activity, helper);
        helper.viewParent.setVisibility(View.INVISIBLE);
        helper.viewParent.addView(button);
        helper.manager.addView(helper.viewParent, helper.params);
        return helper;
    }

    private static void await(Callable<Boolean> condition) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (!main(condition)) {
            if (SystemClock.uptimeMillis() >= deadline) fail("等待隔离窗口状态超时");
            SystemClock.sleep(25);
        }
    }

    // UiAutomation 的超时消息可能附带未命中事件列表。只向报告返回目标类型。
    private static AccessibilityEvent event(UiAutomation ui, Runnable dispatch, int type,
                                             String marker, int window) {
        try {
            return ui.executeAndWaitForEvent(dispatch,
                    e -> e.getEventType() == type
                            && (window < 0 || e.getWindowId() == window)
                            && Bench.app.getPackageName().equals(String.valueOf(e.getPackageName()))
                            && marker.equals(String.valueOf(e.getContentDescription())), 5000);
        } catch (TimeoutException ignored) {
            throw new AssertionError("等待本包无障碍事件超时，类型 " + type);
        }
    }

    // 只解析本次面板按钮主动发出的本包事件，不遍历活动窗口和其它应用节点。
    private static AccessibilityNodeInfo button(Instrumentation inst, UiAutomation ui,
                                                 View button, String marker) throws Exception {
        AccessibilityEvent event = event(ui,
                () -> inst.runOnMainSync(() -> button.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)),
                AccessibilityEvent.TYPE_VIEW_FOCUSED, marker, -1);
        try {
            AccessibilityNodeInfo node = event.getSource();
            assertNotNull(node);
            assertEquals(Bench.app.getPackageName(), node.getPackageName().toString());
            assertEquals(marker, node.getContentDescription().toString());
            assertTrue(node.isVisibleToUser() && node.isClickable() && node.isEnabled());
            return node;
        } finally {
            event.recycle();
        }
    }

    // 保持原手势节奏，单独记录 GesturePacing 的非零等待。
    private static final class TouchRun extends TaskRunnable {
        long elapsedNs;
        long paceNs;

        TouchRun(Task task, ManualStartAction start) {
            super(task, start);
        }

        @Override public void sleep(long ms) {
            long before = System.nanoTime();
            super.sleep(ms);
            if (ms > 0) paceNs += System.nanoTime() - before;
        }
    }

    // 临时节点在运行副本就绪后绑定，禁止把系统对象持久化。只有点击成功才执行尾部延迟。
    private static TouchRun click(AccessibilityNodeInfo target, boolean rust) {
        Task task = new Task();
        ManualStartAction start = new ManualStartAction();
        NodeTouchAction touch = new NodeTouchAction();
        // 精确模式只点已校验的事件源，不查找父节点。
        touch.getPins().get(5).getValue(PinBoolean.class).setValue(true);
        DelayAction success = new DelayAction();
        success.getDelay().setValue(new PinValueArea(0, 0));
        task.addAction(start);
        task.addAction(touch);
        task.addAction(success);
        start.getExecutePin().mutualAddLink(task, touch.getInPin());
        touch.getOutPin().mutualAddLink(task, success.getInPin());
        TouchRun run = new TouchRun(task, start);
        run.setDebug(false);
        long before = System.nanoTime();
        task.execute(run, start, ok -> {
            assertTrue(ok);
            NodeTouchAction copy = (NodeTouchAction) run.getTask().getAction(touch.getId());
            assertNotSame(copy, touch);
            copy.getNodePin().setValue(new PinNode(new NodeInfo(target)));
        });
        run.elapsedNs = System.nanoTime() - before;
        assertTrue(run.elapsedNs > run.paceNs);
        assertFalse(run.isStopped());
        assertEquals(rust ? "JAVA_FALLBACK" : "JAVA", run.getExecutionPath());
        assertEquals(2, run.getProgress());
        return run;
    }

    private static int screenX(View view) {
        int[] position = new int[2];
        view.getLocationOnScreen(position);
        return position[0];
    }

    // 同一套真实节点动作、View 监听与任务执行，分别验证默认 Java 和显式 Rust。
    private static void run(Activity activity, Instrumentation inst, UiAutomation ui,
                            boolean rust) throws Exception {
        EngineOptions.configure(rust);
        Task task = Bench.chain(100, false);
        String marker = "R15-" + UUID.randomUUID().toString().substring(0, 8);
        task.setTitle(marker);
        AtomicInteger calls = new AtomicInteger();
        FutureTask<TaskRunnable> job = new FutureTask<>(() -> {
            ManualStartAction start = (ManualStartAction) task.getActions().get(0);
            TaskRunnable run = new TaskRunnable(task, start);
            run.setDebug(false);
            task.execute(run, start, ok -> assertTrue(ok));
            return run;
        });
        FloatWindowHelper panel = main(() -> attach(activity, marker, () -> {
            if (calls.incrementAndGet() == 1) new Thread(job, "R15-panel").start();
        }));
        AccessibilityNodeInfo node = null;
        JSONObject row = new JSONObject().put("kind", "panel").put("type", PANEL);
        try {
            await(() -> panel.isAttached() && panel.viewParent.hasWindowFocus() && panel.viewParent.isShown());
            // 首次布局里窗口管理器重新居中，等第二帧落位后再读取真实屏幕坐标。
            CountDownLatch ready = new CountDownLatch(1);
            main(() -> {
                panel.viewParent.postOnAnimation(() -> panel.viewParent.postOnAnimation(ready::countDown));
                return null;
            });
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            inst.waitForIdleSync();
            int x = main(() -> screenX(panel.viewParent));
            main(() -> {
                panel.setRelativePoint(EAnchor.CENTER, EAnchor.CENTER, new Point(24, 0));
                return null;
            });
            await(() -> screenX(panel.viewParent) == x + 24 && panel.viewParent.hasWindowFocus());
            inst.waitForIdleSync();
            node = button(inst, ui, panel.config.layoutView, marker);
            AccessibilityNodeInfo target = node;
            TouchRun[] route = new TouchRun[1];
            long begin = System.nanoTime();
            AccessibilityEvent clicked = event(ui, () -> route[0] = click(target, rust),
                    AccessibilityEvent.TYPE_VIEW_CLICKED, marker, target.getWindowId());
            try {
                long eventNs = System.nanoTime() - begin;
                TaskRunnable run = job.get(10, TimeUnit.SECONDS);
                assertFalse(run.isStopped());
                assertEquals(run.getExecutionFallback(), rust ? "RUST_VM" : "JAVA", run.getExecutionPath());
                assertEquals(100, run.getProgress());
                row.put("path", run.getExecutionPath()).put("steps", run.getProgress())
                        .put("eventNs", eventNs).put("nodeNs", route[0].elapsedNs).put("paceNs", route[0].paceNs)
                        .put("event", clicked.getEventType()).put("package", clicked.getPackageName())
                        .put("nodePath", route[0].getExecutionPath()).put("nodeSteps", route[0].getProgress())
                        .put("movedPx", main(() -> screenX(panel.viewParent)) - x);
            } finally {
                clicked.recycle();
            }
        } finally {
            main(() -> {
                panel.dismissFloatWindow();
                DisplayUtil.resetStatusBarHeight();
                return null;
            });
            await(() -> !panel.isAttached());
            if (!job.isDone()) job.cancel(true);
            if (node != null) {
                try {
                    assertFalse(node.refresh());
                } finally {
                    node.recycle();
                }
            }
        }
        assertEquals(1, calls.get());
        Bench.emit(row.put("clicks", calls.get()).put("detached", true));
    }

    @Test public void accessibilityClickInOwnedPanel() throws Exception {
        Bench.require("windows");
        Activity activity = Bench.foreground(true);
        Bench.environment();
        assertNull(MainApplication.getInstance().getService());
        assertFalse(EngineOptions.enabled());
        assertTrue(RustCore.isAvailable());
        assertEquals(0, RustCore.activeHandles());
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        UiAutomation ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        try {
            run(activity, inst, ui, false);
            run(activity, inst, ui, true);
        } finally {
            EngineOptions.configure(false);
        }
        assertNull(MainApplication.getInstance().getService());
        assertEquals(0, EngineDiagnostics.snapshot().errors());
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(0, EngineDiagnostics.snapshot().cachedBytes());
        assertEquals(0, RustCore.activeHandles());
        Bench.emit(new JSONObject().put("kind", "release").put("handles", RustCore.activeHandles()));
    }
}
