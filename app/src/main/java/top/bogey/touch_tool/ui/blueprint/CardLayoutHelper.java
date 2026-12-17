package top.bogey.touch_tool.ui.blueprint;

import android.graphics.Path;
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.RectF;
import android.util.Size;
import android.view.View;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;

public class CardLayoutHelper {
    public static final int CORNER_GRID_COUNT = 2;

    public static Path calculateLinkPath(float gridSize, PointF start, PointF end, boolean vertical) {
        return calculateLinkPath(new Path(), gridSize, start, end, vertical);
    }

    /**
     * 复用传入 Path 的版本：连线的几何缓存每帧可能被重算（拖卡），
     * 复用同一个 Path 可以少一次「新建 + 丢弃」。
     */
    public static Path calculateLinkPath(Path out, float gridSize, PointF start, PointF end, boolean vertical) {
        out.rewind();
        float dx = Math.abs(start.x - end.x);
        float dy = Math.abs(start.y - end.y);
        float minOffset = gridSize * CORNER_GRID_COUNT;
        if (dx <= minOffset && dy <= minOffset) {
            out.moveTo(start.x, start.y);
            out.lineTo(end.x, end.y);
            return out;
        }

        List<PointF> points = new ArrayList<>();
        points.add(start);

        PointF startPoint = new PointF(start.x, start.y);
        PointF endPoint = new PointF(end.x, end.y);
        if (vertical) {
            startPoint.y += gridSize * CORNER_GRID_COUNT;
            endPoint.y -= gridSize * CORNER_GRID_COUNT;
        } else {
            startPoint.x += gridSize * CORNER_GRID_COUNT;
            endPoint.x -= gridSize * CORNER_GRID_COUNT;
        }

        points.add(startPoint);

        boolean isXPositive = startPoint.x < endPoint.x;
        boolean isYPositive = startPoint.y < endPoint.y;
        int xScale = isXPositive ? 1 : -1;
        int yScale = isYPositive ? 1 : -1;

        dx = Math.round(Math.abs(endPoint.x - startPoint.x) * 100) / 100f;
        dy = Math.round(Math.abs(endPoint.y - startPoint.y) * 100) / 100f;
        boolean xLong = dx > dy;
        float halfLen = Math.abs(dx - dy) / 2;

        /*
        vertical:
            xLong:
                isYPositive: ↓ ← ↓, ↓ → ↓
                ! isYPositive: ← ↖ ←, → ↗ →
            ! xLong:
                isYPositive: ↓ ↙ ↓, ↓ ↘ ↓
                ! isYPositive: ← ↑ ←, → ↑ →
            dx < gridSize / 2:
                isYPositive: ↓
                ! isYPositive: ← ↑ →
        ! vertical:
            xLong:
                isXPositive:  → ↗ →, → ↘ →
                ! isXPositive: ↑ ← ↑, ↓ ← ↓
            ! xLong:
                isXPositive:  → ↑ →, → ↓ →
                ! isXPositive: ↑ ↖ ↑, ↓ ↙ ↓
            dy < gridSize / 2:
                isXPositive:  →
                ! isXPositive: ↓ ← ↑
        */

        boolean flag = true;
        float gridOffset = gridSize * (2 + CORNER_GRID_COUNT);
        if (vertical) {
            if (!isYPositive) {
                if (dx < gridOffset && dy > gridOffset) { //← ↑ →
                    float x = Math.min(endPoint.x, startPoint.x) - gridOffset;
                    points.add(new PointF(x, startPoint.y));
                    points.add(new PointF(x, endPoint.y));
                    flag = false;
                }
            }

            if (flag) {
                if (xLong) {
                    if (isYPositive) {  //↓ ← ↓, ↓ → ↓
                        points.add(new PointF(startPoint.x, startPoint.y + dy / 2));
                        points.add(new PointF(endPoint.x, endPoint.y - dy / 2));
                    } else {            //← ↖ ←, → ↗ →
                        points.add(new PointF(startPoint.x + halfLen * xScale, startPoint.y));
                        points.add(new PointF(endPoint.x - halfLen * xScale, endPoint.y));
                    }
                } else {
                    if (isYPositive) {  //↓ ↙ ↓, ↓ ↘ ↓
                        points.add(new PointF(startPoint.x, startPoint.y + halfLen));
                        points.add(new PointF(endPoint.x, endPoint.y - halfLen));
                    } else {            //← ↑ ←, → ↑ →
                        points.add(new PointF(startPoint.x + dx * xScale / 2, startPoint.y));
                        points.add(new PointF(endPoint.x - dx * xScale / 2, endPoint.y));
                    }
                }
            }
        } else {
            if (!isXPositive) {
                if (dy < gridOffset && dx > gridOffset) { //↓ ← ↑
                    float y = Math.max(endPoint.y, startPoint.y) + gridSize * (CORNER_GRID_COUNT + 4);
                    points.add(new PointF(startPoint.x, y));
                    points.add(new PointF(endPoint.x, y));
                    flag = false;
                }
            }

            if (flag) {
                if (xLong) {
                    if (isXPositive) {  //→ ↗ →, → ↘ →
                        points.add(new PointF(startPoint.x + halfLen, startPoint.y));
                        points.add(new PointF(endPoint.x - halfLen, endPoint.y));
                    } else {            //↑ ← ↑, ↓ ← ↓
                        points.add(new PointF(startPoint.x, startPoint.y + dy * yScale / 2));
                        points.add(new PointF(endPoint.x, endPoint.y - dy * yScale / 2));
                    }
                } else {
                    if (isXPositive) {  //→ ↑ →, → ↓ →
                        points.add(new PointF(startPoint.x + dx / 2, startPoint.y));
                        points.add(new PointF(endPoint.x - dx / 2, endPoint.y));
                    } else {            //↑ ↖ ↑, ↓ ↙ ↓
                        points.add(new PointF(startPoint.x, startPoint.y + halfLen * yScale));
                        points.add(new PointF(endPoint.x, endPoint.y - halfLen * yScale));
                    }
                }
            }
        }

        points.add(endPoint);
        points.add(end);

        points = keepCorners(points);
        for (int i = 0; i < points.size(); i++) {
            if (i == 0) {
                out.moveTo(points.get(i).x, points.get(i).y);
            } else {
                out.lineTo(points.get(i).x, points.get(i).y);
            }
        }

        return out;
    }


