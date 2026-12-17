package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.*;

import android.app.UiAutomation;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;
import com.google.gson.JsonObject;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.save.model.OcrModel;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionDialog;
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionItemRecyclerViewAdapter;
import top.bogey.touch_tool.ui.blueprint.widget.BlueprintIconButton;
import top.bogey.touch_tool.ui.display.ScreenActivity;
import top.bogey.touch_tool.ui.tool.model_manager.ModelManagerAdapter;
import top.bogey.touch_tool.utils.DisplayUtil;

@RunWith(AndroidJUnit4.class)
public class AccessibleControlsDeviceTest {
    private final android.app.Instrumentation ins = InstrumentationRegistry.getInstrumentation();
    private final MainApplication app = MainApplication.getInstance();

    // 通过真实无障碍节点检查名称，避免只验证布局值。
    private static void label(View button, int text) {
        assertEquals(button.getContext().getString(text), button.createAccessibilityNodeInfo().getContentDescription());
    }

    private static void touch(View view, int action, int x, int y) {
        MotionEvent e = MotionEvent.obtain(0, 1, action, x, y, 0);
        try {
            view.dispatchTouchEvent(e);
        } finally {
            e.recycle();
        }
    }

    // 按下和移动只显示反馈，取消无副作用，读屏与点按保持方向编号。
    @Test public void wheelFeedbackAndAccessibilityActions() {
        try (var page = ActivityScenario.launch(ScreenActivity.class)) {
            page.onActivity(a -> {
                var wheel = new SteeringWheelView(a);
                wheel.layout(0, 0, 200, 200);
                var direction = new AtomicInteger(-1);
                wheel.setListener(new SteeringWheelView.Listener() {
                    @Override public void onCenterToggled(boolean jump) {}
                    @Override public void onDirection(int d) { direction.set(d); }
                });
                int[] ids = {R.id.steer_left, R.id.steer_up, R.id.steer_right, R.id.steer_down};
                for (int i = 0; i < ids.length; i++) {
                    int id = ids[i];
                    assertTrue(wheel.createAccessibilityNodeInfo().getActionList().stream().anyMatch(item -> item.getId() == id));
                    assertTrue(wheel.performAccessibilityAction(id, null));
                    assertEquals(i, direction.get());
                }
                var pixels = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(pixels);
                touch(wheel, MotionEvent.ACTION_DOWN, 160, 100);
                wheel.draw(canvas);
                assertTrue(wheel.isPressed());
                assertNotEquals(0, pixels.getPixel(160, 120));
                touch(wheel, MotionEvent.ACTION_CANCEL, 160, 100);
                assertFalse(wheel.isPressed());
                assertEquals(3, direction.get());
                touch(wheel, MotionEvent.ACTION_DOWN, 50, 100);
                touch(wheel, MotionEvent.ACTION_UP, 160, 100);
                assertEquals(2, direction.get());
                assertTrue(wheel.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
                assertTrue(wheel.createAccessibilityNodeInfo().isChecked());
                touch(wheel, MotionEvent.ACTION_DOWN, 100, 100);
                touch(wheel, MotionEvent.ACTION_UP, 100, 100);
                assertFalse(wheel.isJumpEnabled());
                pixels.recycle();
            });
        }
    }

    // 复用已经进入确认状态的行，不允许将确认转给另一项。
    @Test public void recycledRowsResetConfirmation() {
        try (var page = ActivityScenario.launch(ScreenActivity.class)) {
            page.onActivity(a -> {
                var host = new FrameLayout(a);
                a.setContentView(host);
                var dialog = new SelectActionDialog(a, new Task(), action -> {});
                var adapter = new SelectActionItemRecyclerViewAdapter(dialog, action -> {}, true);
                for (int type : new int[]{1, 2}) {
                    var row = adapter.onCreateViewHolder(host, type);
                    host.addView(row.itemView);
                    row.refresh(type == 1 ? new Task() : new Variable(new PinString("文字")));
                    MaterialButton button = row.itemView.findViewById(R.id.deleteButton);
                    button.performClick();
                    label(button, R.string.control_confirm_delete);
                    row.refresh(type == 1 ? new Task() : new Variable(new PinString("时间")));
                    assertFalse(button.isChecked());
                    label(button, type == 1 ? R.string.control_delete_task : R.string.control_delete_variable);
                    host.removeView(row.itemView);
                }
                dialog.dismiss();
                var model = new ModelManagerAdapter().onCreateViewHolder(host, 0);
                host.addView(model.itemView);
                var data = new JsonObject();
                data.addProperty("description", "测试");
                data.addProperty("type", "OCR");
                data.addProperty("name", "临时模型");
                model.refresh(new OcrModel(data));
                MaterialButton button = model.itemView.findViewById(R.id.delete);
                button.performClick();
                label(button, R.string.control_confirm_delete);
                model.refresh(new OcrModel(data));
                label(button, R.string.control_model_delete);
                assertFalse(button.isChecked());
            });
        }
    }

    // 控件树和标签行的实际点击范围不能相互覆盖。
    @Test public void rowTargetsStaySeparate() {
        try (var page = ActivityScenario.launch(ScreenActivity.class)) {
            page.onActivity(a -> {
                for (int layout : new int[]{R.layout.float_picker_node_item, R.layout.view_tag_manage_item}) {
                    View row = a.getLayoutInflater().inflate(layout, new FrameLayout(a), false);
                    int w = Math.round(DisplayUtil.dp2px(a, 300));
                    row.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.AT_MOST), 0);
                    row.layout(0, 0, row.getMeasuredWidth(), row.getMeasuredHeight());
                    boolean node = layout == R.layout.float_picker_node_item;
                    View first = row.findViewById(node ? R.id.visibleButton : R.id.renameButton);
                    View last = row.findViewById(node ? R.id.infoButton : R.id.deleteButton);
                    Rect left = new Rect(), right = new Rect();
                    first.getHitRect(left);
                    last.getHitRect(right);
                    assertFalse("node=" + node + " " + left + " " + right, Rect.intersects(left, right));
                    for (Rect r : new Rect[]{left, right}) {
                        assertTrue(r.toString(), r.width() >= (int) DisplayUtil.dp2px(a, 48));
                        assertTrue(r.toString(), r.height() >= (int) DisplayUtil.dp2px(a, 48));
                    }
                }
            });
        }
    }

    // 横屏每行四列，扩大链接按钮后仍应展示完整标题并能区分工具。
    private static void checkToolTitles(MainActivity a) {
        RecyclerView tools = a.findViewById(R.id.toolList);
        assertTrue(tools.getChildCount() > 0);
        for (int i = 0; i < tools.getChildCount(); i++) {
            View tool = tools.getChildAt(i);
            TextView title = tool.findViewById(R.id.title);
            View link = tool.findViewById(R.id.link);
            if (link.getVisibility() != View.VISIBLE) continue;
            assertEquals(a.getString(R.string.control_tool_link_named, title.getText()),
                    link.createAccessibilityNodeInfo().getContentDescription());
            int lastLine = title.getLineCount() - 1;
            assertTrue(lastLine >= 0);
            assertEquals(title.getText().toString(), 0, title.getLayout().getEllipsisCount(lastLine));
        }
    }

    // 只对显式请求的回归场景截取模拟器画面。
    private void capture(String name) throws Exception {
        ins.waitForIdleSync();
        SystemClock.sleep(550);
        if (!InstrumentationRegistry.getArguments().containsKey("controlShots")) return;
        Bitmap image = ins.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).takeScreenshot();
        try (var out = new FileOutputStream(new File(app.getExternalFilesDir(null), name + ".png"))) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally {
            image.recycle();
        }
    }

    private void await(BooleanSupplier ready) {
        long end = SystemClock.uptimeMillis() + 8000;
        while (SystemClock.uptimeMillis() < end) {
            if (ready.getAsBoolean()) return;
            SystemClock.sleep(100);
        }
        fail("等待页面就绪超时");
    }

    // 从三个主页进入临时蓝图，只切换编辑状态，不运行任务。
    @Test public void homeAndBlueprintStates() throws Exception {
        var automation = ins.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        try (var stream = new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
                "am start -W -n " + app.getPackageName() + "/" + MainActivity.class.getName()))) {
            stream.readAllBytes();
        }
        await(() -> app.getActivity() != null && MainActivity.navController() != null);
        if (InstrumentationRegistry.getArguments().containsKey("controlLand")) {
            ins.runOnMainSync(() -> app.getActivity().setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            await(() -> app.getActivity().getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
        }
        Task task = new Task();
        task.setTitle("操作示例");
        ManualStartAction start = new ManualStartAction();
        start.setPos(6, 3);
        task.addAction(start);
        task.save();
        try {
            MainActivity a = app.getActivity();
            for (int tab : new int[]{R.id.tool, R.id.setting, R.id.task}) {
                ins.runOnMainSync(() -> ((BottomNavigationView) a.findViewById(R.id.menuView)).setSelectedItemId(tab));
                capture(tab == R.id.tool ? "controls-tools" : tab == R.id.setting ? "controls-settings" : "controls-tasks");
                if (tab == R.id.tool) ins.runOnMainSync(() -> checkToolTitles(a));
            }
            ins.runOnMainSync(() -> MainActivity.openBlueprint(task.getId()));
            await(() -> {
                CardLayoutView layout = a.findViewById(R.id.cardLayout);
                return layout != null && layout.isLoaded() && task.equals(layout.getTask());
            });
            ins.waitForIdleSync();
            ins.runOnMainSync(() -> {
                MaterialButton aux = a.findViewById(R.id.auxButton);
                if (!aux.isChecked()) aux.performClick();
            });
            capture("controls-blueprint");
            View canvas = a.findViewById(R.id.cardLayout);
            BlueprintIconButton lock = canvas.findViewById(R.id.lockButton);
            BlueprintIconButton remove = canvas.findViewById(R.id.removeButton);
            SteeringWheelView wheel = (SteeringWheelView) ((ViewGroup) a.findViewById(R.id.steeringWheelHost)).getChildAt(0);
            ins.runOnMainSync(() -> {
                label(lock, R.string.control_lock_card);
                lock.performClick();
                label(lock, R.string.control_unlock_card);
                assertTrue(lock.createAccessibilityNodeInfo().isChecked());
                lock.performClick();
                label(lock, R.string.control_lock_card);
                remove.performClick();
                label(remove, R.string.control_confirm_delete);
                wheel.performClick();
                touch(wheel, MotionEvent.ACTION_DOWN, wheel.getWidth() / 2, wheel.getHeight() / 5);
                assertTrue(wheel.isPressed());
            });
            capture("controls-confirm");
            ins.runOnMainSync(() -> touch(wheel, MotionEvent.ACTION_CANCEL, 0, 0));
            SystemClock.sleep(1600);
            ins.runOnMainSync(() -> {
                label(remove, R.string.control_remove_card);
                assertFalse(remove.isChecked());
                CardLayoutView layout = (CardLayoutView) canvas;
                layout.addSelectedCard(layout.getTask().getActions().get(0));
                MaterialButton delete = a.findViewById(R.id.floatingToolBar).findViewById(R.id.deleteButton);
                CharSequence initial = delete.getContentDescription();
                delete.performClick();
                assertTrue(delete.isChecked());
                assertNotEquals(initial, delete.getContentDescription());
                layout.cleanSelectedCards();
                assertFalse(delete.isChecked());
                assertEquals(initial, delete.getContentDescription());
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
