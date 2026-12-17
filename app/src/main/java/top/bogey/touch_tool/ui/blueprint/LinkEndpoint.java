package top.bogey.touch_tool.ui.blueprint;

import android.graphics.PointF;

import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;

/** 真实针脚和自绘槽位共用的内容坐标端点。 */
public interface LinkEndpoint {
    Pin getPin();
    ActionCard getCard();
    int getPinColor();
    PointF getSlotPosInContent(float gridSize, PointF out);
    int getVisibility();
    boolean isShown();
}
