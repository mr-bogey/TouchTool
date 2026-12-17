package top.bogey.touch_tool.ui.blueprint;

import android.view.View;
import android.view.ViewGroup;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;

/** 命中按子节点逆绘制顺序处理。输入为移除相机偏移后的屏幕坐标，热区使用卡片局部内容坐标。 */
final class BlueprintHitTester {
    enum Part {
        BODY, TITLE, EDIT, LOCK, EXPAND, COPY, DELETE, SLOT, VALUE, CLIPBOARD, REMOVE, REORDER, PIN, NATIVE
    }

    record Hit(View child, Action action, Part part, Pin pin) {}

    private final Set<Action> allowed = Collections.newSetFromMap(new IdentityHashMap<>());

    Hit find(ViewGroup parent, float x, float y, float scale, float grid, List<Action> candidates) {
        if (scale <= 0) return null;
        if (candidates != null) allowed.addAll(candidates);
        try {
            float cx = x / scale, cy = y / scale;
            for (int i = parent.getChildCount() - 1; i >= 0; i--) {
                View child = parent.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE || !child.isEnabled()) continue;
                if (child instanceof ActionCard card) {
                    Action action = card.getAction();
                    if (action == null || action.getPos() == null || !card.isNeedDraw()
                            || (candidates != null && !allowed.contains(action))) continue;
                    float lx = cx - action.getPos().x * grid - card.getDragRestX();
                    float ly = cy - action.getPos().y * grid - card.getDragRestY();
                    if (lx >= 0 && ly >= 0 && lx < card.getWidth() && ly < card.getHeight())
                        return new Hit(card, action, Part.NATIVE, null);
                } else if (child instanceof BlueprintRenderer.Layer layer) {
                    Action action = layer.action;
                    if (action.getPos() == null || (candidates != null && !allowed.contains(action))) continue;
                    float lx = cx - action.getPos().x * grid;
                    float ly = cy - action.getPos().y * grid;
                    if (lx >= 0 && ly >= 0 && lx < layer.stamp.width() && ly < layer.stamp.height())
                        return local(layer, lx, ly);
                }
            }
            return null;
        } finally {
            allowed.clear();
        }
    }

    LinkScene.Edge link(LinkScene scene, float x, float y, float scale, float grid, float tolerance,
                        android.graphics.PathEffect corner, Set<ActionCard> selected) {
        return scale <= 0 ? null : scene.hit(x / scale, y / scale, grid, Math.max(grid / 8f, tolerance / scale),
                corner, selected);
    }

    // 共享模板里的 id 只属于第一张卡，因此按声明顺序映射到当前动作上的真实针脚。
    static Hit local(BlueprintRenderer.Layer layer, float x, float y) {
        var spec = layer.stamp.geometry().spec;
        Action action = layer.action;
        for (int i = 0; i < spec.buttons().size(); i++) {
            if (spec.buttons().get(i).contains(x, y)) {
                Part part = switch (i) {
                    case 0 -> Part.EDIT;
                    case 1 -> Part.LOCK;
                    case 2 -> Part.EXPAND;
                    case 3 -> Part.COPY;
                    default -> Part.DELETE;
                };
                return new Hit(layer, action, part, null);
            }
        }
        for (int i = layer.stamp.slots().size() - 1; i >= 0; i--) {
            var geometry = layer.stamp.slots().get(i);
            if (geometry == null) continue;
            var row = geometry.spec();
            Pin pin = action.getPins().get(i);
            Part part;
            if (row.remove().contains(x, y)) part = Part.REMOVE;
            else if (row.reorder().contains(x, y)) part = Part.REORDER;
            else if (row.clipboard().contains(x, y)) part = Part.CLIPBOARD;
            else if (row.value().contains(x, y)) part = Part.VALUE;
            else if (geometry.hit().contains(x, y)) part = Part.SLOT;
            else if (row.row().contains(x, y)) part = Part.PIN;
            else continue;
            return new Hit(layer, action, part, pin);
        }
        return new Hit(layer, action, spec.title().box().contains(x, y) ? Part.TITLE : Part.BODY, null);
    }
}