    private static final float FUSION_THRESHOLD = 5;

    private static List<PointF> keepCorners(List<PointF> points) {
        if (points.size() <= 2) return points;

        // ===== 第一步：平均融合近距离点 =====
        List<PointF> fused = new ArrayList<>();
        float sumX = points.get(0).x;
        float sumY = points.get(0).y;
        int count = 1;

        for (int i = 1; i < points.size(); i++) {
            PointF current = points.get(i);
            // 计算到当前融合组“平均点”的距离（用最新平均值）
            float avgX = sumX / count;
            float avgY = sumY / count;
            float dx = current.x - avgX;
            float dy = current.y - avgY;
            float dist = (float) Math.sqrt(dx * dx + dy * dy);

            if (dist <= FUSION_THRESHOLD) {
                // 融入当前组
                sumX += current.x;
                sumY += current.y;
                count++;
            } else {
                // 输出当前组的平均点
                fused.add(new PointF(sumX / count, sumY / count));
                // 开启新组
                sumX = current.x;
                sumY = current.y;
                count = 1;
            }
        }
        // 添加最后一组
        fused.add(new PointF(sumX / count, sumY / count));

        // ===== 第二步：移除共线中间点 =====
        if (fused.size() <= 2) {
            return new ArrayList<>(fused);
        }

        List<PointF> result = new ArrayList<>();
        result.add(fused.get(0));

        for (int i = 1; i < fused.size() - 1; i++) {
            PointF a = fused.get(i - 1);
            PointF b = fused.get(i);
            PointF c = fused.get(i + 1);

            // 叉积判断三点是否共线
            float cross = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
            if (cross != 0) {
                result.add(b);
            }
        }

        result.add(fused.get(fused.size() - 1));
        return result;
    }

    // 主线程读取布局和连线，后台排列只读这份快照。
    static Arrangement captureArrangement(CardLayoutView layout, Task task, List<Action> startActions) {
        float gridSize = layout.getGridSize();
        float scaledDensity = layout.getResources().getDisplayMetrics().scaledDensity;
        Map<String, ArrangeCard> cards = new LinkedHashMap<>();
        for (Action action : task.getActions()) {
            Size size = arrangementSize(layout, action, gridSize, scaledDensity);
            List<ArrangeLink> links = new ArrayList<>();
            for (Pin pin : action.getPins()) {
                boolean execute = pin.getValue() instanceof PinExecute;
                if (!pin.isLinked() || execute != pin.isOut()) continue;
                Pin linked = pin.getLinkedPin(task);
                if (linked != null) links.add(new ArrangeLink(linked.getOwnerId(), execute));
            }
            cards.put(action.getId(), new ArrangeCard(action.getId(), action.isLocked(), size, links));
        }
        List<String> roots = new ArrayList<>(startActions.size());
        for (Action action : startActions) roots.add(action.getId());
        return new Arrangement(cards, roots, gridSize, SettingSaver.BLUEPRINT_CARD_ARRANGE_PADDING.get() * 2);
    }

