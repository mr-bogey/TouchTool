package top.bogey.touch_tool.bean.action;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.RectF;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.CardFactory;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;

// 逐个挂载全部注册卡片，检查针脚反射、显隐与热区。
@RunWith(AndroidJUnit4.class)
public class AllCardsMountDeviceTest {
    // 与 ActionInfoContractTest 同一份非卡片动作豁免表
    private static final Set<ActionType> NON_CARD_TYPES = Set.of(
            ActionType.INNER_START,
            ActionType.GET_VARIABLE,
            ActionType.SET_VARIABLE,
            ActionType.GET_OR_SET_VARIABLE
    );

    @Test
    public void everyCardMountsOnDevice() {
        assertNotNull(ApplicationProvider.getApplicationContext());
        assertNotNull(MainApplication.getInstance());
        List<String> problems = new ArrayList<>();

        // 卡片构造里有动画/RecyclerView，必须在有 Looper 的主线程建卡，否则会抛「Animators may only be run on Looper threads」
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context context = new ContextThemeWrapper(MainApplication.getInstance(), R.style.Theme_TouchTool);
            Task task = new Task();
            task.setTitle("all-cards-mount-test");
            CardFactory factory = new CardFactory();

            for (ActionType type : ActionType.values()) {
                if (NON_CARD_TYPES.contains(type)) continue;
                ActionInfo info = ActionInfo.getActionInfo(type);
                if (info == null) {
                    problems.add(type + " 未注册 ActionInfo");
                    continue;
                }
                Action action = info.newInstance();
                if (action == null) {
                    problems.add(type + " 实例化为 null");
                    continue;
                }
                task.addAction(action);
                try {
                    ActionCard card = factory.create(context, task, action);
                    if (card == null) problems.add(type + " 建卡返回 null");
                    else checkPinRows(card, problems);
                } catch (Throwable e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    problems.add(type + " 建卡异常：" + cause.getClass().getSimpleName() + " " + cause.getMessage());
                }
            }
        });

        assertTrue(problems.toString(), problems.isEmpty());
    }

    // 反复收起和展开同一张卡，检查各方向可见针脚的中心是否仍命中自己。
    private static void checkPinRows(ActionCard card, List<String> problems) {
        for (Action.ExpandType state : List.of(Action.ExpandType.FULL, Action.ExpandType.NONE,
                Action.ExpandType.HALF, Action.ExpandType.FULL)) {
            card.setExpandType(state);
            checkLayout(card, problems);
        }

        // 临时实例模拟存档中的已连线标志，不执行动作或写入任务库。
        card.setExpandType(Action.ExpandType.NONE);
        checkLayout(card, problems);
        card.setNeedDraw(false);
        for (Pin pin : card.getAction().getPins()) {
            if (!pin.linkAble(card.getTask()) || !pin.showAble(card.getTask())) continue;
            pin.directAddLink(new Pin(pin.getValue(), !pin.isOut()));
        }
        card.setExpandType(Action.ExpandType.NONE);
        checkLayout(card, problems);
    }

    private static void checkLayout(ActionCard card, List<String> problems) {
        card.measure(0, 0);
        card.layout(0, 0, card.getMeasuredWidth(), card.getMeasuredHeight());
        RectF hit = new RectF();
        for (PinView view : card.getPinViews().values()) {
            if (!view.getPin().linkAble(card.getTask())) continue;
            card.getPinHitArea(view, hit);
            String name = card.getAction().getType() + " " + card.getAction().getExpandType() + " " + view.getPin().getTitle();
            if (view.getVisibility() != View.VISIBLE) {
                if (!hit.isEmpty()) problems.add(name + " 隐藏时仍可命中");
                if (view.getPin().isLinked()) problems.add(name + " 连线后未显示");
            } else if (hit.isEmpty() || card.getLinkAblePinView(hit.centerX(), hit.centerY()) != view) {
                problems.add(name + " 热区缺失或重叠");
            }
        }
    }
}
