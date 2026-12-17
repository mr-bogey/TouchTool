package top.bogey.touch_tool.ui.tool.log;

import static org.junit.Assert.*;

import android.app.UiAutomation;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.button.MaterialButton;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.BadgeIconDrawable;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;
import top.bogey.touch_tool.ui.blueprint.picker.NodePicker;
import top.bogey.touch_tool.ui.blueprint.picker.TouchPicker;
import top.bogey.touch_tool.ui.display.ScreenActivity;
import top.bogey.touch_tool.ui.play.PlayFloatHideChoiceView;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.ThemeUtil;

// 只在临时任务、演示日志及拾取器内操作，不执行任务或手势。
@RunWith(AndroidJUnit4.class)
public class CompactControlsDeviceTest {
    private final android.app.Instrumentation ins = InstrumentationRegistry.getInstrumentation();
    private final MainApplication app = MainApplication.getInstance();
    private final boolean landscape = InstrumentationRegistry.getArguments().containsKey("compactLand");
    private static final int[] FILTERS = {R.id.pinyinCheck, R.id.posCheck, R.id.caseCheck, R.id.regCheck};

    // 仅调整测试 Activity 的方向，不修改设备的旋转设置。
    private void prepare(ActivityScenario<? extends android.app.Activity> page) {
        if (landscape) {
            page.onActivity(a -> a.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            long deadline = SystemClock.uptimeMillis() + 5000;
            while (app.getResources().getConfiguration().orientation != Configuration.ORIENTATION_LANDSCAPE
                    && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(100);
            page.onActivity(a -> assertEquals(Configuration.ORIENTATION_LANDSCAPE,
                    a.getResources().getConfiguration().orientation));
        }
        ins.waitForIdleSync();
        SystemClock.sleep(400);
    }

    // 真实悬浮窗测试复用已开启的无障碍服务。
    private void requireService() {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("visionOverlay")));
        ins.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        long end = SystemClock.uptimeMillis() + 6000;
        while (app.getService() == null && SystemClock.uptimeMillis() < end) SystemClock.sleep(100);
        assertNotNull(app.getService());
    }