    // 已挂载卡片用实际尺寸，离屏卡片优先复用量过的尺寸，未测量时为针脚预留空间。
    private static Size arrangementSize(CardLayoutView layout, Action action, float grid, float scaledDensity) {
        View card = layout.mountedView(action);
        if (card != null && card.getMeasuredWidth() > 0 && card.getMeasuredHeight() > 0) {
            return new Size(card.getMeasuredWidth(), card.getMeasuredHeight());
        }
        long size = ActionCard.measuredSizeOf(action.getId());
        if (size == 0) size = ActionCard.cachedMeasureSize(action, scaledDensity);
        if (size != 0) return new Size((int) (size >>> 32), (int) size);
        int inputs = 0;
        int outputs = 0;
        for (Pin pin : action.getPins()) {
            if (pin.isOut()) outputs++;
            else inputs++;
        }
        return new Size(Math.round(24 * grid), Math.round((10 + 4 * Math.max(inputs, outputs)) * grid));
    }

    record ArrangeLink(String id, boolean execute) {
    }

    record ArrangeCard(String id, boolean locked, Size size, List<ArrangeLink> links) {
    }

    record Arrangement(Map<String, ArrangeCard> cards, List<String> roots, float gridSize, int spacing) {
        // 计算整张蓝图的新坐标，保持未连到开始卡的动作与锁定动作不动。
        Map<String, Point> calculate() {
            List<ActionArea> order = ActionArea.build(this);
            for (int i = order.size() - 1; i >= 0; i--) order.get(i).measure();
            for (ActionArea area : order) area.arrange();
            ActionArea root = order.get(0);
            root.compact();
            Map<String, Point> positions = new LinkedHashMap<>();
            root.visit(area -> {
                if (area.card != null && !area.card.locked) positions.put(area.card.id, area.pos);
            });
            return positions;
        }
    }

    private static class ActionArea {
        private final ArrangeCard card;
        private final boolean execute;
        private final Point pos = new Point();
        private final RectF allArea = new RectF();
        private final RectF actionArea = new RectF();
        private final RectF paramsArea = new RectF();
        private final RectF commonParamsArea;
        private final RectF occupiedArea = new RectF();
        private final List<ActionArea> executes = new ArrayList<>();
        private final List<ActionArea> params = new ArrayList<>();
        private final float gridSize;
        private final float gridOffset;

        private ActionArea(ArrangeCard card, RectF commonParamsArea, float gridSize, float gridOffset, boolean execute) {
            this.card = card;
            this.commonParamsArea = commonParamsArea;
            this.gridSize = gridSize;
            this.gridOffset = gridOffset;
            this.execute = execute;
        }

        // 与原先递归顺序相同，先占用全部直接相邻节点，再依次遍历参数和执行分支。
        // 父先于子保存在列表中，反向计算边界、正向摆位，万级长链不消耗调用栈。
        private static List<ActionArea> build(Arrangement snapshot) {
            ActionArea root = new ActionArea(null, new RectF(), snapshot.gridSize, snapshot.gridSize * snapshot.spacing, true);
            List<ActionArea> order = new ArrayList<>(snapshot.cards.size() + 1);
            order.add(root);
            Set<String> handled = new HashSet<>();
            ArrayDeque<ActionArea> pending = new ArrayDeque<>();
            for (String id : snapshot.roots) {
                ArrangeCard first = snapshot.cards.get(id);
                if (first == null || !handled.add(id)) continue;
                ActionArea start = new ActionArea(first, new RectF(), root.gridSize, root.gridOffset, true);
                root.executes.add(start);
                pending.push(start);
                while (!pending.isEmpty()) {
                    ActionArea area = pending.pop();
                    order.add(area);
                    for (ArrangeLink link : area.card.links) {
                        ArrangeCard child = snapshot.cards.get(link.id);
                        if (child == null || !handled.add(link.id)) continue;
                        RectF column = link.execute && area.executes.isEmpty() ? area.commonParamsArea : new RectF();
                        (link.execute ? area.executes : area.params).add(
                                new ActionArea(child, column, root.gridSize, root.gridOffset, link.execute));
                    }
                    pushReversed(pending, area.executes);
                    pushReversed(pending, area.params);
                }
            }
            return order;
        }

        private static void pushReversed(ArrayDeque<ActionArea> pending, List<ActionArea> children) {
            for (int i = children.size() - 1; i >= 0; i--) pending.push(children.get(i));
        }

