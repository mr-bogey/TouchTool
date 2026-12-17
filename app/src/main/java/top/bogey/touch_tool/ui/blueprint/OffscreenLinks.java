package top.bogey.touch_tool.ui.blueprint;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.RectF;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;

/** 虚拟化窗口回收端点后，按输出动作聚合路径候选，不持有视图或位图。 */
final class OffscreenLinks {
    private final LinkBoundsIndex<Action> index;
    private final Map<String, Action> actions;
    private final Set<String> attached = new HashSet<>();
    private final float grid;
    private final RectF area = new RectF();
    private final RectF pathBounds = new RectF();

    OffscreenLinks(float grid, Map<String, Action> actions, List<Action> order, Map<String, ActionCard> cards) {
        this.grid = grid;
        this.actions = actions;
        index = new LinkBoundsIndex<>(grid);
        attached.addAll(cards.keySet());
        for (Action action : order) if (action != null) update(action);
    }

    // 两端已经挂载的连线只留在正式路径中，避免在每帧重复枚举针脚。
    void mount(Action action, boolean add) {
        String id = action.getId();
        if (add ? !attached.add(id) : !attached.remove(id)) return;
        if (actions.get(id) == action) changed(action);
    }

    // 对端移动时沿输入针脚反向更新来源，不重建未关联的区域。
    void changed(Action action) {
        update(action);
        for (Pin pin : action.getPins()) {
            if (pin.isOut() || !pin.isLinked()) continue;
            for (String id : pin.getLinks().values()) {
                Action source = actions.get(id);
                if (source != null) update(source);
            }
        }
    }

    void remove(Action action) {
        attached.remove(action.getId());
        index.remove(action);
    }

    private void include(Action action) {
        Point pos = action.getPos();
        long packed = ActionCard.measuredSizeOf(action.getId());
        float x = pos.x * grid, y = pos.y * grid;
        float width = Math.max(24f * grid, packed >>> 32);
        float height = Math.max((6f + 2.2f * action.getPins().size()) * grid, (int) packed);
        area.union(x, y, x + width, y + height);
    }

    // 包含折线转角余量。实际是否相交在取得预览针脚后再按路径判定。
    private void update(Action action) {
        area.setEmpty();
        if (action.getPos() != null) {
            boolean mounted = attached.contains(action.getId());
            for (Pin pin : action.getPins()) {
                if (!pin.isOut() || !pin.isLinked()) continue;
                for (String id : pin.getLinks().values()) {
                    if (mounted && attached.contains(id)) continue;
                    Action target = actions.get(id);
                    if (target != null && target.getPos() != null) include(target);
                }
            }
        }
        if (area.isEmpty()) {
            index.remove(action);
            return;
        }
        include(action);
        float pad = grid * (2 * CardLayoutHelper.CORNER_GRID_COUNT + 1);
        area.inset(-pad, -pad);
        index.update(action, area);
    }

    // 两端已挂载时由 LinkScene 绘制；视口内的预览卡由平移预览负责。
    void draw(Canvas canvas, Paint ink, RectF viewport, Task task, BlueprintOverview overview,
              Pin moving) {
        for (Action source : index.query(viewport)) {
            if (source.getPos() == null) continue;
            for (Pin pin : source.getPins()) {
                if (!pin.isOut() || !pin.isLinked() || pin == moving) continue;
                for (Map.Entry<String, String> link : pin.getLinks().entrySet()) {
                    Action target = actions.get(link.getValue());
                    if (target == null || target.getPos() == null ||
                            (attached.contains(source.getId()) && attached.contains(target.getId()))) continue;
                    var from = overview.preview(task, source);
                    if (RectF.intersects(viewport, from.area)) continue;
                    var to = overview.preview(task, target);
                    if (RectF.intersects(viewport, to.area)) continue;
                    var a = from.slots.get(pin.getId());
                    var b = to.slots.get(link.getKey());
                    if (a == null || b == null || b.pin == moving) continue;
                    var path = a.pathTo(link.getKey(), b.center, grid);
                    path.computeBounds(pathBounds, true);
                    pathBounds.inset(-grid, -grid);
                    if (!RectF.intersects(viewport, pathBounds)) continue;
                    ink.setColor(a.color);
                    canvas.drawPath(path, ink);
                }
            }
        }
    }
}
