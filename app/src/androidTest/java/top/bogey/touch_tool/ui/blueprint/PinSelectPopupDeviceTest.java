package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.CheckedTextView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.image.FindImageAction;
import top.bogey.touch_tool.bean.action.node.GetNodeInfoAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.ViewBlueprintBinding;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.selecter.multi_select.MultiSelectPopup;
import top.bogey.touch_tool.utils.DisplayUtil;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 29)
public class PinSelectPopupDeviceTest {
    private final Instrumentation ins = InstrumentationRegistry.getInstrumentation();

    // 使用蓝图所在的主窗口，保持导航和选中工具条的宿主有效。
    private MainActivity openMain(UiAutomation automation) throws IOException {
        String component = ins.getTargetContext().getPackageName() + "/" + MainActivity.class.getName();
        try (var result = new ParcelFileDescriptor.AutoCloseInputStream(
                automation.executeShellCommand("am start -W -n " + component))) {
            result.readAllBytes();
        }
        ins.waitForIdleSync();
        MainActivity activity = MainApplication.getInstance().getActivity();
        assertNotNull(activity);
        if (InstrumentationRegistry.getArguments().containsKey("pinLandscape")) {
            step(() -> activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            assertEquals(Configuration.ORIENTATION_LANDSCAPE, activity.getResources().getConfiguration().orientation);
        }
        return activity;
    }

    // 临时挂载真实识别图片卡片，验证列表选中、过滤和复用，不写入任务库。
    @Test
    public void selectionFollowsCardTheme() throws IOException {
        UiAutomation automation = ins.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        MainActivity activity = openMain(automation);
        Task task = new Task();
        FindImageAction action = new FindImageAction();
        task.addAction(action);
        action.setExpandType(Action.ExpandType.FULL);
        Pin mode = pin(action, R.string.vision_mode);
        Pin scales = pin(action, R.string.vision_scales);
        PinMultiSelect values = scales.getValue();
        int primary = DisplayUtil.getAttrColor(activity, androidx.appcompat.R.attr.colorPrimary);
        int selectedText = DisplayUtil.getAttrColor(activity, com.google.android.material.R.attr.colorOnSecondaryContainer);
        int selectedRow = DisplayUtil.getAttrColor(activity, com.google.android.material.R.attr.colorSecondaryContainer);
        int normalText = DisplayUtil.getAttrColor(activity, com.google.android.material.R.attr.colorOnSurface);
        FrameLayout host = new FrameLayout(activity);
        try {
            step(() -> {
                ActionCard card = new CardFactory().create(activity, task, action);
                host.setBackgroundColor(DisplayUtil.getAttrColor(activity, com.google.android.material.R.attr.colorSurface));
                host.addView(card, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
                activity.addContentView(host, new ViewGroup.LayoutParams(-1, -1));
            });
            ActionCard card = (ActionCard) host.getChildAt(0);
            MaterialButton spinner = card.getPinView(mode.getId()).findViewById(R.id.spinner);
            step(() -> {
                assertEquals(primary, spinner.getCurrentTextColor());
                assertEquals(primary, spinner.getIconTint().getDefaultColor());
                spinner.performClick();
            });
            capture(automation, R.id.choiceMenuItem, "pin-select");
            step(() -> {
                CheckedTextView first = popup(R.id.choiceMenuItem);
                ListView list = (ListView) first.getParent();
                assertTrue(first.isChecked());
                assertTrue(first.getHeight() >= (int) DisplayUtil.dp2px(activity, 48));
                assertEquals(selectedText, first.getCurrentTextColor());
                assertEquals(normalText, ((TextView) list.getChildAt(1)).getCurrentTextColor());
                list.setSelection(6);
            });
            step(() -> {
                ListView list = (ListView) popup(R.id.choiceMenuItem).getParent();
                View last = list.getChildAt(6 - list.getFirstVisiblePosition());
                assertNotNull(last);
                list.performItemClick(last, 6, 6);
            });
            step(() -> {
                assertEquals(6, mode.getValue(PinSingleSelect.class).getIndex());
                MaterialButton pick = card.getPinView(scales.getId()).findViewById(R.id.pickButton);
                assertEquals(primary, pick.getIconTint().getDefaultColor());
                pick.performClick();
            });
            View menu = popup(R.id.selectionBox).getRootView();
            int width = menu.getWidth();
            int height = menu.getHeight();
            step(() -> {
                RecyclerView list = popup(R.id.selectionBox);
                assertTrue(width <= DisplayUtil.dp2px(activity, 224));
                assertEquals(5, list.getAdapter().getItemCount());
                if (activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT) {
                    assertEquals(5, list.getChildCount());
                    assertTrue(list.getChildAt(4).getBottom() <= list.getHeight());
                    assertFalse(list.canScrollVertically(1));
                } else {
                    assertTrue(list.getHeight() >= list.getChildAt(0).getHeight());
                    assertTrue(list.canScrollVertically(1) || list.getChildCount() == 5);
                }
                assertFalse(popup(R.id.clearButton).isShown());
                list.getChildAt(0).performClick();
            });
            capture(automation, R.id.selectionBox, "pin-select-multiple");
            step(() -> {
                RecyclerView list = popup(R.id.selectionBox);
                assertEquals(height, menu.getHeight());
                assertTrue(popup(R.id.clearButton).isShown());
                MaterialCardView row = (MaterialCardView) list.getChildAt(0);
                assertTrue(row.isChecked());
                assertTrue(row.getHeight() >= (int) DisplayUtil.dp2px(activity, 48));
                assertEquals(selectedRow, row.getCardBackgroundColor().getColorForState(row.getDrawableState(), 0));
                assertEquals(selectedText, ((TextView) row.findViewById(R.id.title)).getCurrentTextColor());
                assertEquals(1, values.size());
                ((EditText) popup(R.id.searchEdit)).setText(values.getSelectObjects().get(1).title());
            });
            step(() -> {
                RecyclerView list = popup(R.id.selectionBox);
                assertEquals(width, menu.getWidth());
                assertTrue(menu.getHeight() < height);
                assertEquals(normalText, ((TextView) list.getChildAt(0).findViewById(R.id.title)).getCurrentTextColor());
                popup(R.id.clearButton).performClick();
                assertEquals(0, values.size());
            });
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            ins.waitForIdleSync();

            // 显示类型也可在同一个浮层连续勾选。
            PinMultiSelect types = pin(new GetNodeInfoAction(), R.string.get_node_info_action_show_types).getValue();
            step(() -> MultiSelectPopup.show(activity, types, spinner, () -> {}));
            step(() -> {
                RecyclerView list = popup(R.id.selectionBox);
                list.getChildAt(0).performClick();
                list.getChildAt(1).performClick();
                assertEquals(2, types.size());
            });
            capture(automation, R.id.selectionBox, "pin-multiselect");
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            ins.waitForIdleSync();

            // 给临时卡片补一个超长选项，验证宽度上限和第六行滚动。
            values.addSelectObject(new PinMultiSelect.MultiSelectObject("用于测试多选浮层宽度上限的超长选项名称", "", 999));
            step(() -> MultiSelectPopup.show(activity, values, spinner, () -> {}));
            step(() -> {
                RecyclerView list = popup(R.id.selectionBox);
                assertTrue(list.getRootView().getWidth() <= DisplayUtil.dp2px(activity, 224));
                assertTrue(list.canScrollVertically(1));
                list.scrollToPosition(5);
            });
            step(() -> {
                RecyclerView list = popup(R.id.selectionBox);
                assertNotNull(list.findViewHolderForAdapterPosition(5));
            });
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        } finally {
            ins.runOnMainSync(() -> {
                if (host.getParent() instanceof ViewGroup parent) parent.removeView(host);
            });
        }
    }

    // 用两条真实连线验证长分支换行、取消、定位与跳回，临时任务不落库。
    @Test public void branchChoiceKeepsLinks() throws Exception {
        var automation = ins.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        var task = new Task();
        var target = new DelayAction();
        target.setPos(4, 65);
        task.addAction(target);
        int y = 8;
        for (String title : new String[]{"等待页面加载完成后继续执行下一步操作", "等待动画结束"}) {
            var action = new DelayAction();
            task.addAction(action);
            action.setPos(4, y);
            y += 28;
            action.getOutPin().setTitle(title);
            action.getOutPin().mutualAddLink(task, target.getInPin());
        }
        MainActivity activity = openMain(automation);
        FrameLayout host = new FrameLayout(activity);
        try {
            step(() -> {
                host.setBackgroundColor(DisplayUtil.getAttrColor(activity, com.google.android.material.R.attr.colorSurface));
                var binding = ViewBlueprintBinding.inflate(activity.getLayoutInflater(), host, true);
                activity.addContentView(host, new ViewGroup.LayoutParams(-1, -1));
                binding.cardLayout.setJumpBackButton(binding.jumpBackButton);
                binding.cardLayout.setTask(task);
                binding.steeringWheelHost.addView(new SteeringWheelView(activity));
                binding.steeringWheelBox.setVisibility(View.VISIBLE);
            });
            CardLayoutView canvas = host.findViewById(R.id.cardLayout);
            var focus = CardLayoutView.class.getDeclaredMethod("focusPinLink", PinView.class);
            focus.setAccessible(true);
            Runnable open = () -> {
                var card = canvas.getActionCard(target);
                assertNotNull(card);
                try {
                    focus.invoke(canvas, card.getPinView(target.getInPin().getId()));
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            };
            step(open);
            capture(automation, R.id.branchLabel, "pin-branches");
            step(() -> {
                TextView first = popup(R.id.branchLabel);
                ListView list = (ListView) first.getParent();
                assertEquals(2, list.getCount());
                for (int i = 0; i < 2; i++) {
                    TextView row = (TextView) list.getChildAt(i);
                    assertTrue(row.getText().toString().startsWith((i + 1) + ". "));
                    assertTrue(row.getHeight() >= (int) DisplayUtil.dp2px(canvas.getContext(), 48));
                    assertEquals(0, row.getLayout().getEllipsisCount(row.getLineCount() - 1));
                }
                popup(android.R.id.button2).performClick();
            });
            assertFalse(popup(R.id.jumpBackButton).isShown());
            step(open);
            step(() -> {
                ListView list = (ListView) popup(R.id.branchLabel).getParent();
                list.performItemClick(list.getChildAt(1), 1, 1);
            });
            step(() -> {
                assertTrue(popup(R.id.jumpBackButton).isShown());
                canvas.jumpBack();
                assertFalse(popup(R.id.jumpBackButton).isShown());
                assertEquals(2, target.getInPin().getLinks().size());
            });
            capture(automation, R.id.steeringWheelHost, "pin-steering");
        } finally {
            ins.runOnMainSync(() -> {
                if (host.getParent() instanceof ViewGroup parent) parent.removeView(host);
            });
        }
    }

    // 按标题定位，避免依赖针脚顺序。
    private static Pin pin(Action action, int title) {
        return action.getPins().stream().filter(p -> p.getTitleId() == title).findFirst().orElseThrow();
    }

    // 从当前进程的弹出窗口查找控件。
    private static <T extends View> T popup(int id) {
        return WindowInspector.getGlobalWindowViews().stream().map(v -> v.<T>findViewById(id))
                .filter(java.util.Objects::nonNull).findFirst().orElseThrow();
    }

    // 等待浮层布局和列表换行动画完成。
    private void step(Runnable action) {
        ins.runOnMainSync(action);
        ins.waitForIdleSync();
        SystemClock.sleep(350);
    }

    // 仅在生成文档时保留浮层所在区域。
    private void capture(UiAutomation automation, int id, String name) throws IOException {
        if (!InstrumentationRegistry.getArguments().containsKey("pinSelectDocs")) return;
        View root = popup(id).getRootView();
        int[] pos = new int[2];
        root.getLocationOnScreen(pos);
        Bitmap screen = automation.takeScreenshot();
        Bitmap clip = Bitmap.createBitmap(screen, pos[0], pos[1], root.getWidth(), root.getHeight());
        try (var out = new FileOutputStream(new File(ins.getTargetContext().getCacheDir(), name + ".png"))) {
            assertTrue(clip.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally {
            clip.recycle();
            screen.recycle();
        }
    }
}