        // 子区域已完成测量。连续执行的第一条分支共用参数列的最宽值。
        private void measure() {
            if (card != null) {
                actionArea.set(0, 0, formatToGridPx(card.size.getWidth()), formatToGridPx(card.size.getHeight()));
                for (int i = 0; i < params.size(); i++) {
                    ActionArea area = params.get(i);
                    if (i > 0) paramsArea.bottom += gridSize;
                    paramsArea.right = Math.max(paramsArea.width(), area.allArea.width());
                    paramsArea.bottom += area.allArea.height();
                }
                commonParamsArea.right = Math.max(commonParamsArea.width(), paramsArea.width());
                allArea.right = paramsArea.width() + gridOffset + actionArea.width();
                allArea.bottom = Math.max(actionArea.height(), paramsArea.height());
            }
            float width = 0, height = 0;
            for (int i = 0; i < executes.size(); i++) {
                ActionArea area = executes.get(i);
                width += i == 0 ? area.occupiedArea.width() : area.branchWidth();
                height = Math.max(height, area.occupiedArea.height());
            }
            occupiedArea.right = Math.max(actionArea.width(), width);
            occupiedArea.bottom = Math.max(allArea.height(), height + (allArea.height() + gridOffset));
        }

        private float branchWidth() {
            return commonParamsArea.width() + occupiedArea.width() + gridOffset;
        }

        private float startX, startY, offset;

        // 保留浮点起点，到当前动作真正落位时才取整到网格。
        private void arrange() {
            if (card != null) pos.set(formatToGrid(startX + offset), formatToGrid(startY));
            float x = startX, y = startY + allArea.height() + (card == null ? 0 : gridOffset);
            for (ActionArea area : executes) {
                area.startX = x;
                area.startY = y;
                area.offset = area.commonParamsArea.width();
                x += area.branchWidth();
            }
            y = startY;
            for (ActionArea area : params) {
                area.startX = startX;
                area.startY = y;
                area.offset = (execute ? commonParamsArea.width() : offset) - area.actionArea.width() - gridOffset;
                y += area.allArea.height() + gridSize;
            }
        }

        // 仅压缩执行分支，参数子树保持相对位置。先压缩子树再移动整支。
        private void compact() {
            List<ActionArea> branches = new ArrayList<>();
            branches.add(this);
            for (int i = 0; i < branches.size(); i++) branches.addAll(branches.get(i).executes);
            for (int i = branches.size() - 1; i >= 0; i--) {
                ActionArea parent = branches.get(i);
                if (parent.executes.size() > 1) parent.compactBranches();
            }
        }

        private void compactBranches() {
            List<RectF> occupied = new ArrayList<>();
            for (int i = 1; i < executes.size(); i++) {
                executes.get(i - 1).visit(area -> occupied.add(calculateRealActionArea(area)));
                ActionArea branch = executes.get(i);
                RectF rect = calculateRealActionArea(branch);
                float column = branch.commonParamsArea.width();
                RectF block = new RectF(rect.left - column, rect.top, rect.left + branch.occupiedArea.width(),
                        Math.max(rect.bottom, rect.top + branch.occupiedArea.height()));
                float targetLeft = findMinLeft(occupied, block) + gridOffset + column;
                int delta = formatToGrid(targetLeft - rect.left);
                if (delta != 0) branch.visit(area -> area.pos.offset(delta, 0));
            }
        }

        // 收集结果保持执行在前、参数在后的既有顺序。
        private void visit(Consumer<ActionArea> visitor) {
            ArrayDeque<ActionArea> pending = new ArrayDeque<>();
            pending.push(this);
            while (!pending.isEmpty()) {
                ActionArea area = pending.pop();
                visitor.accept(area);
                pushReversed(pending, area.params);
                pushReversed(pending, area.executes);
            }
        }

        private static float findMinLeft(List<RectF> rectList, RectF blockArea) {
            float minLeft = 0;
            for (RectF rectF : rectList) {
                // 跳过不在同一行的
                if (rectF.bottom < blockArea.top || rectF.top > blockArea.bottom) continue;
                minLeft = Math.max(rectF.right, minLeft);
            }
            return minLeft;
        }

        private static RectF calculateRealActionArea(ActionArea area) {
            Point pos = area.pos;
            float x = pos.x * area.gridSize;
            float y = pos.y * area.gridSize;
            RectF rectF = new RectF(area.actionArea);
            rectF.offset(x, y);
            return rectF;
        }

        private int formatToGridPx(float size) {
            return (int) (Math.round(size / gridSize) * gridSize);
        }

        private int formatToGrid(float size) {
            return Math.round(size / gridSize);
        }
    }
}
