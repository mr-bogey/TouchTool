package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.system.GetTimeAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.undo.BlueprintUndoManager;

@RunWith(AndroidJUnit4.class)
public class PinLinkGestureDeviceTest {
    private CardLayoutView layout;
    private ActionCard source, target;
    private PinView hour, timestamp, input;
    private long down;

    // 真正的蓝图和两张获取时间卡片，只在内存中操作。
    @Before
    public void prepare() {
        main(() -> {
            Context context = new ContextThemeWrapper(MainApplication.getInstance(), R.style.Theme_TouchTool);
            layout = new CardLayoutView(context, null);
            layout.setTask(new Task());
            layout.setEditable(true);
            source = addTime(0);
            target = addTime(36);
            hour = pin(source, R.string.get_time_action_hour);
            timestamp = pin(source, R.string.get_time_action_timestamp);
            input = pin(target, R.string.get_time_action_in_timestamp);
            arrange();
        });
    }

    private ActionCard addTime(int y) {
        Action action = new GetTimeAction();
        action.setPos(0, y);
        action.setExpandType(Action.ExpandType.FULL);
        ActionCard card = layout.addCard(action);
        card.animate().cancel();
        card.setAlpha(1);
        return card;
    }

    // 模拟同一帧的测量和排版。
    private void arrange() {
        layout.measure(View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(4200, View.MeasureSpec.EXACTLY));
        layout.layout(0, 0, 2400, 4200);
        layout.updateCardsPos();
    }

    private static PinView pin(ActionCard card, int title) {
        return card.getPinViews().values().stream().filter(v -> v.getPin().getTitleId() == title).findFirst().orElseThrow();
    }

    private static void main(Runnable step) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(step);
    }

    // 使用真实热区中心发送触摸事件。
    private void touch(int action, PinView pin) {
        RectF box = new RectF();
        pin.getCard().getPinHitArea(pin, box);
        touch(action, pin.getCard().getX() + box.centerX(), pin.getCard().getY() + box.centerY());
    }

    private void touch(int action, float x, float y) {
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) down = now;
        MotionEvent event = MotionEvent.obtain(down, now, action, x, y, 0);
        layout.dispatchTouchEvent(event);
        event.recycle();
    }

    @Test
    public void dropOnCollapsedCardDoesNotPickFirstPin() {
        main(() -> {
            source.setExpandType(Action.ExpandType.NONE);
            arrange();
            touch(MotionEvent.ACTION_DOWN, input);
            touch(MotionEvent.ACTION_MOVE, source.getX() + 40, source.getY() + 40);
            touch(MotionEvent.ACTION_UP, source.getX() + 40, source.getY() + 40);
            assertFalse(input.getPin().isLinked());
            assertFalse(hour.getPin().isLinked());
        });
    }

    @Test
    public void wrongDirectionAndLockedCardDoNotRedirect() {
        main(() -> {
            PinView otherInput = pin(source, R.string.get_time_action_in_timestamp);
            touch(MotionEvent.ACTION_DOWN, input);
            touch(MotionEvent.ACTION_MOVE, otherInput);
            touch(MotionEvent.ACTION_UP, otherInput);
            assertFalse(input.getPin().isLinked());
            source.getAction().setLocked(true);
            touch(MotionEvent.ACTION_DOWN, input);
            touch(MotionEvent.ACTION_MOVE, timestamp);
            touch(MotionEvent.ACTION_UP, timestamp);
            assertFalse(input.getPin().isLinked());
        });
    }

    @Test
    public void movingCollapsedLinkKeepsBothRowsUntilDrop() {
        main(() -> {
            touch(MotionEvent.ACTION_DOWN, input);
            touch(MotionEvent.ACTION_MOVE, timestamp);
            touch(MotionEvent.ACTION_UP, timestamp);
            assertSame(timestamp.getPin(), input.getPin().getLinkedPin(layout.getTask()));
            source.setExpandType(Action.ExpandType.NONE);
            target.setExpandType(Action.ExpandType.NONE);
            arrange();
            touch(MotionEvent.ACTION_DOWN, timestamp);
        });
        SystemClock.sleep(410);
        main(() -> {
            arrange();
            assertEquals(View.VISIBLE, timestamp.getVisibility());
            assertEquals(View.VISIBLE, input.getVisibility());
            touch(MotionEvent.ACTION_CANCEL, timestamp);
            assertSame(timestamp.getPin(), input.getPin().getLinkedPin(layout.getTask()));
        });
    }

    @Test
    public void moveBranchesAndUndo() {
        BlueprintUndoManager undo = new BlueprintUndoManager();
        main(() -> {
            ActionCard other = addTime(72);
            timestamp.getPin().mutualAddLink(layout.getTask(), input.getPin());
            timestamp.getPin().mutualAddLink(layout.getTask(), pin(other, R.string.get_time_action_in_timestamp).getPin());
            layout.setUndoManager(undo);
            arrange();
            touch(MotionEvent.ACTION_DOWN, timestamp);
        });
        SystemClock.sleep(410);
        main(() -> {
            touch(MotionEvent.ACTION_MOVE, hour);
            touch(MotionEvent.ACTION_UP, hour);
            assertFalse(timestamp.getPin().isLinked());
            assertEquals(2, hour.getPin().getLinks().size());
            assertSame(hour.getPin(), input.getPin().getLinkedPin(layout.getTask()));
            assertTrue(undo.undo());
            assertEquals(2, timestamp.getPin().getLinks().size());
            assertFalse(hour.getPin().isLinked());
            assertTrue(undo.redo());
            assertEquals(2, hour.getPin().getLinks().size());
        });
    }

    @Test
    public void offscreenLinkChangeReflowsFirstAndLastRow() {
        main(() -> {
            timestamp.getPin().mutualAddLink(layout.getTask(), input.getPin());
            source.findViewById(R.id.expandButton).performClick();
            arrange();
            assertEquals(View.GONE, hour.getVisibility());
            source.setNeedDraw(false);
            ActionCard other = addTime(72);
            hour.getPin().mutualAddLink(layout.getTask(), pin(other, R.string.get_time_action_in_timestamp).getPin());
            source.measure(0, 0);
            source.layout(0, 0, source.getMeasuredWidth(), source.getMeasuredHeight());
            source.setNeedDraw(true);
            arrange();
            RectF first = hour.getAreaInCard(new RectF());
            RectF last = timestamp.getAreaInCard(new RectF());
            assertFalse(first.isEmpty());
            assertFalse(last.isEmpty());
            assertTrue(first + " / " + last, first.bottom <= last.top);
            if (InstrumentationRegistry.getArguments().containsKey("pinLinkDocs")) capture();
        });
    }

    // 保留真机卡片的原始渲染，供文档标注。
    private void capture() {
        hour.refreshPin();
        timestamp.refreshPin();
        Bitmap clip = Bitmap.createBitmap(source.getWidth(), source.getHeight(), Bitmap.Config.ARGB_8888);
        source.draw(new Canvas(clip));
        File file = new File(source.getContext().getCacheDir(), "pin-collapsed-links.png");
        try (var out = new FileOutputStream(file)) {
            assertTrue(clip.compress(Bitmap.CompressFormat.PNG, 100, out));
        } catch (IOException e) {
            throw new AssertionError(e);
        } finally {
            clip.recycle();
        }
    }
}