    // 文档用图只在显式传参时生成。
    private void capture(String name) throws Exception {
        ins.waitForIdleSync();
        SystemClock.sleep(450);
        if (!InstrumentationRegistry.getArguments().containsKey("compactShots")) return;
        Bitmap shot = ins.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).takeScreenshot();
        try (var out = new FileOutputStream(new File(app.getExternalFilesDir(null), name + ".png"))) {
            assertTrue(shot.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally {
            shot.recycle();
        }
    }

    // 检查真实可见范围，裁切和相邻遮挡都应导致测试失败。
    private static Rect bounds(View v) {
        Rect r = new Rect();
        assertTrue(v.getResources().getResourceEntryName(v.getId()), v.getGlobalVisibleRect(r));
        assertTrue(v.getResources().getResourceEntryName(v.getId()) + " " + r, r.width() >= v.getWidth() - 1);
        assertTrue(r.height() >= v.getHeight() - 1);
        return r;
    }

    // 逐项切换后恢复用户的搜索偏好。
    private static void filters(View root) {
        for (int id : FILTERS) {
            MaterialButton button = root.findViewById(id);
            assertTrue(bounds(button).width() >= (int) DisplayUtil.dp2px(root.getContext(), 28) - 1);
            boolean initial = button.isChecked();
            try {
                button.performClick();
                assertNotEquals(initial, button.isChecked());
            } finally {
                button.setChecked(initial);
            }
        }
    }

    // 手动选择本身不能再次出现。关闭不执行隐藏，三个选项回传原始下标。
    @Test public void hideChoicesPreserveIndices() throws Exception {
        try (var page = ActivityScenario.launch(ScreenActivity.class)) {
            prepare(page);
            requireService();
            var selected = new AtomicReference<Integer>();
            var holder = new AtomicReference<PlayFloatHideChoiceView>();
            for (int i = -1; i < 3; i++) {
                int index = i;
                page.onActivity(a -> {
                    var panel = new PlayFloatHideChoiceView(ThemeUtil.wrap(app.getService()), selected::set);
                    holder.set(panel);
                    panel.show();
                });
                try {
                    if (index < 0) capture("manual-hide-options");
                    else SystemClock.sleep(300);
                    ins.runOnMainSync(() -> {
                        var panel = holder.get();
                        ViewGroup rows = panel.findViewById(R.id.buttonBox);
                        assertEquals(3, rows.getChildCount());
                        if (index < 0) panel.findViewById(R.id.closeButton).performClick();
                        else {
                            TextView row = (TextView) rows.getChildAt(index);
                            assertEquals(app.getResources().getStringArray(R.array.manual_play_hide_type)[index], row.getText());
                            bounds(row);
                            row.performClick();
                        }
                    });
                    assertEquals(index < 0 ? null : Integer.valueOf(index), selected.get());
                } finally {
                    ins.runOnMainSync(() -> holder.get().dismiss());
                    SystemClock.sleep(200);
                }
            }
        }
    }

    // 演示日志只写入随机 ID。验证翻页、搜索、清空和最窄窗口的缩放手柄。
    @Test public void logSearchAndResize() throws Exception {
        Task task = new Task();
        task.setTitle("每日提醒");
        var saver = LogSaver.getInstance();
        var panel = new AtomicReference<LogFloatView>();
        try (var page = ActivityScenario.launch(ScreenActivity.class)) {
            prepare(page);
            saver.addMessage(task.getId(), "读取提醒时间");
            saver.addMessage(task.getId(), "已设置提醒");
            page.onActivity(a -> {
                LogFloatView view = new LogFloatView(a, task);
                panel.set(view);
                a.addContentView(view, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            });
            ins.waitForIdleSync();
            page.onActivity(a -> {
                var view = panel.get();
                filters(view);
                ((EditText) view.findViewById(R.id.searchEdit)).setText("提醒");
                view.findViewById(R.id.nextButton).performClick();
            });
            capture("floating-log-search");
            page.onActivity(a -> {
                var view = panel.get();
                RecyclerView list = view.findViewById(R.id.recyclerView);
                var adapter = (LogFloatViewAdapter) list.getAdapter();
                assertTrue(adapter.hasSelection());
                view.findViewById(R.id.nextButton).performClick();
                assertTrue(adapter.hasSelection());
                view.findViewById(R.id.preButton).performClick();
                assertTrue(adapter.hasSelection());
                ((EditText) view.findViewById(R.id.searchEdit)).setText("");
                assertFalse(adapter.hasSelection());
                View card = view.getChildAt(0);
                var params = card.getLayoutParams();
                params.width = Math.round(DisplayUtil.dp2px(a, 168));
                params.height = Math.round(DisplayUtil.dp2px(a, 168));
                card.setLayoutParams(params);
            });
            ins.waitForIdleSync();
            capture("log-small");
            page.onActivity(a -> {
                var view = panel.get();
                Rect grip = bounds(view.findViewById(R.id.dragImage));
                for (int id : FILTERS) assertFalse(Rect.intersects(bounds(view.findViewById(id)), grip));
                assertTrue(bounds(view.findViewById(R.id.searchEdit)).width() > 0);
                assertTrue(bounds(view.findViewById(R.id.recyclerView)).height() >= DisplayUtil.dp2px(a, 40));
                assertTrue(bounds(view.findViewById(R.id.title)).width() >= DisplayUtil.dp2px(a, 22));
            });
        } finally {
            saver.clearLog(task.getId());
        }
    }

    // 贴边的短轨迹仍可点到每个锚点，不执行录入的手势。
    @Test public void touchAnchorsKeepCoordinates() throws Exception {
        var result = new AtomicReference<PinTouchPath>();
        var picker = new AtomicReference<TouchPicker>();
        try (var page = ActivityScenario.launch(ScreenActivity.class)) {
            prepare(page);
            requireService();
            var path = new PinTouchPath(List.of(new PinTouchPath.PathPart(0, 10, 150),
                    new PinTouchPath.PathPart(80, 16, 155)));
            page.onActivity(a -> {
                var view = new TouchPicker(ThemeUtil.wrap(app.getService()), result::set, path);
                picker.set(view);
                view.show();
            });
            try {
                SystemClock.sleep(1200);
                ins.runOnMainSync(() -> {
                    TouchPicker view = picker.get();
                    Rect first = bounds(view.findViewById(R.id.topLeftButton));
                    for (int id : new int[]{R.id.topRightButton, R.id.bottomLeftButton, R.id.bottomRightButton}) {
                        View anchor = view.findViewById(id);
                        assertFalse(Rect.intersects(first, bounds(anchor)));
                        anchor.performClick();
                    }
                    view.findViewById(R.id.topLeftButton).performClick();
                    bounds(view.findViewById(R.id.saveButton));
                });
                capture("touch-corners");
                ins.runOnMainSync(() -> picker.get().findViewById(R.id.saveButton).performClick());
                assertEquals(EAnchor.TOP_LEFT, result.get().getAnchor());
                assertEquals(path.getPathParts().get(0).getPoint(0), result.get().getPathParts().get(0).getPoint(0));
            } finally {
                ins.runOnMainSync(() -> picker.get().dismiss());
            }
        }
    }

    // 真实控件拾取器只看工具组，不保存节点。
    @Test public void nodeToolbarFits() throws Exception {
        var picker = new AtomicReference<NodePicker>();
        try (var page = ActivityScenario.launch(ScreenActivity.class)) {
            prepare(page);
            requireService();
            page.onActivity(a -> {
                var view = new NodePicker(ThemeUtil.wrap(app.getService()), node -> {}, "");
                picker.set(view);
                view.show();
            });
            try {
                SystemClock.sleep(1200);
                capture("node-controls");
                ins.runOnMainSync(() -> {
                    for (int id : new int[]{R.id.upButton, R.id.downButton, R.id.leftButton, R.id.rightButton, R.id.infoButton}) {
                        assertTrue(bounds(picker.get().findViewById(id)).width() >= (int) DisplayUtil.dp2px(app, 32));
                    }
                });
            } finally {
                ins.runOnMainSync(() -> picker.get().dismiss());
            }
        }
    }

    // 等待主界面导航就绪和蓝图首次加载。
    private void await(BooleanSupplier ready) {
        long end = SystemClock.uptimeMillis() + 8000;
        while (SystemClock.uptimeMillis() < end) {
            if (ready.getAsBoolean()) return;
            SystemClock.sleep(100);
        }
        fail("蓝图加载超时");
    }

    // 使用真实顶栏和临时蓝图，验证搜索计数、过滤器与数量角标。
    @Test public void blueprintSearchAndCounts() throws Exception {
        Task task = new Task();
        task.setTitle("每日提醒");
        task.addAction(new ManualStartAction());
        // MainActivity 会清空已消费的 Intent，沿用蓝图设备测试的启动方式。
        var automation = ins.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        try (var stream = new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
                "am start -W -n " + app.getPackageName() + "/" + MainActivity.class.getName()))) {
            stream.readAllBytes();
        }
        await(() -> app.getActivity() != null && MainActivity.navController() != null);
        if (landscape) {
            ins.runOnMainSync(() -> app.getActivity().setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            await(() -> app.getActivity().getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
        }
        task.save();
        try {
            ins.runOnMainSync(() -> MainActivity.openBlueprint(task.getId()));
            await(() -> {
                CardLayoutView layout = app.getActivity().findViewById(R.id.cardLayout);
                return layout != null && layout.isLoaded() && task.equals(layout.getTask());
            });
            MainActivity a = app.getActivity();
            ins.runOnMainSync(() -> a.findViewById(R.id.searchButton).performClick());
            SystemClock.sleep(450);
            ins.runOnMainSync(() -> {
                View bar = a.findViewById(R.id.topBar);
                filters(bar);
                ((EditText) bar.findViewById(R.id.searchEdit)).setText("手动");
                bar.findViewById(R.id.nextButton).performClick();
            });
            capture("blueprint-filters");
            ins.runOnMainSync(() -> {
                View bar = a.findViewById(R.id.topBar);
                bounds(bar.findViewById(R.id.resultCountBox));
                assertEquals("1/1", ((TextView) bar.findViewById(R.id.resultCount)).getText().toString());
                ((EditText) bar.findViewById(R.id.searchEdit)).setText("");
                assertFalse(bar.findViewById(R.id.resultCountBox).isShown());
                bar.findViewById(R.id.searchButton).performClick();
                ((CardLayoutView) a.findViewById(R.id.cardLayout)).cleanSelectedCards();
            });
            await(() -> a.findViewById(R.id.baseToolBar).isShown());
            ins.runOnMainSync(() -> {
                for (int id : new int[]{R.id.pasteButton, R.id.savedGroupBarButton}) {
                    MaterialButton button = a.findViewById(id);
                    button.setVisibility(View.VISIBLE);
                    var icon = new BadgeIconDrawable(a, button.getIcon());
                    button.setIcon(icon);
                    icon.setCount(id == R.id.pasteButton ? 100 : 8);
                }
            });
            capture("blueprint-counts");
            ins.runOnMainSync(() -> {
                bounds(a.findViewById(R.id.pasteButton));
                bounds(a.findViewById(R.id.savedGroupBarButton));
                MainActivity.navController().popBackStack();
            });
            ins.waitForIdleSync();
        } finally {
            ins.runOnMainSync(() -> app.getActivity().finish());
            ins.waitForIdleSync();
            TaskSaver.getInstance().removeTask(task.getId());
        }
    }
}
