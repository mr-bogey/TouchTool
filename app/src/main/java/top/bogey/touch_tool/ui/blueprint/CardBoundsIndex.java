package top.bogey.touch_tool.ui.blueprint;

import android.graphics.Point;

import java.util.List;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.ShowTextAction;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;

/** 预览估算、实测外框和拖动余量的并集。窄相检查仍使用控件原有命中规则。 */
final class CardBoundsIndex extends BlueprintSpatialIndex<Action> {
    private final float grid;

    CardBoundsIndex(float grid) {
        super(grid * CELL_GRIDS);
        this.grid = grid;
    }

    boolean update(Action action, ActionCard card) {
        Point pos = action.getPos();
        if (pos == null) return remove(action);
        float x = pos.x * grid, y = pos.y * grid;
        long size = ActionCard.measuredSizeOf(action.getId());
        // 尺寸 LRU 淘汰后会重新使用估算值，桶必须能覆盖两者。
        float width = Math.max(24f * grid, size >>> 32);
        float height = Math.max((5f + action.getPins().size() * 2.2f) * grid, (int) size);
        if (action instanceof ShowTextAction show && show.getSize() != null) {
            width = Math.max(width, show.getSize().x * grid);
            height = Math.max(height, show.getSize().y * grid);
        }
        float l = x, t = y;
        if (card != null) {
            l += Math.min(0f, card.getDragRestX());
            t += Math.min(0f, card.getDragRestY());
            width = Math.max(width, card.getDragRestX() + card.getWidth());
            height = Math.max(height, card.getDragRestY() + card.getHeight());
        }
        return put(action, l, t, x + width, y + height);
    }

    // 调用方输入为减去相机偏移的屏幕坐标，额外留出浮点舍入误差及边界相切的空间。
    List<Action> query(float left, float top, float right, float bottom, float scale) {
        float l = left / scale, t = top / scale, r = right / scale, b = bottom / scale;
        float dx = Math.max(1f, 4f * Math.max(Math.ulp(l), Math.ulp(r)));
        float dy = Math.max(1f, 4f * Math.max(Math.ulp(t), Math.ulp(b)));
        return find(l - dx, t - dy, r + dx, b + dy);
    }
}
