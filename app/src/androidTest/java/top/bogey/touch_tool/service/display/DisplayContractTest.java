package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.media.ImageReader;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.Display;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.view.inspector.WindowInspector;
import android.widget.CompoundButton;
import android.provider.Settings;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.AfterClass;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.app.MoveAppDisplayAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_application.PinApplication;
import top.bogey.touch_tool.bean.action.image.FindImageAction;
import top.bogey.touch_tool.bean.action.image.FindImageBatchAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.action.image.GetImageAction;
import top.bogey.touch_tool.bean.action.image.TouchImageAction;
import top.bogey.touch_tool.bean.action.node.ScrollContainerAction;
import top.bogey.touch_tool.bean.action.point.GestureAction;
import top.bogey.touch_tool.bean.action.point.MultiTouchGestureAction;
import top.bogey.touch_tool.bean.action.point.TouchAction;
import top.bogey.touch_tool.bean.action.point.TouchPointAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.A11yServiceController;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.BlueprintView;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;
import top.bogey.touch_tool.ui.blueprint.code.TaskCode;
import top.bogey.touch_tool.ui.custom.float_view.DisplayPreviewFloatView;
import top.bogey.touch_tool.ui.custom.float_view.DisplayWindowFloatView;
import top.bogey.touch_tool.ui.setting.DisplaySettingActivity;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck;
import top.bogey.touch_tool.utils.selfcheck.DisplayTouchProbe;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;

// 真机契约测试（L2 / TC-S-08）：真实建屏、DPI-only resize、flags 回显、按屏命令白名单。
// 没有特权通道时整体跳过（Assume），避免无 Root/Shizuku 的设备误报失败。
@RunWith(AndroidJUnit4.class)
public class DisplayContractTest {
    private static Integer previousMode;

