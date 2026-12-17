package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.*;
import static top.bogey.touch_tool.ui.blueprint.CanvasDeviceTest.*;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.FrameLayout;
import android.view.Gravity;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.filters.SdkSuppress;

import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;

import org.junit.Test;

import java.io.StringReader;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.tool.log.LogFloatView;
import top.bogey.touch_tool.ui.tool.log.LogFloatViewAdapter;
import top.bogey.touch_tool.utils.thread.BranchMonitor;

/** 用同一张实际卡片交叉核对蓝图、日志、执行角标与代码编辑器的定位。 */
@SdkSuppress(minSdkVersion = 29)
public class CanvasEntryDeviceTest {
    private static final String MARK = "回到这张延时卡";

    private static View visible(int id) {
        for (View root : WindowInspector.getGlobalWindowViews()) {
            View child = root.findViewById(id);
            if (child != null && child.isShown()) return child;
        }
        return null;
    }

    // 系统对话框的条目列表使用私有布局 id，按可见项和本次任务的精确数量匹配。
    private static ListView picker(View view, int size) {
        if (view instanceof ListView list && list.isShown() && list.getCount() == size
                && list.getChildCount() >= 2) return list;
        if (view instanceof ViewGroup parent) {
            for (int i = 0; i < parent.getChildCount(); i++) {
                ListView found = picker(parent.getChildAt(i), size);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static ListView picker(int size) {
        for (View root : WindowInspector.getGlobalWindowViews()) {
            ListView list = picker(root, size);
            if (list != null) return list;
        }
        return null;
    }

    // 从真实任务菜单选择按坐标排序的第二张卡。首卡的连线也含目标 id，必须跳过该引用。
    private static void checkCode(Activity activity, Task task, String id) throws Exception {
        // 任务列表与蓝图顶栏共用 moreButton id。页面切换时仅从已恢复的蓝图根视图取按钮。
        await(() -> activity.hasWindowFocus() && MainActivity.getCurrentFragment() instanceof BlueprintView blueprint
                && blueprint.isResumed() && blueprint.requireView().findViewById(R.id.moreButton).isShown());
        ui(() -> {
            assertTrue(MainActivity.getCurrentFragment().requireView().findViewById(R.id.moreButton).performClick());
            return null;
        });
        await(() -> visible(R.id.rowTaskCardCode) != null);
        ui(() -> visible(R.id.rowTaskCardCode).performClick());
        int count = task.getActions().size();
        await(() -> picker(count) != null);
        ui(() -> {
            ListView list = picker(count);
            assertEquals(0, list.getFirstVisiblePosition());
            assertTrue(list.performItemClick(list.getChildAt(1), 1, list.getItemIdAtPosition(1)));
            return null;
        });
        await(() -> visible(R.id.codeEdit) instanceof EditText text && text.getSelectionStart() > 0);
        ui(() -> {
            EditText edit = (EditText) visible(R.id.codeEdit);
            String text = edit.getText().toString();
            int start = edit.getSelectionStart();
            assertEquals('{', text.charAt(start));
            assertTrue(text.indexOf(id) >= 0 && text.indexOf(id) < start);
            var doc = JsonParser.parseReader(new JsonReader(new StringReader(text.substring(start)))).getAsJsonObject();
            assertEquals(id, doc.get("id").getAsString());
            assertEquals(MARK, doc.get("description").getAsString());
            visible(R.id.codeClose).performClick();
            return null;
        });
        await(() -> visible(R.id.codeEdit) == null);
    }

    // 绑定日志窗口用的真实列表行。不申请悬浮权限，不运行外部任务。
    private static void clickLog(Activity activity, Task snapshot, Action executed) throws Exception {
        LogSaver saver = LogSaver.getInstance();
        LogInfo entry = new LogInfo(new ActionLog(1, snapshot, executed, true));
        saver.append(snapshot.getId(), entry, null, true);
        saver.finish(snapshot.getId(), entry);
        var panel = ui(() -> {
            var view = new LogFloatView(activity, snapshot);
            activity.addContentView(view, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            return view;
        });
        try {
            await(() -> panel.findViewById(R.id.gotoButton) != null
                    && panel.findViewById(R.id.gotoButton).isShown());
            ui(() -> {
                RecyclerView list = panel.findViewById(R.id.recyclerView);
                LogFloatViewAdapter adapter = (LogFloatViewAdapter) list.getAdapter();
                assertEquals(1, adapter.getItemCount());
                assertTrue(panel.findViewById(R.id.gotoButton).performClick());
                return null;
            });
        } finally {
            ui(() -> {
                ((ViewGroup) panel.getParent()).removeView(panel);
                return null;
            });
        }
    }

    private static Bitmap corner(ActionCard card) {
        Bitmap result = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(result);
        canvas.translate(120 - card.getWidth(), 0);
        card.draw(canvas);
        return result;
    }

    // 使用执行副本的 id 在实际选中的编辑器上触发运行通知并核验角标像素。
    private static void checkBadge(ActionCard card, Action executed) throws Exception {
        var running = ActionCard.class.getDeclaredField("runningCount");
        running.setAccessible(true);
        await(() -> card.isAttachedToWindow() && card.isNeedDraw() && card.getWidth() > 0);
        Bitmap idle = ui(() -> corner(card));
        BranchMonitor.addRunning(executed.getId());
        try {
            await(() -> running.getInt(card) == 1);
            Bitmap active = ui(() -> corner(card));
            assertFalse(idle.sameAs(active));
            active.recycle();
        } finally {
            BranchMonitor.removeRunning(executed.getId());
        }
        await(() -> running.getInt(card) == 0);
        Bitmap restored = ui(() -> corner(card));
        assertTrue(idle.sameAs(restored));
        idle.recycle();
        restored.recycle();
    }

    @Test public void searchLogBadgeAndCode() throws Exception {
        Activity activity = Bench.foreground(false);
        Task task = Bench.chain(99, false);
        task.setTitle("蓝图定位回归");
        task.getActions().get(0).setPos(0, 0);
        for (int i = 1; i < task.getActions().size(); i++) task.getActions().get(i).setPos(300, i * 36);
        Action target = task.getActions().get(1);
        target.setDescription(MARK);
        String id = target.getId();
        Task snapshot = task.copy();
        Action executed = snapshot.getAction(id);
        assertNotSame(target, executed);
        TaskSaver saver = TaskSaver.getInstance();
        saver.saveTask(task);
        try {
            ui(() -> {
                MainActivity.openBlueprint(task.getId());
                return null;
            });
            await(() -> activity.findViewById(R.id.cardLayout) instanceof CardLayoutView view
                    && view.isLoaded() && task.equals(view.getTask())
                    && MainActivity.getCurrentFragment() instanceof BlueprintView blueprint && blueprint.isResumed());
            CardLayoutView layout = ui(() -> activity.findViewById(R.id.cardLayout));
            Action editing = ui(() -> layout.getTask().getAction(id));
            ui(() -> {
                assertNull(find(layout, editing));
                MainActivity.getCurrentFragment().requireView().findViewById(R.id.searchButton).performClick();
                return null;
            });
            await(() -> visible(R.id.searchEdit) != null);
            ui(() -> {
                ((EditText) visible(R.id.searchEdit)).setText(MARK);
                assertTrue(visible(R.id.nextButton).performClick());
                return null;
            });
            await(() -> layout.getSelectedActions().equals(List.of(editing)));
            ui(() -> {
                assertSame(editing, layout.getSelectedActions().get(0));
                MainActivity.getCurrentFragment().requireView().findViewById(R.id.searchButton).performClick();
                layout.cleanSelectedCards();
                assertTrue(layout.getSelectedActions().isEmpty());
                return null;
            });
            clickLog(activity, snapshot, executed);
            await(() -> layout.getSelectedActions().equals(List.of(editing)));
            ActionCard card = ui(() -> {
                assertSame(editing, layout.getSelectedActions().get(0));
                var selected = layout.getActionCard(editing);
                assertSame(editing, selected.getAction());
                return selected;
            });
            checkBadge(card, executed);
            checkCode(activity, task, id);
            assertEquals(MARK, editing.getDescription());
        } finally {
            ui(() -> {
                View close = visible(R.id.codeClose);
                if (close != null) close.performClick();
                if (MainActivity.getCurrentFragment() instanceof BlueprintView) MainActivity.navController().popBackStack();
                return null;
            });
            try {
                await(() -> activity.findViewById(R.id.cardLayout) == null);
            } finally {
                LogSaver.getInstance().clearLog(task.getId());
                saver.removeTask(task.getId());
            }
        }
    }
}
