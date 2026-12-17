package top.bogey.touch_tool.ui.blueprint.card;

import android.annotation.SuppressLint;
import android.content.Context;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.LoggerAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinListener;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.task.Task;

// 输出日志卡片：位置/对齐点只在「弹出提示」开启时显示，开关变化后重新评估两行的可见性
@SuppressLint("ViewConstructor")
public class LoggerActionCard extends NormalActionCard implements PinListener {
    public LoggerActionCard(Context context, Task task, Action action) {
        super(context, task, action);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (action instanceof LoggerAction loggerAction) {
            loggerAction.getShowPin().addListener(this);
            post(this::refreshPinVisibility);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (action instanceof LoggerAction loggerAction) {
            loggerAction.getShowPin().removeListener(this);
        }
        super.onDetachedFromWindow();
    }

    private void refreshPinVisibility() {
        if (!(action instanceof LoggerAction)) return;
        pinViews.forEach((id, pinView) -> pinView.expand(action.getExpandType()));
    }

    @Override
    public void onLinkedTo(Task task, Pin origin, Pin to) {
    }

    @Override
    public void onUnLinkedFrom(Task task, Pin origin, Pin from) {
    }

    @Override
    public void onValueReplaced(Task task, Pin origin, PinBase value) {
        post(this::refreshPinVisibility);
    }

    @Override
    public void onValueUpdated(Task task, Pin origin, PinBase value) {
        post(this::refreshPinVisibility);
    }

    @Override
    public void onTitleChanged(Pin origin, String title) {
    }
}