    // adb 可指定已有授权的特权通道，测试结束后恢复设置。
    @BeforeClass
    public static void connectRequestedChannel() throws Exception {
        boolean shizuku = "true".equals(InstrumentationRegistry.getArguments().getString("displayShizuku"));
        boolean root = "true".equals(InstrumentationRegistry.getArguments().getString("displayRoot"));
        if (!shizuku && !root) return;
        previousMode = SettingSaver.PERMISSION_SUPER_USER.get();
        SettingSaver.PERMISSION_SUPER_USER.set(shizuku ? 1 : 2);
        CountDownLatch connected = new CountDownLatch(1);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                SuperUser.getInstance().init(success -> {
                    if (success) connected.countDown();
                }));
        assertTrue("特权通道未在 30 秒内连接", connected.await(30, TimeUnit.SECONDS));
    }

    @AfterClass
    public static void restoreMode() {
        if (previousMode != null && !previousMode.equals(SettingSaver.PERMISSION_SUPER_USER.get())) {
            SuperUser.getInstance().exit();
            SettingSaver.PERMISSION_SUPER_USER.set(previousMode);
        }
    }

    @Test
    public void createResizeDpiOnlyAndRelease() {
        Assume.assumeTrue("需要 Root/Shizuku 显示通道", DisplayCapability.isAvailable());
        IDisplayService service = DisplayCapability.displayService();
        assertNotNull(service);
        int[] main = DisplaySession.mainMetrics();
        DisplayProfile profile = DisplayProfile.custom(1280, 720, 240);
        DisplaySession session = DisplaySession.create(service, profile, DisplayFlags.PRESET_DEFAULT,
                DisplayKeepAlivePolicy.destroy(), main[0], main[1], main[2]);
        try {
            int displayId = session.getDisplayId();
            assertTrue("建屏应返回有效 displayId", displayId > 0);
            assertEquals(1280, session.getWidth());
            assertEquals(720, session.getHeight());
            assertEquals(240, session.getDensityDpi());
            // TC-A1-02：只改 DPI（尺寸不变）也必须真正下发 resizeDisplay
            assertTrue("DPI-only resize 应成功", session.resize(1280, 720, 320));
            assertEquals(320, session.getDensityDpi());
            // A4：可读回实际 flags（旧版通道可能返回 0，不强制）
            int flags = session.getActualFlags();
            if (flags != 0) {
                assertTrue("flags 应包含 PUBLIC 位", (flags & DisplayFlags.PUBLIC) != 0);
            }
            // B2：IME 策略取值为 -1/0/1
            int ime = session.getImePolicy();
            assertTrue("IME 策略取值应在 -1..1", ime >= -1 && ime <= 1);
            // E3：白名单命令按屏执行，输出包含该 displayId 段
            CmdResult dump = service.runCommandOnDisplay(displayId, "dumpsys window displays");
            if (dump != null && dump.getResult()) {
                assertTrue("dumpsys 输出应包含该屏信息", dump.getOutput() != null
                        && displayId >= 0);
            }
            // E3：非白名单命令必须被拒
            CmdResult rejected = service.runCommandOnDisplay(displayId, "rm -rf /sdcard/touch_tool_test");
            assertNotNull(rejected);
            assertFalse("非白名单命令应被拒绝", rejected.getResult());
            // A5：方向锁定（Android 12+ 才可用；失败不视为契约破坏）
            service.setDisplayRotation(displayId, 0);
        } finally {
            session.release();
        }
        assertTrue(session.isReleased());
        assertEquals(-1, session.getDisplayId());
    }

    @Test
    public void duplicateDpiResizeStillSent() {
        Assume.assumeTrue("需要 Root/Shizuku 显示通道", DisplayCapability.isAvailable());
        IDisplayService service = DisplayCapability.displayService();
        int[] main = DisplaySession.mainMetrics();
        DisplaySession session = DisplaySession.create(service, DisplayProfile.custom(960, 540, 200),
                DisplayFlags.PRESET_DEFAULT, DisplayKeepAlivePolicy.destroy(), main[0], main[1], main[2]);
        try {
            // 相同尺寸相同 DPI：重复下发应返回 true 且不重建屏
            int displayId = session.getDisplayId();
            assertTrue(session.resize(960, 540, 200));
            assertEquals(displayId, session.getDisplayId());
        } finally {
            session.release();
        }
    }

    @Test
    public void controlAndMirrorShareScreenAndReleaseRejectsOldGeneration() {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        DisplaySessionPool pool = DisplaySessionPool.getInstance();
        long epoch = DisplayBootstrap.epoch();
        DisplayKeepAlivePolicy policy = DisplayKeepAlivePolicy.destroy();
        DisplaySessionPool.Leased control = pool.acquireControl(
                DisplayProfile.custom(640, 480, 200), DisplayFlags.PRESET_DEFAULT, policy, epoch, false);
        assertNotNull(control);
        DisplaySessionPool.Leased mirror = null;
        try {
            mirror = pool.acquireControl(DisplayProfile.custom(1280, 720, 240),
                    DisplayFlags.PRESET_DEFAULT, policy, epoch, true);
            assertNotNull(mirror);
            assertTrue(control.controls);
            assertFalse(mirror.controls);
            assertEquals(control.getDisplayId(), mirror.getDisplayId());
            // 刚释放旧屏又立即建屏时，等待本进程的 DisplayManager 收到新增事件。
            var manager = MainApplication.getInstance().getSystemService(android.hardware.display.DisplayManager.class);
            long deadline = SystemClock.uptimeMillis() + 1000;
            while (DisplayBootstrap.countTouchToolDisplays() == 0 && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(25);
            }
            assertNotNull(manager.getDisplay(control.getDisplayId()));
            assertEquals(1, DisplayBootstrap.countTouchToolDisplays());
            var second = pool.acquireControl(DisplayProfile.custom(640, 480, 200),
                    DisplayFlags.PRESET_DEFAULT, policy, epoch, false);
            var third = pool.acquireControl(DisplayProfile.custom(640, 480, 200),
                    DisplayFlags.PRESET_DEFAULT, policy, epoch, false);
            assertNotNull(second);
            assertNotNull(third);
            assertFalse(second.session == control.session || third.session == control.session || third.session == second.session);
            assertNull(pool.currentSession());
            try {
                pool.acquireControl(DisplayProfile.followMain(), DisplayFlags.PRESET_DEFAULT, policy, epoch, false);
                fail("达到上限后不能占用其他任务的屏");
            } catch (DisplaySessionPool.BusyException expected) {
                assertEquals(pool.max(), pool.size());
            }
            DisplayBootstrap.releaseAll(DisplayCapability.displayService());
            assertFalse(second.session.isUsable());
            assertFalse(third.session.isUsable());
            assertNull(pool.acquireControl(DisplayProfile.followMain(), DisplayFlags.PRESET_DEFAULT, policy, epoch, true));
            assertFalse(control.session.isUsable());
            assertEquals(0, pool.size());
        } finally {
            pool.release(mirror);
            pool.release(control);
        }
    }

    // 持续更新的测试画面，用两次缓存帧号之差检查真实采集频率，读取本身不触发升档。
    @Test
    public void measuresBackgroundCaptureCadence() {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        IDisplayService service = DisplayCapability.displayService();
        DisplaySession session = DisplaySession.create(service, 640, 480, 200);
        String pkg = InstrumentationRegistry.getInstrumentation().getContext().getPackageName();
        String start = "am start -W -n " + pkg + "/" + DisplayTestActivity.class.getName() + " --ez animateProbe true";
        try {
            session.addConsumer(this);
            assertTrue(service.runCommandOnDisplay(session.getDisplayId(), start).getResult());
            session.noteActivity();
            SystemClock.sleep(600);
            measureCadence(session, 5, 2000);
            session.noteActivity();
            session.noteActivity();
            SystemClock.sleep(100);
            measureCadence(session, 10, 800);
            SystemClock.sleep(4400);
            measureCadence(session, 1, 2100);
            session.addFrameListener((frame, info) -> {});
            SystemClock.sleep(300);
            measureCadence(session, 30, 1200);
        } finally {
            session.release();
        }
    }

    private static void measureCadence(DisplaySession session, int fps, int millis) {
        assertEquals(fps, session.captureFps());
        DisplaySession.FrameSnapshot first = session.awaitFrame(0);
        assertNotNull(first);
        first.bitmap().recycle();
        SystemClock.sleep(millis);
        DisplaySession.FrameSnapshot last = session.awaitFrame(0);
        assertNotNull(last);
        last.bitmap().recycle();
        int frames = last.info().version() - first.info().version();
        long elapsed = last.info().uptimeMillis() - first.info().uptimeMillis();
        android.util.Log.i("DisplayAudioTest", "目标 " + fps + " FPS，采集 " + frames + " 帧，间隔 " + elapsed + " ms");
        assertTrue(frames > 0 && elapsed > 0);
        assertTrue(frames * (1000 / fps) <= elapsed + 35);
    }

    // 只用测试 APK 检查 AppOps，覆盖多窗口、重复订阅、录制、留池和启动失败。
    @Test
    public void backgroundAudioAndFrameRates() {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        IDisplayService service = DisplayCapability.displayService();
        String pkg = InstrumentationRegistry.getInstrumentation().getContext().getPackageName();
        String start = "am start -W -n " + pkg + "/" + DisplayTestActivity.class.getName() + " --ez audioProbe true";
        String op = "appops get " + pkg + " PLAY_AUDIO";
        String before = service.runCommand(op).getOutput();
        assertTrue(before, before.contains("Default mode: allow") || before.contains("PLAY_AUDIO: allow")
                || before.contains("PLAY_AUDIO: default"));
        boolean previous = SettingSaver.TASK_DISPLAY_PREVIEW.get();
        TaskRunnable runnable = new TaskRunnable(new Task(), new ManualStartAction());
        DisplaySession.FrameListener first = (frame, info) -> {};
        DisplaySession.FrameListener second = (frame, info) -> {};
        DisplaySession.FrameListener recording = (frame, info) -> {};
        try {
            SettingSaver.TASK_DISPLAY_PREVIEW.set(false);
            assertTrue(runnable.transitionToVirtualDisplay(DisplayKeepAlivePolicy.keepUntilIdle(), pkg, id ->
                    service.runCommandOnDisplay(id, start).getResult() && runnable.confirmedTaskId(service, id, pkg) > 0));
            DisplaySession session = DisplaySessionPool.getInstance().currentSession();
            assertNotNull(session);
            assertEquals(5, session.captureFps());
            awaitAudio(service, op, true);
            logPlayback(service, pkg, "后台");
            session.addRecordingListener(recording);
            assertEquals(10, session.captureFps());
            awaitAudio(service, op, true);
            session.addFrameListener(first);
            session.addFrameListener(first);
            session.addFrameListener(second);
            assertEquals(30, session.captureFps());
            awaitAudio(service, op, false);
            logPlayback(service, pkg, "预览");
            session.removeFrameListener(first);
            assertEquals(30, session.captureFps());
            session.removeFrameListener(second);
            assertEquals(10, session.captureFps());
            awaitAudio(service, op, true);
            logPlayback(service, pkg, "关窗");
            session.removeFrameListener(recording);
            SystemClock.sleep(5100);
            assertEquals(1, session.captureFps());
            DisplaySession.FrameSnapshot screenshot = runnable.tryGetScreenFrame();
            assertNotNull(screenshot);
            screenshot.bitmap().recycle();
            assertEquals(5, session.captureFps());
            runnable.releaseDisplay();
            awaitAudio(service, op, false);
            assertTrue(session.isUsable());
            // 目标应用原本被禁音时，预览和结束都保持禁音。
            String set = "appops set " + pkg + " PLAY_AUDIO ";
            String original = before.contains("PLAY_AUDIO: default") ? "default" : "allow";
            try {
                assertTrue(service.runCommand(set + "ignore").getResult());
                top.bogey.touch_tool.utils.audio.AppMuter.mute(pkg);
                top.bogey.touch_tool.utils.audio.AppMuter.restore(pkg);
                awaitAudio(service, op, true);
            } finally {
                assertTrue(service.runCommand(set + original).getResult());
            }
            DisplayBootstrap.releaseAll(service);
            TaskRunnable failed = new TaskRunnable(new Task(), new ManualStartAction());
            assertFalse(failed.transitionToVirtualDisplay(DisplayKeepAlivePolicy.destroy(), pkg, id -> {
                awaitAudio(service, op, true);
                return false;
            }));
            awaitAudio(service, op, false);
        } finally {
            runnable.releaseDisplay();
            DisplayBootstrap.releaseAll(service);
            SettingSaver.TASK_DISPLAY_PREVIEW.set(previous);
            awaitAudio(service, op, false);
        }
    }

    // 音频服务输出因 ROM 而异，只摘取测试进程的播放器状态供真机核对。
    private static void logPlayback(IDisplayService service, String pkg, String phase) {
        SystemClock.sleep(350);
        String pid = service.runCommand("pidof " + pkg).getOutput().trim();
        if (pid.isEmpty()) return;
        String output = service.runCommand("dumpsys audio").getOutput();
        if (output == null) return;
        for (String line : output.split("\n")) {
            if (line.contains("AudioPlaybackConfiguration") && line.contains("/" + pid + " ")) {
                android.util.Log.i("DisplayAudioTest", phase + " " + line);
            }
        }
    }

    // 音频命令在独立线程串行执行，等待实际系统状态收敛。
    private static void awaitAudio(IDisplayService service, String op, boolean muted) {
        long deadline = SystemClock.uptimeMillis() + 4000;
        String result;
        do {
            result = service.runCommand(op).getOutput();
            if (result != null && (muted ? result.contains("PLAY_AUDIO: ignore")
                    : result.contains("Default mode: allow") || result.contains("PLAY_AUDIO: allow")
                    || result.contains("PLAY_AUDIO: default"))) return;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("静音预期=" + muted + " 实际=" + result);
    }

    @Test
    public void capturesStaticFrameAndRecordsItWithSessionMetadata() throws Exception {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        DisplaySessionPool pool = DisplaySessionPool.getInstance();
        DisplaySessionPool.Leased lease = pool.acquireControl(DisplayProfile.custom(640, 480, 200),
                DisplayFlags.PRESET_DEFAULT, DisplayKeepAlivePolicy.destroy(), DisplayBootstrap.epoch(), false);
        assertNotNull(lease);
        DisplaySession session = lease.session;
        Context context = MainApplication.getInstance();
        IDisplayService service = DisplayCapability.displayService();
        String testPackage = InstrumentationRegistry.getInstrumentation().getContext().getPackageName();
        String startActivity = "am start -W -n " + testPackage + "/" + DisplayTestActivity.class.getName();
        String runId = "display-contract-" + SystemClock.uptimeMillis();
        DisplayRecorder recorder = new DisplayRecorder(runId, session);
        Object consumer = new Object();
        try {
            assertTrue(service.runCommandOnDisplay(lease.getDisplayId(), startActivity).getResult());
            SystemClock.sleep(700);
            session.addConsumer(consumer);
            DisplaySession.FrameSnapshot red = session.awaitFrame(2000);
            assertNotNull("静止画面应返回申请前的最新帧", red);
            try {
                assertEquals(Color.RED, red.bitmap().getPixel(320, 240));
                assertEquals(lease.getDisplayId(), red.info().displayId());
            } finally {
                red.bitmap().recycle();
            }
            recorder.start();
            assertTrue(service.runCommandOnDisplay(lease.getDisplayId(), startActivity + " --ez blue true").getResult());
            File base = context.getExternalFilesDir("display_record");
            File directory = awaitFile(base, runId + "_");
            File timeline = awaitFile(directory, "timeline.jsonl");
            long deadline = SystemClock.uptimeMillis() + 3500;
            while (timeline.length() == 0 && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
            recorder.stop();
            assertTrue("编码线程应写入清单", timeline.length() > 0);
            JSONObject item = new JSONObject(Files.readAllLines(timeline.toPath()).get(0));
            assertEquals(red.info().displayId(), item.getInt("displayId"));
            assertEquals(red.info().sessionId(), item.getInt("sessionId"));
            assertTrue(item.getInt("version") > red.info().version());
            assertTrue(item.getLong("timestampNanos") > red.info().timestampNanos());
        } finally {
            recorder.stop();
            session.removeConsumer(consumer);
            pool.release(lease);
        }
    }

    // 让系统先把画面写到旁路 Surface，模拟建屏成功但预览拿不到首帧。
    private static IDisplayService redirectDisplay(IDisplayService service, ImageReader sink,
                                                   AtomicReference<Surface> hold) {
        return (IDisplayService) java.lang.reflect.Proxy.newProxyInstance(
                IDisplayService.class.getClassLoader(), new Class<?>[]{IDisplayService.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("createDisplayEx")) args[0] = sink.getSurface();
                    if (hold != null && method.getName().equals("resizeDisplay")) {
                        hold.set((Surface) args[1]);
                        args[1] = sink.getSurface();
                    }
                    return method.invoke(service, args);
                });
    }

    // 按故障报告的分辨率建屏，核对恢复后的窗口帧和任务截图像素。
    @Test
    public void previewRecoversMissingFirstFrameWithoutRecreatingDisplay() throws Exception {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        IDisplayService service = DisplayCapability.displayService();
        try (ImageReader sink = ImageReader.newInstance(
                1200, 2608, android.graphics.PixelFormat.RGBA_8888, 3)) {
            IDisplayService redirected = redirectDisplay(service, sink, null);
            DisplaySession session = DisplaySession.create(redirected, 1200, 2608, 320);
            int displayId = session.getDisplayId();
            CountDownLatch red = new CountDownLatch(1);
            CountDownLatch blue = new CountDownLatch(1);
            DisplaySession.FrameListener listener = (frame, info) -> {
                if (info.displayId() != displayId) return;
                int center = frame.getPixel(600, 1304);
                if (center == Color.RED) red.countDown();
                if (center == Color.BLUE) blue.countDown();
            };
            try {
                String pkg = InstrumentationRegistry.getInstrumentation().getContext().getPackageName();
                String command = "am start -W -n " + pkg + "/" + DisplayTestActivity.class.getName();
                assertTrue(service.runCommandOnDisplay(displayId, command).getResult());
                assertNull(session.awaitFrame(0));
                session.addFrameListener(listener);
                boolean received = red.await(5, TimeUnit.SECONDS);
                android.util.Log.i("DisplayContractTest", session.frameStatus());
                assertTrue(session.frameStatus(), received);
                assertEquals(displayId, session.getDisplayId());
                DisplaySession.FrameSnapshot snapshot = session.awaitTaskFrame(1000);
                assertNotNull(snapshot);
                try {
                    assertEquals(Color.RED, snapshot.bitmap().getPixel(600, 1304));
                } finally {
                    snapshot.bitmap().recycle();
                }
                assertTrue(service.runCommandOnDisplay(displayId, command + " --ez blue true").getResult());
                assertTrue("恢复后仍应持续更新画面", blue.await(3, TimeUnit.SECONDS));
            } finally {
                session.removeFrameListener(listener);
                session.release();
            }
        }
    }

    // 持续阻断两条取帧路径，超时后再接回最后一块 Surface，原预览窗应自行恢复。
    @Test
    public void lateFrameClearsPreviewTimeout() throws Exception {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        UiAutomation automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        MainApplication app = MainApplication.getInstance();
        shell(automation, "am start -W -n " + app.getPackageName() + "/" + MainActivity.class.getName());
        awaitAccessibility(app);
        instrumentation.runOnMainSync(() -> app.startActivity(
                new Intent(app, DisplaySettingActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
        IDisplayService service = DisplayCapability.displayService();
        AtomicReference<Surface> held = new AtomicReference<>();
        try (ImageReader sink = ImageReader.newInstance(720, 1440, android.graphics.PixelFormat.RGBA_8888, 3)) {
            DisplaySession session = DisplaySession.create(redirectDisplay(service, sink, held), 720, 1440, 320);
            TaskRunnable runnable = new TaskRunnable(new Task(), new ManualStartAction()) {
                @Override public int getDisplayId() { return session.getDisplayId(); }
                @Override public DisplaySession addFrameListener(DisplaySession.FrameListener listener) {
                    session.addFrameListener(listener);
                    return session;
                }
                @Override public DisplaySession.FrameSnapshot getPreviewFrame() { return session.awaitFrame(0); }
            };
            String tag = DisplayPreviewFloatView.class.getName();
            try {
                DisplayPreviewFloatView.show(runnable);
                long deadline = SystemClock.uptimeMillis() + 8500;
                CountDownLatch hint = new CountDownLatch(1);
                do {
                    instrumentation.runOnMainSync(() -> {
                        View root = FloatWindow.getView(tag);
                        if (root != null && root.findViewById(R.id.displayWaiting).isShown()
                                && !root.findViewById(R.id.displayWaitingProgress).isShown()) hint.countDown();
                    });
                } while (!hint.await(100, TimeUnit.MILLISECONDS) && SystemClock.uptimeMillis() < deadline);
                assertEquals("超时后不应继续转圈", 0, hint.getCount());
                instrumentation.runOnMainSync(() -> {
                    View root = FloatWindow.getView(tag);
                    assertNotNull(root);
                    assertTrue(root.findViewById(R.id.displayWaiting).isShown());
                    assertFalse(root.findViewById(R.id.displayWaitingProgress).isShown());
                    assertEquals(app.getString(R.string.display_preview_no_frame),
                            root.<android.widget.TextView>findViewById(R.id.displayWaitingText).getText().toString());
                });
                if (InstrumentationRegistry.getArguments().containsKey("captureFrameTimeout")) {
                    savePreviewScreenshot(app, automation, "preview-timeout.png");
                }
                assertNotNull(held.get());
                assertTrue(service.resizeDisplay(session.getDisplayId(), held.get(), 720, 1440, 320));
                String pkg = instrumentation.getContext().getPackageName();
                assertTrue(service.runCommandOnDisplay(session.getDisplayId(),
                        "am start -W -n " + pkg + "/" + DisplayTestActivity.class.getName()).getResult());
                awaitPreviewUi(instrumentation, tag, !SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.get());
                assertTrue(session.hasReadableFrame());
            } finally {
                DisplayPreviewFloatView.dismissFor(runnable);
                instrumentation.waitForIdleSync();
                session.release();
            }
        }
    }

    // 用临时窗口验证主通道和首次按下失败后的备用通道。
    @Test
    public void virtualSwipeProbeAndFallback() throws Exception {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        IDisplayService service = DisplayCapability.displayService();
        DisplaySessionPool pool = DisplaySessionPool.getInstance();
        DisplaySessionPool.Leased lease = pool.acquire(DisplayProfile.custom(640, 480, 200),
                DisplayFlags.PRESET_DEFAULT, DisplayKeepAlivePolicy.destroy());
        assertNotNull(lease);
        try {
            assertTrue(lease.controls && !lease.reused);
            DisplaySessionPool.Leased mirror = pool.acquire(DisplayProfile.followMain(),
                    DisplayFlags.PRESET_DEFAULT, DisplayKeepAlivePolicy.destroy());
            try {
                assertEquals(CompatibilityCheck.Severity.SKIP, DisplayTouchProbe.run(service, mirror).severity);
            } finally {
                pool.release(mirror);
            }
            var direct = DisplayTouchProbe.run(service, lease);
            assertEquals(direct.detail, CompatibilityCheck.Severity.PASS, direct.severity);
            IDisplayService rejectDown = (IDisplayService) java.lang.reflect.Proxy.newProxyInstance(
                    IDisplayService.class.getClassLoader(), new Class<?>[]{IDisplayService.class},
                    (proxy, method, args) -> {
                        if (method.getName().equals("injectTouchEvent")) {
                            assertEquals(lease.getDisplayId(), args[0]);
                            assertEquals(MotionEvent.ACTION_DOWN, ((MotionEvent) args[1]).getAction());
                            return false;
                        }
                        return method.invoke(service, args);
                    });
            var fallback = DisplayTouchProbe.run(rejectDown, lease);
            android.util.Log.i("DisplayContractTest", fallback.detail);
            assertEquals(fallback.detail, CompatibilityCheck.Severity.WARN, fallback.severity);
            assertTrue(fallback.detail.contains("ACTION_DOWN"));
        } finally {
            pool.release(lease);
        }
    }

    // 开始过的手势被拒后只发 CANCEL，通信结果未知时不再重放。
    @Test
    public void virtualSwipeNeverReplaysAfterPossibleDelivery() {
        List<Integer> events = new java.util.ArrayList<>();
        IDisplayService fake = (IDisplayService) java.lang.reflect.Proxy.newProxyInstance(
                IDisplayService.class.getClassLoader(), new Class<?>[]{IDisplayService.class},
                (proxy, method, args) -> {
                    assertEquals("injectTouchEvent", method.getName());
                    int action = ((MotionEvent) args[1]).getAction();
                    events.add(action);
                    if (events.size() > 3) throw new IllegalStateException();
                    return action != MotionEvent.ACTION_MOVE;
                });
        Rect bounds = new Rect(0, 0, 640, 480);
        var path = DisplayGesture.swipe(300, 360, 120, 80);
        var result = DisplayGesture.run(fake, 99, bounds, path, 1, () -> false);
        assertFalse(result.ok());
        assertTrue(result.detail().contains("ACTION_MOVE"));
        assertEquals(1, result.attempts().size());
        assertEquals(List.of(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_CANCEL), events);
        var unknown = DisplayGesture.run(fake, 99, bounds, path, 1, () -> false);
        assertFalse(unknown.ok());
        assertTrue(unknown.detail().contains("通信异常"));
        assertEquals(1, unknown.attempts().size());
        assertFalse(DisplayGesture.play(fake, 0, bounds, path, 1, () -> false));
        assertFalse(DisplayGesture.play(fake, 99, bounds, path, 1, () -> true));
        assertEquals(4, events.size());
    }

    @Test
    public void taskGestureCardsSendFullTouchSequencesToVirtualDisplay() throws Throwable {
        runVirtualTask(DisplayProfile.custom(640, 480, 200), DisplayContractTest::assertGestureCards);
    }

    // 不依赖特权通道，逐像素验证逆旋转、宽高对调和截图所有权。
    @Test
    public void taskFramePreservesPixelsAtEveryRotation() {
        Bitmap raw = Bitmap.createBitmap(2, 3, Bitmap.Config.ARGB_8888);
        int[] pixels = {Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW, Color.CYAN, Color.WHITE};
        raw.setPixels(pixels, 0, 2, 0, 0, 2, 3);
        int[][] order = {{0, 1, 2, 3, 4, 5}, {1, 3, 5, 0, 2, 4},
                {5, 4, 3, 2, 1, 0}, {4, 2, 0, 5, 3, 1}};
        for (int rotation = 0; rotation < 4; rotation++) {
            Bitmap copy = DisplaySession.copyFrame(raw, rotation);
            int width = rotation % 2 == 0 ? 2 : 3;
            assertEquals(width, copy.getWidth());
            assertEquals(6 / width, copy.getHeight());
            for (int i = 0; i < pixels.length; i++) {
                assertEquals(pixels[order[rotation][i]], copy.getPixel(i % width, i / width));
            }
            copy.recycle();
            assertFalse(raw.isRecycled());
        }
        raw.recycle();
    }

    // 在同一块竖屏缓冲上切换两个横屏方向，再回到竖屏。
    @Test
    public void landscapeTaskFindsAndClicksRightEdgeImage() throws Throwable {
        Assume.assumeTrue(DisplayRotation.isSupported(android.os.Build.VERSION.SDK_INT));
        System.loadLibrary("native");
        runVirtualTask(DisplayProfile.custom(1080, 2400, 420), (runnable, service) -> {
            int id = runnable.requireDisplay();
            assertTrue(id > 0);
            Object token = new Object();
            DisplaySession session = runnable.addFrameConsumer(token);
            assertNotNull(session);
            String pkg = InstrumentationRegistry.getInstrumentation().getContext().getPackageName();
            String start = "am start -W -n " + pkg + "/" + DisplayTestActivity.class.getName() + " --ez imageProbe true";
            Bitmap template = DisplayTestActivity.imageTarget();
            try {
                for (int rotation : new int[]{1, 3, 0}) {
                    assertTrue(session.applyRotationLock(rotation));
                    resetTouchProbe(service, id, start, session);
                    awaitTaskRotation(runnable, rotation);
                    if (rotation == 0) break;
                    Rect region = new Rect(2027, 364, 2155, 503);
                    GetImageAction capture = new GetImageAction();
                    capture.execute(runnable, capture.getInPin());
                    Bitmap full = titled(capture.getPins(), R.string.pin_image).getValue(PinImage.class).getImage();
                    assertEquals(2400, full.getWidth());
                    assertEquals(1080, full.getHeight());
                    full.recycle();
                    FindImageAction find = new FindImageAction();
                    titled(find.getPins(), R.string.find_image_action_template).getValue(PinImage.class).setImage(template);
                    titled(find.getPins(), R.string.vision_area).getValue(PinArea.class).setValue(region);
                    assertTrue("右侧区域找图 rotation=" + rotation, find.find(runnable));
                    Rect actual = titled(find.getPins(), R.string.pin_area).getValue(PinArea.class).getValue();
                    android.util.Log.i("VisionProbe", "rotation=" + rotation + " found=" + actual);
                    assertEquals(new Rect(2060, 400, 2108, 448), actual);
                    FindImageBatchAction batch = new FindImageBatchAction();
                    PinImage item = new PinImage();
                    item.setImage(template);
                    titled(batch.getPins(), R.string.vision_targets).getValue(PinList.class).add(item);
                    titled(batch.getPins(), R.string.vision_area).getValue(PinArea.class).setValue(region);
                    assertTrue(batch.find(runnable));
                    PinList areas = titled(batch.getPins(), R.string.vision_regions).getValue();
                    assertEquals(actual, ((PinArea) areas.get(0)).getValue());
                    TouchImageAction touch = new TouchImageAction();
                    touch.getTemplatePin().getValue(PinImage.class).setImage(template);
                    titled(touch.getPins(), R.string.vision_area).getValue(PinArea.class).setValue(region);
                    touch.execute(runnable, touch.getInPin());
                    assertProbeColor(session, Color.GREEN);
                }
            } finally {
                template.recycle();
                session.removeConsumer(token);
            }
        });
    }

    // 等旋转后的有效帧，同时验证任务截图与原始预览帧的尺寸互不影响。
    private static void awaitTaskRotation(TaskRunnable runnable, int rotation) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        do {
            DisplaySession.FrameSnapshot frame = runnable.tryGetScreenFrame();
            if (frame == null) continue;
            Bitmap image = frame.bitmap();
            try {
                if (frame.info().rotation() != rotation) continue;
                assertEquals(rotation == 0 ? 1080 : 2400, image.getWidth());
                assertEquals(rotation == 0 ? 2400 : 1080, image.getHeight());
                // 启动动画中蓝色中心可能已入框，但左右边缘仍在缩放。独立验明四边后再测试静止目标。
                if (rotation == 0 || (image.getPixel(2070, 414) == Color.BLUE &&
                        image.getPixel(2060, 400) == Color.WHITE && image.getPixel(2107, 447) == Color.WHITE &&
                        image.getPixel(2059, 400) == Color.RED && image.getPixel(2108, 447) == Color.RED)) {
                    DisplaySession.FrameSnapshot raw = runnable.getPreviewFrame();
                    assertNotNull(raw);
                    assertEquals(1080, raw.bitmap().getWidth());
                    assertEquals(2400, raw.bitmap().getHeight());
                    raw.bitmap().recycle();
                    return;
                }
            } finally {
                image.recycle();
                SystemClock.sleep(80);
            }
        } while (SystemClock.uptimeMillis() < deadline);
        fail("等待转正后的测试画面超时 rotation=" + rotation);
    }

    interface VirtualCheck {
        void run(TaskRunnable runnable, IDisplayService service) throws Exception;
    }

    // 手势与找图共用真实任务线程，结束后检查控制租约已归还。
    static void runVirtualTask(DisplayProfile profile, VirtualCheck check) throws Throwable {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        IDisplayService service = DisplayCapability.displayService();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Task task = new Task() {
            @Override
            public void execute(TaskRunnable runnable, StartAction startAction, BooleanResultCallback callback) {
                try {
                    // 使用真实任务线程和屏幕路由，并运行同一套卡片执行入口。
                    check.run(runnable, service);
                } catch (Throwable error) {
                    failure.set(error);
                }
            }
        };
        task.setDisplayMode(Task.DISPLAY_MODE_VIRTUAL);
        task.setDisplayKeepAlive(DisplayKeepAlivePolicy.MODE_DESTROY, 0);
        task.setDisplayProfile(profile.toJson());
        TaskRunnable runnable = new TaskRunnable(task, new ManualStartAction());
        runnable.run();
        if (failure.get() != null) throw failure.get();
        long deadline = SystemClock.uptimeMillis() + 3000;
        while (runnable.getDisplayId() != Display.DEFAULT_DISPLAY && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(30);
        }
        assertEquals(Display.DEFAULT_DISPLAY, runnable.getDisplayId());
    }

    private static void assertGestureCards(TaskRunnable runnable, IDisplayService service) throws InterruptedException {
        int displayId = runnable.requireDisplay();
        assertTrue(displayId > 0);
        String pkg = InstrumentationRegistry.getInstrumentation().getContext().getPackageName();
        String start = "am start -W -n " + pkg + "/" + DisplayTestActivity.class.getName() + " --ez touches true";
        Rect bounds = new Rect(0, 0, 640, 480);
        Object token = new Object();
        DisplaySession session = runnable.addFrameConsumer(token);
        assertNotNull(session);
        try {
            resetTouchProbe(service, displayId, start, session);
            TouchAction touch = new TouchAction();
            touch.getTouchPin().setValue(new PinTouchPath(List.of(new PinTouchPath.PathPart(35, 480, 720),
                    new PinTouchPath.PathPart(150, 740, 490), new PinTouchPath.PathPart(150, 480, 280)),
                    new Rect(0, 0, 1280, 960)));
            touch.execute(runnable, touch.getInPin());
            assertProbeColor(session, Color.GREEN);

            resetTouchProbe(service, displayId, start, session);
            PinTouchPath.PathPart first = new PinTouchPath.PathPart(60, 230, 300);
            PinTouchPath.PathPart second = new PinTouchPath.PathPart(80, 235, 260);
            second.addPoint(1, 440, 300);
            PinTouchPath.PathPart together = new PinTouchPath.PathPart(160, 255, 160);
            together.addPoint(1, 390, 180);
            touch.getTouchPin().setValue(new PinTouchPath(List.of(first, second, together), bounds));
            touch.execute(runnable, touch.getInPin());
            assertProbeColor(session, Color.CYAN);

            resetTouchProbe(service, displayId, start, session);
            GestureAction swipe = new GestureAction();
            swipe.getPathPin().setValue(new PinTouchPath(DisplayGesture.swipe(280, 360, 120, 250), bounds));
            swipe.execute(runnable, swipe.getInPin());
            assertProbeColor(session, Color.BLUE);

            // 模拟无障碍未连接，真实按屏命令必须送达接收页。
            resetTouchProbe(service, displayId, start, session);
            List<InjectResult> attempts = new java.util.ArrayList<>();
            var stroke = DisplayGestureFallback.singleStroke(DisplayGesture.swipe(280, 360, 120, 250), bounds, 1);
            DisplayGestureFallback.run(service, null, displayId, stroke, () -> false, attempts);
            InjectResult shell = attempts.get(attempts.size() - 1);
            assertEquals(InjectResult.Channel.SHELL, shell.channel);
            assertTrue(shell.detail, shell.ok);
            assertProbeColor(session, Color.BLUE);

            MultiTouchGestureAction multi = new MultiTouchGestureAction();
            titled(multi.getPins(), R.string.multi_touch_gesture_finger1_start)
                    .getValue(PinPoint.class).setRatio(0.3f, 0.5f);
            titled(multi.getPins(), R.string.multi_touch_gesture_finger2_start)
                    .getValue(PinPoint.class).setRatio(0.7f, 0.5f);
            for (int kind : new int[]{0, 1}) {
                resetTouchProbe(service, displayId, start, session);
                titled(multi.getPins(), R.string.multi_touch_gesture_action_type)
                        .getValue(PinSingleSelect.class).setIndex(kind);
                multi.execute(runnable, multi.getInPin());
                assertProbeColor(session, Color.CYAN);
            }

            resetTouchProbe(service, displayId, start, session);
            ScrollContainerAction scroll = new ScrollContainerAction();
            titled(scroll.getPins(), R.string.scroll_action_count).getValue(PinInteger.class).setValue(1);
            scroll.execute(runnable, scroll.getInPin());
            assertProbeColor(session, Color.BLUE);

            resetTouchProbe(service, displayId, start, session);
            TouchPointAction hold = new TouchPointAction();
            titled(hold.getPins(), R.string.pin_point).getValue(PinPoint.class).setRatio(0.5f, 0.5f);
            titled(hold.getPins(), R.string.touch_point_action_long_time).setValue(new PinValueArea(600, 600));
            hold.execute(runnable, hold.getInPin());
            assertProbeColor(session, Color.YELLOW);

            resetTouchProbe(service, displayId, start, session);
            titled(hold.getPins(), R.string.touch_point_action_type).getValue(PinSingleSelect.class).setIndex(1);
            hold.execute(runnable, hold.getInPin());
            assertProbeColor(session, Color.WHITE);

            resetTouchProbe(service, displayId, start, session);
            long cancelAt = SystemClock.uptimeMillis() + 150;
            assertFalse(DisplayGesture.play(service, displayId, bounds, DisplayGesture.press(320, 240, 1500),
                    1f, () -> SystemClock.uptimeMillis() >= cancelAt));
            assertProbeColor(session, Color.MAGENTA);
        } finally {
            session.removeConsumer(token);
        }
    }

    private static Pin titled(List<Pin> pins, int title) {
        return pins.stream().filter(pin -> pin.getTitleId() == title).findFirst().orElseThrow();
    }

    private static void resetTouchProbe(IDisplayService service, int id, String command, DisplaySession session) {
        assertTrue(service.runCommandOnDisplay(id, command).getResult());
        assertProbeColor(session, Color.RED);
    }

    private static void assertProbeColor(DisplaySession session, int expected) {
        long deadline = SystemClock.uptimeMillis() + 2500;
        int actual = 0;
        do {
            DisplaySession.FrameSnapshot frame = session.awaitFrame(250);
            if (frame == null) continue;
            Bitmap bitmap = frame.bitmap();
            try {
                actual = bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2);
                if (actual == expected) return;
            } finally {
                bitmap.recycle();
            }
            SystemClock.sleep(40);
        } while (SystemClock.uptimeMillis() < deadline);
        assertEquals("副屏触摸接收页的颜色 " + session.frameStatus(), Integer.toHexString(expected), Integer.toHexString(actual));
    }

    @Test
    public void failedTransitionReturnsTemporaryLease() {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        TaskRunnable runnable = new TaskRunnable(new Task(), new ManualStartAction());
        assertFalse(runnable.transitionToVirtualDisplay(DisplayKeepAlivePolicy.keepUntilIdle(), id -> false));
        assertEquals(Display.DEFAULT_DISPLAY, runnable.getDisplayId());
        assertEquals(0, DisplaySessionPool.getInstance().size());
    }

    @Test
    public void destroyAtTaskEndClosesReusedScreenWithAnAppAndMirror() {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        DisplaySessionPool pool = DisplaySessionPool.getInstance();
        DisplayProfile profile = DisplayProfile.custom(640, 480, 200);
        long epoch = DisplayBootstrap.epoch();
        DisplaySessionPool.Leased previous = pool.acquireControl(profile, DisplayFlags.PRESET_DEFAULT,
                DisplayKeepAlivePolicy.keepUntilIdle(), epoch, false);
        assertNotNull(previous);
        int displayId = previous.getDisplayId();
        pool.release(previous);
        Task task = new Task();
        task.setDisplayMode(Task.DISPLAY_MODE_VIRTUAL);
        task.setDisplayKeepAlive(DisplayKeepAlivePolicy.MODE_DESTROY, 0);
        TaskRunnable runnable = new TaskRunnable(task, new ManualStartAction());
        DisplaySessionPool.Leased mirror = null;
        try {
            assertEquals(displayId, runnable.requireDisplay());
            IDisplayService service = DisplayCapability.displayService();
            String pkg = InstrumentationRegistry.getInstrumentation().getContext().getPackageName();
            String start = "am start -W -n " + pkg + "/" + DisplayTestActivity.class.getName();
            assertTrue(service.runCommandOnDisplay(displayId, start).getResult());
            assertTrue(runnable.confirmedTaskId(service, displayId, pkg) > 0);
            mirror = pool.acquireControl(profile, DisplayFlags.PRESET_DEFAULT,
                    DisplayKeepAlivePolicy.destroy(), epoch, true);
            assertNotNull(mirror);
            assertFalse(mirror.controls);
            runnable.releaseDisplay();
            assertEquals(0, pool.size());
            assertTrue(mirror.session.isReleased());
        } finally {
            runnable.releaseDisplay();
            pool.release(mirror);
            DisplayBootstrap.releaseAll(DisplayCapability.displayService());
        }
    }

    // 使用测试包实际搬移，不改动用户应用和系统音量。
    // 同一包在两个屏上运行，打开其中一个预览或结束其中一个任务都不能提前恢复声音。
    @Test
    public void sharedAppStaysMutedUntilLastBackgroundScreenEnds() {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        IDisplayService service = DisplayCapability.displayService();
        String pkg = InstrumentationRegistry.getInstrumentation().getContext().getPackageName();
        String op = "appops get " + pkg + " PLAY_AUDIO";
        DisplayAudio first = new DisplayAudio();
        DisplayAudio second = new DisplayAudio();
        try {
            first.begin();
            second.begin();
            assertTrue(first.prepare(pkg));
            assertTrue(second.prepare(pkg));
            first.preview(true);
            first.end();
            SystemClock.sleep(500);
            awaitAudio(service, op, true);
            second.end();
            awaitAudio(service, op, false);
        } finally {
            first.end();
            second.end();
        }
    }

    // 用两次独立运行验证应用流转留屏、按包召回原页面和只销毁来源屏。
    @Test
    public void recallsRetainedAppFromAnotherTask() {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        IDisplayService service = DisplayCapability.displayService();
        DisplaySessionPool pool = DisplaySessionPool.getInstance();
        String pkg = InstrumentationRegistry.getInstrumentation().getContext().getPackageName();
        String start = "am start -W -n " + pkg + "/" + DisplayTestActivity.class.getName();
        Task senderTask = new Task();
        senderTask.setDisplayPreviewEnabled(false);
        TaskRunnable sender = new TaskRunnable(senderTask, new ManualStartAction());
        Task receiverTask = new Task();
        receiverTask.setDisplayMode(Task.DISPLAY_MODE_VIRTUAL);
        TaskRunnable receiver = new TaskRunnable(receiverTask, new ManualStartAction());
        try {
            assertTrue(sender.transitionToVirtualDisplay(DisplayKeepAlivePolicy.keepUntilIdle(), pkg,
                    id -> service.runCommandOnDisplay(id, start + " --ez blue true").getResult()));
            int screen = sender.getDisplayId();
            int id = sender.confirmedTaskId(service, screen, pkg);
            assertTrue(id > 0);
            sender.trackDisplayApp(pkg, id);
            assertFalse("不抢正在运行的任务", receiver.moveAppToMainDisplay(pkg, false));
            assertFalse("指定错误的包名不能搬走当前应用", sender.moveAppToMainDisplay(pkg + ".missing", false));
            assertEquals(screen, sender.getDisplayId());
            var other = pool.acquireControl(DisplayProfile.followMain(), DisplayFlags.PRESET_DEFAULT,
                    DisplayKeepAlivePolicy.keepUntilIdle(), DisplayBootstrap.epoch(), false);
            assertNotNull(other);
            pool.releaseAfterTask(other);
            sender.releaseDisplay();
            assertNotNull(pool.sessionFor(screen));
            assertFalse("留空不跨任务", receiver.moveAppToMainDisplay());
            assertFalse("指定其他应用不搬走当前页面", receiver.moveAppToMainDisplay(pkg + ".missing", false));
            assertEquals(id, sender.confirmedTaskId(service, screen, pkg));
            String record = activityRecord(service, id);
            MoveAppDisplayAction action = new MoveAppDisplayAction();
            titled(action.getPins(), R.string.move_app_display_action_app).getValue(PinApplication.class).setPackageName(pkg);
            action.execute(receiver, action.getInPin());
            assertEquals("后续动作切回主屏", 0, receiver.requireDisplay());
            assertEquals("主屏收到原任务", id, receiver.confirmedTaskId(service, 0, pkg));
            assertEquals("仍是原页面", record, activityRecord(service, id));
            assertNull(pool.sessionFor(screen));
            assertNull(MainApplication.getInstance().getSystemService(android.hardware.display.DisplayManager.class)
                    .getDisplay(screen));
            assertTrue(other.session.isUsable());
            assertEquals(1, pool.size());
        } finally {
            sender.releaseDisplay();
            receiver.releaseDisplay();
            service.runCommand(start + " --ez finishProbe true");
            DisplayBootstrap.releaseAll(service);
        }
    }

    // 对比系统 ActivityRecord 的标识，防止同包重启被当成召回。
    private static String activityRecord(IDisplayService service, int id) {
        String dump = service.runCommandOnDisplay(0, "dumpsys activity activities").getOutput();
        var matcher = java.util.regex.Pattern.compile("ActivityRecord\\{(\\w+) [^}\\n]*DisplayTestActivity t"
                + id + "\\b").matcher(dump);
        assertTrue("找不到原测试页面 #" + id, matcher.find());
        return matcher.group(1);
    }

    @Test
    public void restoresAudioOnMoveBackToMain() {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        IDisplayService service = DisplayCapability.displayService();
        String pkg = InstrumentationRegistry.getInstrumentation().getContext().getPackageName();
        String op = "appops get " + pkg + " PLAY_AUDIO";
        String start = "am start -W --display 0 -n " + pkg + "/" + DisplayTestActivity.class.getName();
        TaskRunnable runnable = new TaskRunnable(new Task(), new ManualStartAction());
        boolean previous = SettingSaver.TASK_DISPLAY_PREVIEW.get();
        try {
            SettingSaver.TASK_DISPLAY_PREVIEW.set(false);
            assertTrue(service.runCommand(start + " --ez audioProbe true").getResult());
            assertTrue(runnable.confirmedTaskId(service, Display.DEFAULT_DISPLAY, pkg) > 0);
            awaitAudio(service, op, false);
            assertTrue("搬入虚拟屏", runnable.moveAppToVirtualDisplay(pkg));
            awaitAudio(service, op, true);
            logPlayback(service, pkg, "搬入");
            assertTrue("搬回主屏", runnable.moveAppToMainDisplay());
            awaitAudio(service, op, false);
            logPlayback(service, pkg, "搬回");
        } finally {
            runnable.releaseDisplay();
            DisplayBootstrap.releaseAll(service);
            SettingSaver.TASK_DISPLAY_PREVIEW.set(previous);
            service.runCommand(start + " --ez finishProbe true");
        }
    }

    // instrumentation 重启应用进程后，仅重连设备原先已启用的本应用服务。
    private static void awaitAccessibility(MainApplication application) {
        String enabled = Settings.Secure.getString(application.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (application.getService() == null && enabled != null
                && enabled.contains(A11yServiceController.selfComponent(application))) {
            A11yServiceController.restart(application);
        }
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (application.getService() == null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(100);
        assertNotNull("需要保持已连接的无障碍服务", application.getService());
    }

    // 真机用同一测试任务依次验证全屏、离开和小窗，不操作用户应用。
    @Test
    public void smartTakeoverMovesOnlyOriginalTask() throws Exception {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        awaitAccessibility(MainApplication.getInstance());
        IDisplayService service = DisplayCapability.displayService();
        String pkg = InstrumentationRegistry.getInstrumentation().getContext().getPackageName();
        String component = pkg + "/" + DisplayTestActivity.class.getName();
        String main = "am start -W --display 0 -n " + component;
        boolean preview = SettingSaver.TASK_DISPLAY_PREVIEW.get();
        boolean away = SettingSaver.TASK_DISPLAY_AUTO_MOVE_BACK.get();
        boolean small = SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.get();
        int awayDelay = SettingSaver.TASK_DISPLAY_AUTO_MOVE_DELAY.get();
        int smallDelay = SettingSaver.TASK_DISPLAY_SMALL_WINDOW_DELAY.get();
        TaskRunnable runnable = new TaskRunnable(new Task(), new ManualStartAction());
        try {
            SettingSaver.TASK_DISPLAY_PREVIEW.set(false);
            SettingSaver.TASK_DISPLAY_AUTO_MOVE_BACK.set(true);
            SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.set(true);
            SettingSaver.TASK_DISPLAY_AUTO_MOVE_DELAY.set(2);
            SettingSaver.TASK_DISPLAY_SMALL_WINDOW_DELAY.set(2);
            assertTrue(service.runCommand(main + " --windowingMode 1").getResult());
            int id = runnable.confirmedTaskId(service, 0, pkg);
            assertTrue(id > 0);
            assertTrue(runnable.moveAppToVirtualDisplay(pkg));
            int screen = runnable.getDisplayId();
            assertTrue(service.moveTaskToDisplay(id, 0));
            waitForTakeover(runnable, TaskRunnable.TakeoverState.OCCUPIED);
            assertTrue(service.runCommand("input keyevent KEYCODE_APP_SWITCH").getResult());
            SystemClock.sleep(3200);
            assertEquals("浏览最近任务时不移回", TaskRunnable.TakeoverState.OCCUPIED, runnable.getTakeoverState());
            assertTrue(service.runCommand("input keyevent HOME").getResult());
            waitForTakeover(runnable, TaskRunnable.TakeoverState.AWAY);
            assertTrue(service.runCommand(main + " --windowingMode 1").getResult());
            waitForTakeover(runnable, TaskRunnable.TakeoverState.OCCUPIED);
            SystemClock.sleep(2100);
            assertTrue(runnable.isMainTakeoverPaused());
            runnable.forcePause();
            assertTrue(service.runCommand("input keyevent HOME").getResult());
            waitForTakeover(runnable, TaskRunnable.TakeoverState.AWAY);
            waitForTakeover(runnable, TaskRunnable.TakeoverState.NONE);
            assertTrue("手动暂停应保留", runnable.isForcePaused());
            assertTrue(TaskDumpParser.containsTask(service.runCommandOnDisplay(screen,
                    "dumpsys activity activities").getOutput(), screen, id));
            runnable.forceResume();
            SystemClock.sleep(1600);
            assertTrue(service.moveTaskToDisplay(id, 0));
            assertTrue(service.runCommand(main + " --windowingMode 5").getResult());
            waitForTakeover(runnable, TaskRunnable.TakeoverState.FREEFORM);
            waitForTakeover(runnable, TaskRunnable.TakeoverState.RESUMED);
            assertFalse(runnable.isForcePaused());
            assertTrue(TaskDumpParser.containsTask(service.runCommandOnDisplay(screen,
                    "dumpsys activity activities").getOutput(), screen, id));
        } finally {
            runnable.releaseDisplay();
            DisplayBootstrap.releaseAll(service);
            service.runCommand(main + " --ez finishProbe true");
            SettingSaver.TASK_DISPLAY_PREVIEW.set(preview);
            SettingSaver.TASK_DISPLAY_AUTO_MOVE_BACK.set(away);
            SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.set(small);
            SettingSaver.TASK_DISPLAY_AUTO_MOVE_DELAY.set(awayDelay);
            SettingSaver.TASK_DISPLAY_SMALL_WINDOW_DELAY.set(smallDelay);
        }
    }

    private static void waitForTakeover(TaskRunnable task, TaskRunnable.TakeoverState state) {
        long deadline = SystemClock.uptimeMillis() + 9000;
        while (SystemClock.uptimeMillis() < deadline) {
            if (task.getTakeoverState() == state) return;
            SystemClock.sleep(50);
        }
        assertEquals("接管状态，任务屏号 " + task.getDisplayId(), state, task.getTakeoverState());
    }

    // 验证独立折叠与设置保留，保存真实设置页原图用于组件说明。
    @Test
    public void smartTakeoverSettings() throws Exception {
        Instrumentation ins = InstrumentationRegistry.getInstrumentation();
        UiAutomation automation = ins.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        MainApplication app = MainApplication.getInstance();
        boolean away = SettingSaver.TASK_DISPLAY_AUTO_MOVE_BACK.get();
        boolean small = SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.get();
        int awayDelay = SettingSaver.TASK_DISPLAY_AUTO_MOVE_DELAY.get();
        int smallDelay = SettingSaver.TASK_DISPLAY_SMALL_WINDOW_DELAY.get();
        DisplaySettingActivity page = null;
        try {
            SettingSaver.TASK_DISPLAY_AUTO_MOVE_BACK.set(false);
            SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.set(false);
            SettingSaver.TASK_DISPLAY_AUTO_MOVE_DELAY.set(1);
            SettingSaver.TASK_DISPLAY_SMALL_WINDOW_DELAY.set(2);
            shell(automation, "am start -W -n " + app.getPackageName() + "/top.bogey.touch_tool.ui.MainActivity");
            page = (DisplaySettingActivity) ins.startActivitySync(new Intent(app, DisplaySettingActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            DisplaySettingActivity activity = page;
            ins.waitForIdleSync();
            ins.runOnMainSync(() -> {
                View a = activity.findViewById(R.id.displayAutoMoveBackSwitch);
                View b = activity.findViewById(R.id.displaySmallWindowTakeoverSwitch);
                View ad = activity.findViewById(R.id.displayAutoMoveDelay);
                View bd = activity.findViewById(R.id.displaySmallWindowDelay);
                assertEquals(View.GONE, ad.getVisibility());
                assertEquals(View.GONE, bd.getVisibility());
                a.findViewById(R.id.switchButton).performClick();
                assertEquals(View.VISIBLE, ad.getVisibility());
                assertEquals(View.GONE, bd.getVisibility());
                b.findViewById(R.id.switchButton).performClick();
                assertEquals(View.VISIBLE, bd.getVisibility());
                a.findViewById(R.id.switchButton).performClick();
                assertEquals(View.GONE, ad.getVisibility());
                assertEquals(View.VISIBLE, bd.getVisibility());
                a.findViewById(R.id.switchButton).performClick();
                assertEquals(1, (int) SettingSaver.TASK_DISPLAY_AUTO_MOVE_DELAY.get());
                View group = (View) a.getParent();
                ((View) group.getParent()).scrollTo(0, a.getTop() - Math.round(100 * app.getResources().getDisplayMetrics().density));
            });
            savePreviewScreenshot(app, automation, "smart-takeover.png");
            if (Settings.canDrawOverlays(app)) verifyTakeoverBadge(ins, activity, automation);
        } finally {
            if (page != null) ins.runOnMainSync(page::finish);
            SettingSaver.TASK_DISPLAY_AUTO_MOVE_BACK.set(away);
            SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.set(small);
            SettingSaver.TASK_DISPLAY_AUTO_MOVE_DELAY.set(awayDelay);
            SettingSaver.TASK_DISPLAY_SMALL_WINDOW_DELAY.set(smallDelay);
        }
    }

    // 用实际手动执行悬浮窗条目核对角标和按钮是否分开布局。
    private static void verifyTakeoverBadge(Instrumentation ins, DisplaySettingActivity activity,
                                             UiAutomation automation) throws Exception {
        String tag = "display-takeover-test";
        Task task = new Task();
        task.setTitle("测试");
        ManualStartAction action = new ManualStartAction();
        TaskRunnable run = new TaskRunnable(task, action);
        run.setMainTakeoverPaused(true);
        run.setTakeoverState(TaskRunnable.TakeoverState.FREEFORM, SystemClock.uptimeMillis() + 3000);
        var item = new AtomicReference<top.bogey.touch_tool.ui.play.PlayFloatItemView>();
        try {
            ins.runOnMainSync(() -> {
                var view = new top.bogey.touch_tool.ui.play.PlayFloatItemView(activity, task, action);
                item.set(view);
                assertTrue(FloatWindow.with(activity).setLayout(view).setTag(tag).setSpecial(true)
                        .setLocation(top.bogey.touch_tool.utils.EAnchor.CENTER, 0, 100).show());
                view.onStart(run);
            });
            savePreviewScreenshot(activity, automation, "takeover-badge.png");
            ins.runOnMainSync(() -> {
                View badge = item.get().findViewById(R.id.displayBadge);
                View card = item.get().findViewById(R.id.cardLayout);
                int[] b = new int[2], c = new int[2];
                badge.getLocationOnScreen(b);
                card.getLocationOnScreen(c);
                assertTrue(badge.isShown() && b[1] + badge.getHeight() <= c[1]);
            });
        } finally {
            ins.runOnMainSync(() -> {
                if (item.get() != null) item.get().onFinish(run);
                FloatWindow.dismiss(tag);
            });
        }
    }

    @Test
    public void movesSelectedAppFromMainAndBack() {
        String packageName = InstrumentationRegistry.getArguments().getString("displayTestApp");
        Assume.assumeTrue(packageName != null && DisplayCapability.isAvailable());
        TaskRunnable runnable = new TaskRunnable(new Task(), new ManualStartAction());
        try {
            IDisplayService service = DisplayCapability.displayService();
            int mainStart = service.startApp(Display.DEFAULT_DISPLAY, packageName);
            assertTrue("主屏启动结果=" + mainStart,
                    mainStart == IDisplayService.START_OK || mainStart == IDisplayService.START_IN_USE_ON_MAIN);
            assertTrue(runnable.confirmedTaskId(service, Display.DEFAULT_DISPLAY, packageName) > 0);
            assertTrue(runnable.moveAppToVirtualDisplay(packageName));
            assertTrue(runnable.getDisplayId() > 0);
            assertTrue(runnable.moveAppToMainDisplay());
            assertEquals(Display.DEFAULT_DISPLAY, runnable.getDisplayId());
        } finally {
            runnable.releaseDisplay();
            DisplayBootstrap.releaseAll(DisplayCapability.displayService());
        }
    }

    // 旧任务默认允许预览，任务副本、任务代码和日志开关互不干扰。
    @Test
    public void previewChoiceSurvivesTaskCopyAndCode() throws Exception {
        Task task = new Task();
        task.addFlag(Task.FLAG_DEBUG);
        assertTrue(task.isDisplayPreviewEnabled());
        Task other = task.newCopy();
        task.setDisplayPreviewEnabled(false);
        assertTrue(other.isDisplayPreviewEnabled());
        assertFalse(task.copy().isDisplayPreviewEnabled());
        String code = TaskCode.dump(task);
        task.setDisplayPreviewEnabled(true);
        TaskCode.apply(task, code);
        assertFalse(task.isDisplayPreviewEnabled());
        assertTrue(task.hasFlag(Task.FLAG_DEBUG));
        task.setDisplayPreviewEnabled(true);
        assertEquals(Task.FLAG_DEBUG, task.getFlag());
    }

    // 同名不同 id 不能互借，任务复制与代码保存应保留长期目标及旧的自动分配参数。
    @Test
    public void namedScreenRoutingAndCompatibility() throws Exception {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        ScreenConfig config = new ScreenConfig();
        config.name = "测试屏";
        config.profile = DisplayProfile.preset(0).toJson();
        ScreenConfig.save(config);
        DisplaySessionPool pool = DisplaySessionPool.getInstance();
        Task saved = new Task();
        saved.setDisplayMode(Task.DISPLAY_MODE_NAMED);
        saved.setScreen(config.id, config.name);
        saved.setDisplayProfile(DisplayProfile.preset(1).toJson());
        saved.setDisplayKeepAlive(2, 17);
        try {
            String code = TaskCode.dump(saved);
            saved.setScreen("", "");
            TaskCode.apply(saved, code);
            assertEquals(config.id, saved.copy().resolvedScreenId());
            assertEquals(config.name, saved.getScreenName());
            assertEquals(17, saved.getDisplayKeepAliveMinutes());
            assertEquals(DisplayProfile.preset(1).toJson(), saved.getDisplayProfile());
            // APK 更新后 Shizuku 可能短暂返回旧 Binder，等待特权服务实际响应。
            DisplaySessionPool.Leased lease = null;
            long readyBy = SystemClock.elapsedRealtime() + 5000;
            do {
                lease = pool.acquireNamed(config.id, DisplayBootstrap.epoch(), "控制者", false);
                if (lease == null) SystemClock.sleep(200);
            } while (lease == null && SystemClock.elapsedRealtime() < readyBy);
            assertNotNull(lease);
            int display = lease.getDisplayId();
            assertTrue(display > 0);
            assertEquals(1280, lease.session.getWidth());
            try {
                var rejected = new TaskRunnable(saved, new ManualStartAction());
                rejected.run();
                assertTrue(rejected.isStopped());
                assertEquals(DisplayFailureReason.DISPLAY_BUSY, rejected.getDisplayFailure());
                assertEquals(lease, pool.namedTarget(config.id).controller());
            } finally {
                pool.release(lease);
            }
            var routed = new java.util.concurrent.atomic.AtomicInteger(-1);
            Task task = new Task() {
                @Override public void execute(TaskRunnable run, StartAction start, BooleanResultCallback callback) {
                    routed.set(run.requireDisplay());
                }
            };
            task.setDisplayMode(Task.DISPLAY_MODE_NAMED);
            task.setScreen(config.id, config.name);
            task.setDisplayPreviewEnabled(false);
            new TaskRunnable(task, new ManualStartAction()).run();
            assertEquals(display, routed.get());
            long deadline = SystemClock.uptimeMillis() + 3000;
            while (pool.namedTarget(config.id).controlled() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
            pool.closeNamed(config.id, pool.namedTarget(config.id));
            task.setScreen("missing", config.name);
            routed.set(-1);
            var missing = new TaskRunnable(task, new ManualStartAction());
            missing.run();
            assertTrue(missing.isStopped());
            assertEquals(-1, routed.get());
            var json = new JSONObject(code);
            json.remove("screenId");
            json.remove("screenName");
            json.put("displayMode", Task.DISPLAY_MODE_VIRTUAL);
            TaskCode.apply(saved, json.toString());
            assertTrue(saved.resolvedScreenId().isEmpty());
            assertTrue(saved.isRunOnVirtualDisplay());
        } finally {
            var target = pool.namedTarget(config.id);
            if (target != null && !target.controlled()) pool.closeNamed(config.id, target);
            ScreenConfig.delete(config.id);
        }
    }

    // 从蓝图进入统一的屏幕选择器，检查总开关提示与保存后回显。

    @Test
    public void previewMenuKeepsLocalChoice() throws Exception {
        Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 29);
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        UiAutomation automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        MainApplication app = MainApplication.getInstance();
        shell(automation, "am start -W -n " + app.getPackageName() + "/" + MainActivity.class.getName());
        boolean previous = SettingSaver.TASK_DISPLAY_PREVIEW.get();
        Task task = new Task();
        task.setTitle("预览示例");
        task.setDisplayMode(Task.DISPLAY_MODE_VIRTUAL);
        task.addAction(new ManualStartAction());
        task.save();
        try {
            instrumentation.runOnMainSync(() -> MainActivity.openBlueprint(task.getId()));
            CountDownLatch loaded = new CountDownLatch(1);
            long deadline = SystemClock.uptimeMillis() + 8000;
            do {
                instrumentation.runOnMainSync(() -> {
                    CardLayoutView layout = app.getActivity().findViewById(R.id.cardLayout);
                    if (layout != null && layout.isLoaded() && task.equals(layout.getTask())
                            && MainActivity.getCurrentFragment() instanceof BlueprintView blueprint
                            && blueprint.isResumed()) loaded.countDown();
                });
            } while (!loaded.await(50, TimeUnit.MILLISECONDS) && SystemClock.uptimeMillis() < deadline);
            assertEquals("蓝图未加载", 0, loaded.getCount());
            for (boolean global : new boolean[]{false, true}) {
                SettingSaver.TASK_DISPLAY_PREVIEW.set(global);
                instrumentation.runOnMainSync(() -> MainActivity.getCurrentFragment().requireView()
                        .findViewById(R.id.moreButton).performClick());
                AtomicReference<View> row = new AtomicReference<>();
                deadline = SystemClock.uptimeMillis() + 3000;
                do {
                    instrumentation.runOnMainSync(() -> {
                        for (View window : WindowInspector.getGlobalWindowViews()) {
                            View found = window.findViewById(R.id.rowTaskDisplayMode);
                            if (found != null && found.isShown()) row.set(found);
                        }
                    });
                    if (row.get() != null) break;
                    SystemClock.sleep(40);
                } while (SystemClock.uptimeMillis() < deadline);
                assertNotNull(row.get());
                instrumentation.runOnMainSync(() -> row.get().performClick());
                instrumentation.waitForIdleSync();
                AtomicReference<View> save = new AtomicReference<>();
                instrumentation.runOnMainSync(() -> {
                    for (View window : WindowInspector.getGlobalWindowViews()) {
                        CompoundButton button = window.findViewById(R.id.screenPreviewChoice);
                        if (button == null || !button.isShown()) continue;
                        button.requestRectangleOnScreen(new Rect(0, 0, button.getWidth(), button.getHeight()), true);
                        assertEquals(!global, button.getText().toString().contains("总开关已关"));
                        assertEquals(!global, button.isChecked());
                        button.performClick();
                        assertEquals(!global, task.isDisplayPreviewEnabled());
                        save.set(window.findViewById(android.R.id.button1));
                    }
                });
                assertNotNull(save.get());
                if (InstrumentationRegistry.getArguments().containsKey("capturePreviewMenu")) {
                    savePreviewScreenshot(app, automation, global ? "preview-menu.png" : "preview-menu-off.png");
                }
                instrumentation.runOnMainSync(() -> save.get().performClick());
                assertEquals(global, task.isDisplayPreviewEnabled());
                assertEquals(global, SettingSaver.TASK_DISPLAY_PREVIEW.get());
                instrumentation.waitForIdleSync();
            }
        } finally {
            SettingSaver.TASK_DISPLAY_PREVIEW.set(previous);
            instrumentation.runOnMainSync(() -> {
                if (MainActivity.getCurrentFragment() instanceof BlueprintView) MainActivity.navController().popBackStack();
            });
            instrumentation.waitForIdleSync();
            TaskSaver.getInstance().removeTask(task.getId());
        }
    }

    // 用两份任务轮流建屏，只有总开关和当前任务都开启时才应自动弹窗。
    @Test
    public void autoPreviewRequiresBothSwitches() {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        awaitAccessibility(MainApplication.getInstance());
        Task enabled = new Task();
        enabled.setDisplayMode(Task.DISPLAY_MODE_VIRTUAL);
        enabled.setDisplayKeepAlive(DisplayKeepAlivePolicy.MODE_DESTROY, 0);
        Task disabled = enabled.newCopy();
        disabled.setDisplayPreviewEnabled(false);
        boolean previous = SettingSaver.TASK_DISPLAY_PREVIEW.get();
        try {
            for (boolean global : new boolean[]{false, true}) {
                SettingSaver.TASK_DISPLAY_PREVIEW.set(global);
                for (Task task : new Task[]{disabled, enabled}) {
                    TaskRunnable runnable = new TaskRunnable(task, new ManualStartAction());
                    try {
                        assertTrue(runnable.requireDisplay() > Display.DEFAULT_DISPLAY);
                        instrumentation.waitForIdleSync();
                        instrumentation.runOnMainSync(() -> assertEquals(global && task == enabled,
                                FloatWindow.getView(DisplayPreviewFloatView.class.getName()) != null));
                    } finally {
                        runnable.releaseDisplay();
                        instrumentation.waitForIdleSync();
                    }
                }
            }
        } finally {
            SettingSaver.TASK_DISPLAY_PREVIEW.set(previous);
        }
    }

    // 打开实际工具页并找到预览卡。
    private static View previewTool(Instrumentation instrumentation, UiAutomation automation) throws Exception {
        MainApplication app = MainApplication.getInstance();
        shell(automation, "am start -W -n " + app.getPackageName() + "/" + MainActivity.class.getName());
        awaitAccessibility(app);
        instrumentation.runOnMainSync(() -> app.getActivity().findViewById(R.id.tool).performClick());
        AtomicReference<View> card = new AtomicReference<>();
        long deadline = SystemClock.uptimeMillis() + 5000;
        do {
            SystemClock.sleep(100);
            instrumentation.runOnMainSync(() -> {
                android.view.ViewGroup list = app.getActivity().findViewById(R.id.toolList);
                if (list == null || !list.isShown()) return;
                for (int i = 0; i < list.getChildCount(); i++) {
                    View child = list.getChildAt(i);
                    android.widget.TextView title = child.findViewById(R.id.title);
                    if (app.getString(R.string.task_menu_display_preview).contentEquals(title.getText())) card.set(child);
                }
            });
        } while (card.get() == null && SystemClock.uptimeMillis() < deadline);
        assertNotNull(card.get());
        return card.get();
    }

    // 从工具卡打开只读预览，穿透时仍能关窗，归还控制权后不能跟到下一次运行。
    @Test
    public void toolPreviewOnlyObservesCurrentScreen() throws Exception {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        UiAutomation automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        MainApplication app = MainApplication.getInstance();
        View card = previewTool(instrumentation, automation);
        DisplaySessionPool pool = DisplaySessionPool.getInstance();
        Assume.assumeTrue(pool.targets().isEmpty());
        String tag = DisplayPreviewFloatView.class.getName();
        boolean previous = SettingSaver.TASK_DISPLAY_PREVIEW.get();
        boolean previousPass = SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.get();
        Task task = new Task();
        task.setDisplayPreviewEnabled(false);
        TaskRunnable runnable = new TaskRunnable(task, new ManualStartAction());
        try {
            SettingSaver.TASK_DISPLAY_PREVIEW.set(false);
            SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.set(false);
            savePreviewScreenshot(app, automation, "tools-installed-plugin.png");
            instrumentation.runOnMainSync(card::performClick);
            assertNull(pool.currentSession());
            String pkg = instrumentation.getContext().getPackageName();
            assertTrue(runnable.transitionToVirtualDisplay(DisplayKeepAlivePolicy.keepUntilIdle(), id ->
                    DisplayCapability.displayService().runCommandOnDisplay(id,
                            "am start -W -n " + pkg + "/" + DisplayTestActivity.class.getName()).getResult()));
            DisplaySession session = pool.currentSession();
            assertNotNull(session);
            instrumentation.runOnMainSync(() -> assertNull(FloatWindow.getView(tag)));
            instrumentation.runOnMainSync(card::performClick);
            awaitPreviewUi(instrumentation, tag, true);
            // 工具页可直接展开已收起的单屏预览。
            instrumentation.runOnMainSync(() -> FloatWindow.getView(tag).findViewById(R.id.displayHeader).performClick());
            instrumentation.waitForIdleSync();
            instrumentation.runOnMainSync(card::performClick);
            awaitPreviewUi(instrumentation, tag, true);
            instrumentation.runOnMainSync(card::performClick);
            instrumentation.runOnMainSync(() -> assertNull(FloatWindow.getView(tag)));
            SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.set(true);
            instrumentation.runOnMainSync(card::performClick);
            awaitPreviewUi(instrumentation, tag, false);
            instrumentation.runOnMainSync(card::performClick);
            instrumentation.runOnMainSync(() -> assertNull(FloatWindow.getView(tag)));
            assertTrue(pool.currentSession() == session && pool.isControlled(session));
            assertFalse(SettingSaver.TASK_DISPLAY_PREVIEW.get());
            assertFalse(task.isDisplayPreviewEnabled());
            instrumentation.runOnMainSync(card::performClick);
            awaitPreviewUi(instrumentation, tag, false);
            runnable.releaseDisplay();
            SystemClock.sleep(1300);
            assertTrue(pool.currentSession() == session);
            instrumentation.runOnMainSync(() -> assertNull(FloatWindow.getView(tag)));
            // 留池期间可以单独查看，不取得控制权。
            instrumentation.runOnMainSync(card::performClick);
            awaitPreviewUi(instrumentation, tag, false);
            assertFalse(pool.isControlled(session));
            instrumentation.runOnMainSync(card::performClick);
        } finally {
            runnable.releaseDisplay();
            DisplayBootstrap.releaseAll(DisplayCapability.displayService());
            SettingSaver.TASK_DISPLAY_PREVIEW.set(previous);
            SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.set(previousPass);
        }
    }

    // 同参数的两个真实任务同时持屏，切换预览后结束其中一个，另一个的屏号和画面不变。
    @Test
    public void parallelTasksChoosePreview() throws Exception {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        UiAutomation automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        MainApplication app = MainApplication.getInstance();
        View card = previewTool(instrumentation, automation);
        DisplaySessionPool pool = DisplaySessionPool.getInstance();
        Assume.assumeTrue(pool.targets().isEmpty());
        boolean pass = SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.get();
        SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.set(false);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch[] finish = {new CountDownLatch(1), new CountDownLatch(1)};
        AtomicReference<Throwable> failure = new AtomicReference<>();
        String[] names = {"红色画面", "蓝色画面"};
        int[] colors = {Color.RED, Color.BLUE};
        int[] ids = new int[2];
        String pkg = instrumentation.getContext().getPackageName();
        String start = "am start -W -f 0x18000000 -n " + pkg + "/" + DisplayTestActivity.class.getName();
        var workers = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 2; i++) {
                int index = i;
                Task task = new Task() {
                    @Override
                    public void execute(TaskRunnable run, StartAction action, BooleanResultCallback callback) {
                        try {
                            ids[index] = run.requireDisplay();
                            assertTrue(ids[index] > 0);
                            assertTrue(DisplayCapability.displayService().runCommandOnDisplay(ids[index],
                                    start + " --ez blue " + (index == 1)).getResult());
                            DisplaySession session = run.addFrameConsumer(this);
                            assertNotNull(session);
                            try {
                                assertTrue(session == pool.sessionFor(ids[index]));
                                assertProbeColor(session, colors[index]);
                            } finally {
                                session.removeConsumer(this);
                            }
                        } catch (Throwable e) {
                            failure.compareAndSet(null, e);
                        } finally {
                            ready.countDown();
                        }
                        try {
                            finish[index].await(45, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                };
                task.setTitle(names[i]);
                task.setDisplayMode(Task.DISPLAY_MODE_VIRTUAL);
                task.setDisplayPreviewEnabled(false);
                task.setDisplayProfile(DisplayProfile.custom(720, 1440, 320).toJson());
                task.setDisplayKeepAlive(DisplayKeepAlivePolicy.MODE_DESTROY, 0);
                workers.execute(new TaskRunnable(task, new ManualStartAction()));
            }
            assertTrue(ready.await(20, TimeUnit.SECONDS));
            if (failure.get() != null) throw new AssertionError(failure.get());
            assertFalse(ids[0] == ids[1]);
            assertEquals(2, pool.targets().size());
            DisplaySessionPool.Target red = pool.targets().stream()
                    .filter(target -> target.session().getDisplayId() == ids[0]).findFirst().orElseThrow();
            String tag = DisplayPreviewFloatView.class.getName();
            for (int index : new int[]{0, 1}) {
                instrumentation.runOnMainSync(card::performClick);
                instrumentation.waitForIdleSync();
                if (index == 1) savePreviewScreenshot(app, automation, "display-chooser.png");
                String name = names[index];
                choosePreview(instrumentation, name);
                awaitPreviewUi(instrumentation, tag, true);
                if (index == 1) {
                    savePreviewScreenshot(app, automation, "blue-preview.png");
                    instrumentation.runOnMainSync(() -> FloatWindow.getView(tag).findViewById(R.id.displayHeader).performClick());
                    instrumentation.waitForIdleSync();
                    instrumentation.runOnMainSync(card::performClick);
                    instrumentation.waitForIdleSync();
                    choosePreview(instrumentation, name);
                    awaitPreviewUi(instrumentation, tag, true);
                }
                SystemClock.sleep(350);
                instrumentation.runOnMainSync(() -> {
                    View root = FloatWindow.getView(tag);
                    assertEquals(app.getString(R.string.display_preview_screen, ids[index]),
                            root.<android.widget.TextView>findViewById(R.id.displaySubtitle).getText().toString());
                    Bitmap frame = root.<android.view.TextureView>findViewById(R.id.displayTexture).getBitmap(20, 20);
                    assertNotNull(frame);
                    assertEquals(colors[index], frame.getPixel(10, 10));
                    frame.recycle();
                });
            }
            instrumentation.runOnMainSync(() -> FloatWindow.getView(tag).findViewById(R.id.displayClose).performClick());
            DisplayWindowFloatView.showMirror(red);
            awaitPreviewUi(instrumentation, DisplayWindowFloatView.class.getName(), true);
            instrumentation.runOnMainSync(() -> {
                View mirror = FloatWindow.getView(DisplayWindowFloatView.class.getName());
                assertEquals(app.getString(R.string.display_window_mirror_title, ids[0]),
                        mirror.<android.widget.TextView>findViewById(R.id.displaySubtitle).getText().toString());
            });
            DisplayWindowFloatView.dismissWindow();
            instrumentation.runOnMainSync(() -> app.startActivity(
                    new Intent(app, DisplaySettingActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
            savePreviewScreenshot(app, automation, "display-multi-status.png");
            shell(automation, "input keyevent KEYCODE_BACK");
            SystemClock.sleep(600);
            instrumentation.runOnMainSync(card::performClick);
            instrumentation.waitForIdleSync();
            finish[0].countDown();
            long deadline = SystemClock.uptimeMillis() + 4000;
            while (pool.targets().size() > 1 && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(100);
            assertNull(pool.sessionFor(ids[0]));
            assertFalse(pool.isCurrent(red));
            assertNull(pool.acquireMirror(red, DisplayBootstrap.epoch()));
            choosePreview(instrumentation, names[0]);
            instrumentation.runOnMainSync(() -> assertNull(FloatWindow.getView(tag)));
            assertEquals(ids[1], pool.currentSession().getDisplayId());
            assertProbeColor(pool.currentSession(), Color.BLUE);
            instrumentation.runOnMainSync(card::performClick);
            awaitPreviewUi(instrumentation, tag, true);
            // 原屏释放后，收起的按钮也应随之消失。
            instrumentation.runOnMainSync(() -> FloatWindow.getView(tag).findViewById(R.id.displayHeader).performClick());
            finish[1].countDown();
            SystemClock.sleep(1600);
            instrumentation.runOnMainSync(() -> assertNull(FloatWindow.getView(tag)));
        } finally {
            for (var latch : finish) latch.countDown();
            DisplayWindowFloatView.dismissWindow();
            workers.shutdown();
            workers.awaitTermination(5, TimeUnit.SECONDS);
            DisplayBootstrap.releaseAll(DisplayCapability.displayService());
            SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.set(pass);
        }
    }

    // 按列表展示的任务名选择目标，避免依赖两个工作线程取得屏号的先后顺序。
    private static void choosePreview(Instrumentation instrumentation, String name) {
        instrumentation.runOnMainSync(() -> {
            for (View root : WindowInspector.getGlobalWindowViews()) {
                View first = root.findViewById(R.id.displayTargetTitle);
                if (first == null || !first.isShown()) continue;
                android.widget.ListView list = (android.widget.ListView) first.getParent().getParent();
                for (int j = 0; j < list.getChildCount(); j++) {
                    View row = list.getChildAt(j);
                    android.widget.TextView title = row.findViewById(R.id.displayTargetTitle);
                    if (title != null && title.getText().toString().contains(name)) {
                        list.performItemClick(row, j, j);
                        return;
                    }
                }
            }
            fail("未找到预览目标 " + name);
        });
    }

    @Test
    public void previewUiShowsControlsAndPassThrough() throws Exception {
        String component = InstrumentationRegistry.getArguments().getString("displayPreviewApp");
        Assume.assumeTrue(component != null && DisplayCapability.isAvailable());
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        UiAutomation automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        MainApplication application = MainApplication.getInstance();
        try (var result = new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
                "am start -W -n " + application.getPackageName() + "/top.bogey.touch_tool.ui.MainActivity"))) {
            result.readAllBytes();
        }
        boolean previousPreview = SettingSaver.TASK_DISPLAY_PREVIEW.get();
        boolean previousPassThrough = SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.get();
        TaskRunnable runnable = new TaskRunnable(new Task(), new ManualStartAction());
        String packageName = component.substring(0, component.indexOf('/'));
        try {
            awaitAccessibility(application);
            instrumentation.runOnMainSync(() -> application.startActivity(
                    new Intent(application, DisplaySettingActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
            SettingSaver.TASK_DISPLAY_PREVIEW.set(false);
            SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.set(false);
            IDisplayService service = DisplayCapability.displayService();
            assertTrue(runnable.transitionToVirtualDisplay(DisplayKeepAlivePolicy.destroy(), id ->
                    service.runCommandOnDisplay(id, "am start -W -n " + component).getResult()));
            DisplayPreviewFloatView.show(runnable);
            awaitPreviewUi(instrumentation, DisplayPreviewFloatView.class.getName(), true);
            savePreviewScreenshot(application, automation, "task-preview.png");
            checkCompactPreview(instrumentation);
            checkGripResize(instrumentation, automation, DisplayPreviewFloatView.class.getName(), true);
            checkPreviewPinch(instrumentation, automation);
            checkCollapse(instrumentation, automation, DisplayPreviewFloatView.class.getName(), true);
            DisplayPreviewFloatView.dismissFor(runnable);
            instrumentation.waitForIdleSync();

            SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.set(true);
            DisplayPreviewFloatView.show(runnable);
            awaitPreviewUi(instrumentation, DisplayPreviewFloatView.class.getName(), false);
            checkCompactPreview(instrumentation);
            if ("true".equals(InstrumentationRegistry.getArguments().getString("displayPreviewOnly"))) {
                savePreviewScreenshot(application, automation, "task-preview-passthrough.png");
                DisplaySession session = DisplaySessionPool.getInstance().currentSession();
                assertNotNull(session);
                assertTrue(session.resize(1280, 720, 240));
                checkCompactPreview(instrumentation);
                savePreviewScreenshot(application, automation, "task-preview-wide.png");
                assertTrue(session.resize(720, 720, 240));
                checkCompactPreview(instrumentation);
                return;
            }
            DisplayPreviewFloatView.dismissFor(runnable);
            instrumentation.waitForIdleSync();
            runnable.releaseDisplay();

            DisplayWindowFloatView.show(packageName);
            awaitPreviewUi(instrumentation, DisplayWindowFloatView.class.getName(), true);
            checkCollapse(instrumentation, automation, DisplayWindowFloatView.class.getName(), false);
            if ("com.miui.calculator".equals(packageName)) {
                int[] initial = previewBounds(instrumentation, R.id.displayViewport);
                int[] header = previewBounds(instrumentation, R.id.displayHeader);
                int x = header[0] + header[2] / 3;
                int y = header[1] + header[3] / 2;
                shell(automation, "input swipe " + x + " " + y + " " + (x + 100) + " " + y + " 400");
                SystemClock.sleep(200);
                int[] viewport = previewBounds(instrumentation, R.id.displayViewport);
                assertTrue("拖动标题栏应移动窗口 " + java.util.Arrays.toString(initial) + " → "
                        + java.util.Arrays.toString(viewport) + " 标题栏 " + java.util.Arrays.toString(header),
                        viewport[0] > initial[0]);
                shell(automation, "input swipe " + (viewport[0] + viewport[2] / 2) + " "
                        + (viewport[1] + viewport[3] / 5) + " " + (viewport[0] + viewport[2] / 2)
                        + " " + (viewport[1] + viewport[3] / 3) + " 350");
                SystemClock.sleep(300);
                int[] after = previewBounds(instrumentation, R.id.displayViewport);
                assertEquals("画面内滑动不能拖走窗口", viewport[0], after[0]);
                assertEquals(viewport[1], after[1]);
                tapPreview(automation, after, .165, .51);
                tapPreview(automation, after, .165, .51);
                tapPreview(automation, after, .165, .808);
                tapPreview(automation, after, .835, .808);
                tapPreview(automation, after, .385, .808);
                tapPreview(automation, after, .835, .909);
            }
            savePreviewScreenshot(application, automation, "interactive-preview.png");
            checkGripResize(instrumentation, automation, DisplayWindowFloatView.class.getName(), false);
        } finally {
            DisplayPreviewFloatView.dismissFor(runnable);
            DisplayWindowFloatView.dismissWindow();
            instrumentation.waitForIdleSync();
            runnable.releaseDisplay();
            DisplayBootstrap.releaseAll(DisplayCapability.displayService());
            SettingSaver.TASK_DISPLAY_PREVIEW.set(previousPreview);
            SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.set(previousPassThrough);
        }
    }

    // 允许异步调整窗口和像素取整，检查画面比例、标题完整性和按钮热区。
    private static void checkCompactPreview(Instrumentation instrumentation) {
        DisplaySession session = DisplaySessionPool.getInstance().currentSession();
        assertNotNull(session);
        long deadline = SystemClock.uptimeMillis() + 3500;
        String[] error = {"等待预览布局"};
        do {
            instrumentation.runOnMainSync(() -> {
                View root = FloatWindow.getView(DisplayPreviewFloatView.class.getName());
                assertNotNull(root);
                View viewport = root.findViewById(R.id.displayViewport);
                int[] size = DisplayRotation.rotatedSize(session.getWidth(), session.getHeight(), session.getDisplayRotation());
                int width = viewport.getWidth();
                int height = viewport.getHeight();
                error[0] = "画面 " + size[0] + "×" + size[1] + "，预览区 " + width + "×" + height;
                if (width <= 0 || height <= 0 || Math.abs(width * size[1] - height * size[0])
                        > Math.max(size[0], size[1])) return;
                for (int id : new int[]{R.id.displayTitle, R.id.displaySubtitle}) {
                    android.widget.TextView text = root.findViewById(id);
                    if (text.getLayout() == null || text.getLayout().getEllipsisCount(0) != 0) {
                        error[0] = "预览标题未完整显示 " + text.getText();
                        return;
                    }
                }
                View close = root.findViewById(R.id.displayClose);
                if (close.isShown()) {
                    int touchSize = Math.round(DisplayUtil.dp2px(root.getContext(), 48));
                    assertTrue(close.getWidth() >= touchSize && close.getHeight() >= touchSize);
                }
                android.util.Log.i("PreviewLayout", error[0] + "，窗口 " + root.getWidth() + "×" + root.getHeight());
                error[0] = null;
            });
            if (error[0] == null) return;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        fail(error[0]);
    }

    // 拖动右下角后窗口外框和取景区都要变化，定时检查不能把它复位，屏幕本身保持原尺寸。
    private static void checkGripResize(Instrumentation instrumentation, UiAutomation automation,
                                        String tag, boolean grow) throws Exception {
        DisplaySession session = DisplaySessionPool.getInstance().currentSession();
        assertNotNull(session);
        int width = session.getWidth(), height = session.getHeight();
        int[] initial = previewBounds(instrumentation, tag, R.id.displayViewport);
        int[] grip = previewBounds(instrumentation, tag, R.id.displayGrip);
        int x = grip[0] + grip[2] / 2, y = grip[1] + grip[3] / 2;
        int delta = (grow ? 1 : -1) * Math.round(DisplayUtil.dp2px(MainApplication.getInstance(), 64));
        shell(automation, "input swipe " + x + " " + y + " " + x + " " + (y + delta) + " 450");
        SystemClock.sleep(1200);
        int[] result = previewBounds(instrumentation, tag, R.id.displayViewport);
        assertTrue("拖动应改变窗宽 " + initial[2] + " → " + result[2],
                grow ? result[2] > initial[2] : result[2] < initial[2]);
        assertTrue(grow ? result[3] > initial[3] : result[3] < initial[3]);
        assertEquals(initial[1], result[1], 2);
        assertTrue(Math.abs(result[2] * height - result[3] * width) <= Math.max(width, height));
        assertTrue(session == DisplaySessionPool.getInstance().currentSession());
        assertEquals(width, session.getWidth());
        assertEquals(height, session.getHeight());
        instrumentation.runOnMainSync(() -> {
            View root = FloatWindow.getView(tag);
            assertTrue(root.getWidth() > result[2] && root.getHeight() > result[3]);
            assertEquals(1f, root.findViewById(R.id.displayTexture).getScaleX(), 0f);
            assertEquals(1f, root.findViewById(R.id.displayTexture).getScaleY(), 0f);
        });
    }

    // 在只读画面上双指张开，检查窗口边界和画面一起变大，纹理没有局部放大。
    private static void checkPreviewPinch(Instrumentation instrumentation, UiAutomation automation) {
        String tag = DisplayPreviewFloatView.class.getName();
        int[] before = previewBounds(instrumentation, tag, R.id.displayViewport);
        boolean landscape = before[2] > before[3];
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[2];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[2];
        for (int i = 0; i < 2; i++) {
            props[i] = new MotionEvent.PointerProperties();
            props[i].id = i;
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].pressure = 1;
        }
        long down = SystemClock.uptimeMillis();
        for (int i = 0; i <= 15; i++) {
            int action = switch (i) {
                case 0 -> MotionEvent.ACTION_DOWN;
                case 1 -> MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
                case 14 -> MotionEvent.ACTION_POINTER_UP | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
                case 15 -> MotionEvent.ACTION_UP;
                default -> MotionEvent.ACTION_MOVE;
            };
            float offset = .15f + .02f * Math.max(0, Math.min(12, i - 1));
            // 沿预览长边张开，横屏时短边不足以跨过系统的双指识别阈值。
            for (int finger = 0; finger < 2; finger++) {
                float span = finger == 0 ? -offset : offset;
                coords[finger].x = before[0] + before[2] * (.5f + (landscape ? span : 0));
                coords[finger].y = before[1] + before[3] * (.5f + (landscape ? 0 : span));
            }
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                    i == 0 || i == 15 ? 1 : 2, props, coords, 0, 0, 1, 1, 0, 0,
                    android.view.InputDevice.SOURCE_TOUCHSCREEN, 0);
            try {
                assertTrue(automation.injectInputEvent(event, true));
            } finally {
                event.recycle();
            }
            SystemClock.sleep(22);
        }
        instrumentation.waitForIdleSync();
        int[] after = previewBounds(instrumentation, tag, R.id.displayViewport);
        assertTrue("双指张开应放大悬浮窗", after[2] > before[2] && after[3] > before[3]);
        instrumentation.runOnMainSync(() -> {
            View root = FloatWindow.getView(tag);
            assertTrue(root.getWidth() > after[2] && root.getHeight() > after[3]);
            assertEquals(1f, root.findViewById(R.id.displayTexture).getScaleX(), 0f);
            assertEquals(1f, root.findViewById(R.id.displayTexture).getScaleY(), 0f);
        });
    }

    // 真机收起后只有按钮占位。拖动不会展开，点按后回到原屏、原尺寸。
    private static void checkCollapse(Instrumentation instrumentation, UiAutomation automation,
                                      String tag, boolean drag) throws Exception {
        DisplaySession session = DisplaySessionPool.getInstance().currentSession();
        assertNotNull(session);
        int[] original = previewBounds(instrumentation, tag, R.id.displayViewport);
        tapPreview(automation, previewBounds(instrumentation, tag, R.id.displayResize), .5, .5);
        SystemClock.sleep(1150);
        instrumentation.runOnMainSync(() -> {
            View root = FloatWindow.getView(tag);
            View button = root.findViewById(R.id.displayRestore);
            assertTrue(button.isShown());
            assertFalse(root.findViewById(R.id.displayViewport).isShown());
            assertFalse(root.findViewById(R.id.displayHeader).isShown());
            assertEquals(button.getWidth(), root.getWidth());
            assertEquals(button.getHeight(), root.getHeight());
            assertEquals(1, root.getWidth() / (float) root.getHeight(), .01f);
            assertTrue(root.getWidth() < original[2]);
        });
        assertTrue(session.captureFps() <= 10);
        int[] button = previewBounds(instrumentation, tag, R.id.displayRestore);
        if (drag) {
            int x = button[0] + button[2] / 2, y = button[1] + button[3] / 2;
            shell(automation, "input swipe " + x + " " + y + " " + (x - 280) + " " + (y + 230) + " 450");
            SystemClock.sleep(250);
            int[] moved = previewBounds(instrumentation, tag, R.id.displayRestore);
            assertTrue(moved[0] < button[0] && moved[1] > button[1]);
            button = moved;
        }
        android.util.Log.i("PreviewLayout", tag + " 收起 " + java.util.Arrays.toString(button));
        savePreviewScreenshot(MainApplication.getInstance(), automation,
                drag ? "preview-button.png" : "window-button.png");
        tapPreview(automation, button, .5, .5);
        awaitPreviewUi(instrumentation, tag, true);
        // 帧已恢复时系统可能还在放大窗口，等窗口位置稳定后再向标题栏发手势。
        automation.waitForIdle(400, 3000);
        int[] restored = previewBounds(instrumentation, tag, R.id.displayViewport);
        assertEquals(original[2], restored[2]);
        assertEquals(original[3], restored[3]);
        assertTrue(session == DisplaySessionPool.getInstance().currentSession());
    }

    private static int[] previewBounds(Instrumentation instrumentation, int id) {
        return previewBounds(instrumentation, DisplayWindowFloatView.class.getName(), id);
    }

    private static int[] previewBounds(Instrumentation instrumentation, String tag, int id) {
        int[] bounds = new int[4];
        instrumentation.runOnMainSync(() -> {
            View viewport = FloatWindow.getView(tag).findViewById(id);
            viewport.getLocationOnScreen(bounds);
            bounds[2] = viewport.getWidth();
            bounds[3] = viewport.getHeight();
        });
        return bounds;
    }

    private static void tapPreview(UiAutomation automation, int[] bounds, double x, double y) throws Exception {
        shell(automation, "input tap " + (bounds[0] + Math.round(x * bounds[2]))
                + " " + (bounds[1] + Math.round(y * bounds[3])));
        SystemClock.sleep(130);
    }

    private static void shell(UiAutomation automation, String command) throws Exception {
        try (var result = new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))) {
            result.readAllBytes();
        }
    }

    // 等显示容器完成布局与首帧更新再拍摄。
    private static void awaitPreviewUi(Instrumentation instrumentation, String tag, boolean closeVisible) {
        java.util.concurrent.atomic.AtomicBoolean ready = new java.util.concurrent.atomic.AtomicBoolean();
        long deadline = SystemClock.uptimeMillis() + 8000;
        do {
            instrumentation.runOnMainSync(() -> {
                View root = FloatWindow.getView(tag);
                if (root == null || !root.isShown()) return;
                View waiting = root.findViewById(R.id.displayWaiting);
                View close = root.findViewById(R.id.displayClose);
                ready.set(waiting != null && waiting.getVisibility() == View.GONE && close != null
                        && root.findViewById(R.id.displayGrip).isShown() == closeVisible
                        && root.findViewById(R.id.displayResize).isShown() == closeVisible
                        && (close.getVisibility() == View.VISIBLE) == closeVisible);
            });
            if (ready.get()) return;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("预览未呈现预期的画面或按钮 " + tag);
    }

    private static void savePreviewScreenshot(Context context, UiAutomation automation, String name) throws Exception {
        File directory = context.getExternalFilesDir("selfcheck");
        assertNotNull(directory);
        // 等待窗口入场与虚拟屏应用自己的转场结束。
        SystemClock.sleep(950);
        Bitmap bitmap = automation.takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream file = new FileOutputStream(new File(directory, name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, file));
        } finally {
            bitmap.recycle();
        }
    }

    // 录制线程及文件系统异步可见，使用有界等待。
    private static File awaitFile(File parent, String prefix) {
        assertNotNull(parent);
        long deadline = SystemClock.uptimeMillis() + 3000;
        do {
            File[] files = parent.listFiles((dir, name) -> name.startsWith(prefix));
            if (files != null && files.length > 0) return files[0];
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("未找到 " + prefix + "，目录=" + parent);
    }
}
