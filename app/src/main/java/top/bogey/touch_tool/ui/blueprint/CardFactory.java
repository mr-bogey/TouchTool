package top.bogey.touch_tool.ui.blueprint;

import android.content.Context;
import android.os.Trace;

import java.lang.reflect.Constructor;
import java.util.HashMap;
import java.util.Map;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;

/**
 * 单卡物化：缓存 Card 构造器，并在这里决定「先不建针脚值控件」的懒建策略。
 */
public final class CardFactory {
    private final Map<Class<? extends ActionCard>, Constructor<? extends ActionCard>> ctorCache = new HashMap<>();

    public ActionCard create(Context context, Task task, Action action) {
        return create(context, task, action, false);
    }

    /**
     * @param lazyWidgets true 表示这张卡建出来时先不建针脚的值控件，
     *                    由画布调用 {@link ActionCard#loadWidgetBatch(long)} 分帧补建
     */
    public ActionCard create(Context context, Task task, Action action, boolean lazyWidgets) {
        ActionInfo info = ActionInfo.getActionInfo(action.getType());
        if (info == null) {
            throw new IllegalStateException("未注册的动作类型，缺少 ActionInfo：type = "
                    + action.getType() + ", class = " + action.getClass().getName());
        }
        try {
            Constructor<? extends ActionCard> ctor = ctorCache.get(info.getCardClass());
            if (ctor == null) {
                ctor = info.getCardClass().getConstructor(Context.class, Task.class, Action.class);
                ctorCache.put(info.getCardClass(), ctor);
            }
            // 懒建开关只在构造期间生效：构造器固定为 (Context, Task, Action)，
            // 靠这个静态开关把策略带进基类，建完立刻复位，不污染后续建卡
            boolean before = ActionCard.isNextLazyWidgets();
            ActionCard.setNextLazyWidgets(lazyWidgets);
            Trace.beginSection("card.create");              // 打点：单卡物化
            try {
                return ctor.newInstance(context, task, action);
            } finally {
                ActionCard.setNextLazyWidgets(before);
                Trace.endSection();
            }
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException("无法实例化节点卡片：" + action.getClass().getName(), e);
        }
    }
}
