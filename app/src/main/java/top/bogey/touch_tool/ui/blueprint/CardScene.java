package top.bogey.touch_tool.ui.blueprint;

import java.util.HashMap;
import java.util.Map;

import top.bogey.touch_tool.ui.blueprint.card.ActionCard;

/** 会话缓存场景：按任务保留已物化卡片，返回上层任务时直接复用，避免重建（Step 7） */
public final class CardScene {
    private final Map<String, ActionCard> cards = new HashMap<>();

    public Map<String, ActionCard> getCards() {
        return cards;
    }
}
