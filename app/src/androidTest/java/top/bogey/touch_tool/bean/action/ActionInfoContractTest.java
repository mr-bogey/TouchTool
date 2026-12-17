package top.bogey.touch_tool.bean.action;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.point.GestureAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.GsonUtil;

// 真机实例化契约测试（G13）：ActionInfo 的构造器要读 MainApplication 资源，JVM 单测覆盖不到，
// 这里在真机上遍历所有动作类型，断言能经 ActionInfo 完整实例化出动作与卡片类
@RunWith(AndroidJUnit4.class)
public class ActionInfoContractTest {
    // 与 JVM 的 ActionContractTest 同一份豁免表：非卡片动作由父动作/变量带参创建，无参构造会失败
    private static final Set<ActionType> NON_CARD_TYPES = Set.of(
            ActionType.INNER_START,
            ActionType.GET_VARIABLE,
            ActionType.SET_VARIABLE,
            ActionType.GET_OR_SET_VARIABLE
    );

    @Test
    public void everyActionTypeInstantiatesOnDevice() {
        // 确保 MainApplication 已初始化：ActionInfo 构造器里读的资源来自它
        assertNotNull(ApplicationProvider.getApplicationContext());
        assertNotNull(MainApplication.getInstance());

        List<String> problems = new ArrayList<>();
        for (ActionType type : ActionType.values()) {
            if (NON_CARD_TYPES.contains(type)) continue;

            ActionInfo info = ActionInfo.getActionInfo(type);
            if (info == null) {
                problems.add(type + " 没有在 ActionInfo 注册");
                continue;
            }

            Action action = info.getAction();
            if (action == null) {
                problems.add(type + " 经 ActionInfo 实例化失败（getAction 为 null）");
                continue;
            }
            if (action.getClass() != info.getClazz()) {
                problems.add(type + " 实例类 " + action.getClass().getName() + " 与注册类 " + info.getClazz().getName() + " 不一致");
            }
            if (info.getCardClass() == null) {
                problems.add(type + " 卡片类为空");
            }
            // 标题必须能取到：卡片选择器里没有标题的卡片只剩图标
            if (info.getTitle().isEmpty()) {
                problems.add(type + " 标题为空");
            }
        }

        assertTrue("真机实例化契约不满足：\n" + String.join("\n", problems), problems.isEmpty());
    }

    // 旧存档缺一张卡时，两端断开，其他连线仍可保存和加载。
    @Test
    public void skipsMissingActionWithoutJoiningItsNeighbors() {
        Task task = new Task();
        GestureAction first = new GestureAction();
        GestureAction missing = new GestureAction();
        GestureAction next = new GestureAction();
        GestureAction last = new GestureAction();
        for (Action action : List.of(first, missing, next, last)) task.addAction(action);
        first.getOutPin().mutualAddLink(task, missing.getInPin());
        missing.getOutPin().mutualAddLink(task, next.getInPin());
        next.getOutPin().mutualAddLink(task, last.getInPin());

        JsonObject json = JsonParser.parseString(GsonUtil.toJson(task)).getAsJsonObject();
        json.getAsJsonObject("actionManager").getAsJsonArray("actions").get(1)
                .getAsJsonObject().addProperty("type", "REMOVED_ACTION");
        Task restored = new Task(json);
        assertEquals(3, restored.getActions().size());
        assertTrue(((GestureAction) restored.getAction(first.getId())).getOutPin().getLinks().isEmpty());
        GestureAction remaining = (GestureAction) restored.getAction(next.getId());
        assertTrue(remaining.getInPin().getLinks().isEmpty());
        assertEquals(last.getInPin().getId(), remaining.getOutPin().getLinkedPin(restored).getId());
    }

    // 每个实例出来的动作都要能经 JsonObject 重新构造（保存/加载走同一条路），坏针脚会在加载时丢值
    @Test
    public void instantiatedActionsRoundTripThroughJson() {
        List<String> problems = new ArrayList<>();
        for (ActionType type : ActionType.values()) {
            if (NON_CARD_TYPES.contains(type)) continue;
            ActionInfo info = ActionInfo.getActionInfo(type);
            if (info == null) continue;
            Action action = info.getAction();
            if (action == null) continue;
            try {
                String json = top.bogey.touch_tool.utils.GsonUtil.toJson(action);
                Action rebuilt = info.getClazz().getConstructor(com.google.gson.JsonObject.class)
                        .newInstance(com.google.gson.JsonParser.parseString(json).getAsJsonObject());
                if (rebuilt == null) problems.add(type + " 从 JSON 重建失败");
                else if (rebuilt.getPins().size() != action.getPins().size()) {
                    problems.add(type + " 重建后针脚数不一致：" + action.getPins().size() + " → " + rebuilt.getPins().size());
                }
            } catch (Exception e) {
                problems.add(type + " JSON 往返异常：" + e);
            }
        }
        assertTrue("JSON 往返不满足：\n" + String.join("\n", problems), problems.isEmpty());
    }
}
