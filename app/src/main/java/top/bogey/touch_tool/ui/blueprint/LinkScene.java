package top.bogey.touch_tool.ui.blueprint;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathEffect;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.Region;
import android.graphics.Shader;
import android.util.SparseArray;
import android.view.View;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import java.util.Collections;

/**
 * 连线场景：把「已物化卡片之间的连线」摊平成 {@link Item} 列表，只在成员变化时重建。
 *
 * <p>几何一律用内容坐标（网格位置 × 网格 + 槽位基准，不乘缩放），绘制时由画布矩阵统一缩放平移：
 * 平移/缩放都不再重建 Path，也不会退化成「每条线每帧新建一次」。每帧只做三件事：
 * 复用/重算端点、按内容视口裁剪、按颜色合并成少数几个 Path 后一次 drawPath。
 */
final class LinkScene {
    /** 一条连线：端点视图 + 内容坐标下的路径缓存 */
    private static final class Item {
        private final LinkEndpoint start;
        private final LinkEndpoint end;
        private final Path path = new Path();
        private final RectF bounds = new RectF();
        private final PointF startPoint = new PointF();
        private final PointF endPoint = new PointF();
        private boolean valid = false;
        private float x1, y1, x2, y2;
        private boolean gradient;
        private int color = 0;
        private int startColor, endColor;
        private Shader shader;

        private Item(LinkEndpoint start, LinkEndpoint end) {
            this.start = start;
            this.end = end;
        }

        // 只跳过隐藏的行，不能按卡片是否离屏过滤横穿视口的线。
        private boolean hidden() {
            return start.getVisibility() != View.VISIBLE || end.getVisibility() != View.VISIBLE;
        }

        /** 刷新端点与绘制参数；几何真变了才重建路径 */
        private void ensure(float gridSize) {
            start.getSlotPosInContent(gridSize, startPoint);
            end.getSlotPosInContent(gridSize, endPoint);

            boolean geomChanged = !valid || !LinkGeometry.sameLine(x1, y1, x2, y2,
                    startPoint.x, startPoint.y, endPoint.x, endPoint.y);
            if (geomChanged) {
                x1 = startPoint.x;
                y1 = startPoint.y;
                x2 = endPoint.x;
                y2 = endPoint.y;
                CardLayoutHelper.calculateLinkPath(path, gridSize, startPoint, endPoint,
                        start.getPin().isVertical());
                path.computeBounds(bounds, true);
                // 路径包围盒要给线宽/圆角留余量，直线（宽或高为 0）也才判得出「看得见」
                bounds.inset(-gridSize, -gridSize);
                valid = true;
            }

            boolean needGradient = !end.getPin().isSameClass(start.getPin());
            int newStartColor = start.getPinColor();
            int newEndColor = end.getPinColor();
            if (needGradient != gradient || newStartColor != startColor || newEndColor != endColor) {
                gradient = needGradient;
                startColor = newStartColor;
                endColor = newEndColor;
                if (gradient) {
                    shader = new LinearGradient(x1, y1, x2, y2, startColor, endColor, Shader.TileMode.CLAMP);
                    color = 0;
                } else {
                    shader = null;
                    color = newEndColor;
                }
                return;
            }
            if (gradient && geomChanged) {
                shader = new LinearGradient(x1, y1, x2, y2, startColor, endColor, Shader.TileMode.CLAMP);
            }
        }
    }

    private final List<Item> items = new ArrayList<>();
    private final List<Item> gradientNormal = new ArrayList<>();
    private final List<Item> gradientSelected = new ArrayList<>();
    // 颜色 → 合并路径；每帧 rewind 后按可见线重填，颜色数通常只有个位数
    private final SparseArray<Path> normalBuckets = new SparseArray<>();
    private final SparseArray<Path> selectedBuckets = new SparseArray<>();
    private boolean dirty = true;
    private Map<String, BlueprintRenderer.Layer> layers = Collections.emptyMap();

    void bindLayers(Map<String, BlueprintRenderer.Layer> layers) {
        this.layers = layers;
    }

    // 同一动作只使用当前层，原生编辑器优先。
    private LinkEndpoint endpoint(Map<String, ActionCard> cards, String id, String pinId) {
        ActionCard card = cards.get(id);
        if (card != null) return card.getPinView(pinId);
        BlueprintRenderer.Layer layer = layers.get(id);
        return layer == null ? null : layer.slot(pinId);
    }
    private LinkBoundsIndex<Item> boundsIndex;
    private final Set<String> membership = new LinkedHashSet<>();
    private final Set<Item> moved = new LinkedHashSet<>();
    private final Set<String> changedSlots = new LinkedHashSet<>();
    private final Map<String, Set<Item>> incident = new HashMap<>();

    // 同一帧的针脚变动合并到关联卡片，端点移动只更新相关路径。
    void cardChanged(String id) {
        if (!dirty) membership.add(id);
    }

    void geometryChanged(String id) {
        if (boundsIndex == null) return;
        if (incident.containsKey(id)) changedSlots.add(id);
    }

    private void addItem(LinkEndpoint start, LinkEndpoint end) {
        Item item = new Item(start, end);
        items.add(item);
        incident.computeIfAbsent(start.getPin().getOwnerId(), k -> new LinkedHashSet<>()).add(item);
        incident.computeIfAbsent(end.getPin().getOwnerId(), k -> new LinkedHashSet<>()).add(item);
        if (boundsIndex != null) moved.add(item);
    }

    private void unlink(String id, Item item) {
        Set<Item> edges = incident.get(id);
        if (edges != null && edges.remove(item) && edges.isEmpty()) incident.remove(id);
    }

    // 批次内两端都变化时只从输出端加入，保留其余已缓存的路径。
    private void refreshMembers(Map<String, ActionCard> cards) {
        Set<Item> removed = new LinkedHashSet<>();
        for (String id : membership) {
            Set<Item> edges = incident.get(id);
            if (edges != null) removed.addAll(edges);
        }
        for (Item item : removed) {
            unlink(item.start.getPin().getOwnerId(), item);
            unlink(item.end.getPin().getOwnerId(), item);
            moved.remove(item);
            if (boundsIndex != null) boundsIndex.remove(item);
        }
        if (!removed.isEmpty()) items.removeIf(removed::contains);
        for (String id : membership) {
            ActionCard card = cards.get(id);
            if (card != null) appendCard(card, cards);
            else if (layers.containsKey(id)) appendAction(layers.get(id).action, cards, false);
        }
        membership.clear();
    }

    void releaseIndex() {
        boundsIndex = null;
        moved.clear();
        changedSlots.clear();
    }

    // 仅几何变动和第一次建索引需要计算屏外路径。
    private List<Item> visible(float grid, RectF viewport) {
        if (!BlueprintSpatialIndex.SPATIAL_INDEX || items.size() < 32) {
            if (boundsIndex != null) releaseIndex();
            return items;
        }
        if (boundsIndex == null) {
            boundsIndex = new LinkBoundsIndex<>(grid);
            moved.addAll(items);
        }
        if (!changedSlots.isEmpty()) {
            for (String id : changedSlots) {
                Set<Item> edges = incident.get(id);
                if (edges != null) moved.addAll(edges);
            }
            changedSlots.clear();
        }
        if (!moved.isEmpty()) {
            for (Item item : moved) {
                item.ensure(grid);
                boundsIndex.update(item, item.bounds);
            }
            moved.clear();
        }
        return boundsIndex.query(viewport);
    }

    record Edge(Pin from, Pin to) {}

    // 只有点击空白区域才检查连线。通过已建的内容包围盒筛选，命中轮廓复用正式线的圆角。
    Edge hit(float x, float y, float grid, float radius, PathEffect corner, Set<ActionCard> selected) {
        RectF area = new RectF(x - radius, y - radius, x + radius, y + radius);
        List<Item> near = visible(grid, area);
        if (near.isEmpty()) return null;
        Paint stroke = new Paint();
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setPathEffect(corner);
        stroke.setStrokeWidth(2 * radius);
        Path fill = new Path();
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y);
        Region clip = new Region(ix - 1, iy - 1, ix + 2, iy + 2);
        Region region = new Region();
        // 选中线在普通线之后绘制；同层重合时取最后一条。
        for (int pass = 0; pass < 2; pass++) {
            for (int i = near.size() - 1; i >= 0; i--) {
                Item item = near.get(i);
                if (item.hidden() || (pass == 0) != isSelected(item, selected)) continue;
                item.ensure(grid);
                if (!RectF.intersects(area, item.bounds)) continue;
                fill.rewind();
                if (stroke.getFillPath(item.path, fill) && region.setPath(fill, clip) && region.contains(ix, iy))
                    return new Edge(item.start.getPin(), item.end.getPin());
            }
        }
        return null;
    }

    void markDirty() {
        dirty = true;
    }

    boolean isDirty() {
        return dirty || !membership.isEmpty();
    }

    int size() {
        return items.size();
    }

    void clear() {
        items.clear();
        incident.clear();
        membership.clear();
        releaseIndex();
        normalBuckets.clear();
        selectedBuckets.clear();
        dirty = true;
    }

    /**
     * 按当前已物化卡片重建连线列表。只保留两端都已物化的连线，
     * 视口外的连线等对应卡片物化后自然会出现在下一次重建里。
     */
    void rebuild(Map<String, ActionCard> cards) {
        if (!dirty && !membership.isEmpty()) {
            refreshMembers(cards);
            return;
        }
        items.clear();
        incident.clear();
        membership.clear();
        releaseIndex();
        for (ActionCard card : cards.values()) {
            if (card != null && card.getAction() != null) appendAction(card.getAction(), cards, true);
        }
        for (BlueprintRenderer.Layer layer : layers.values()) appendAction(layer.action, cards, true);
        dirty = false;
    }

    // 单卡装入后只增补相邻路径。
    void appendCard(ActionCard card, Map<String, ActionCard> cards) {
        if (!dirty) appendAction(card.getAction(), cards, false);
    }

    private void appendAction(Action action, Map<String, ActionCard> cards, boolean full) {
        for (Pin pin : action.getPins()) {
            if (!pin.isLinked() || (full && !pin.isOut())) continue;
            LinkEndpoint local = endpoint(cards, action.getId(), pin.getId());
            if (local == null) continue;
            for (Map.Entry<String, String> link : pin.getLinks().entrySet()) {
                String id = link.getValue();
                if (!pin.isOut() && (action.getId().equals(id) || membership.contains(id))) continue;
                LinkEndpoint remote = endpoint(cards, id, link.getKey());
                if (remote == null) continue;
                if (pin.isOut()) addItem(local, remote);
                else if (remote.getPin().getLinks().containsKey(pin.getId())) addItem(remote, local);
            }
        }
    }

    /**
     * 绘制全部连线。
     *
     * @param viewport  内容坐标视口，用于逐线裁剪
     * @param selected  选中的卡片：它们相关的连线另画一拨（加粗 + 加亮）
     * @param capturing 导出截图：不碰缓存、不做合并（后台线程绘制）
     */
    void draw(Canvas canvas, Paint linkPaint, float gridSize, RectF viewport,
              Set<ActionCard> selected, PathEffect cornerEffect, ColorFilter selectedFilter,
              boolean capturing, Pin movingPin) {
        if (items.isEmpty()) {
            // 一条线都没有时也要把 paint 还原成「画完连线」的样子：这个 paint 是画布共用的，
            // 留着默认线宽 0 会让后面用它画的虚框/临时线变成发丝线
            linkPaint.setShader(null);
            linkPaint.setColorFilter(null);
            linkPaint.setStrokeWidth(gridSize / 4f);
            return;
        }
        if (capturing) {
            drawUncached(canvas, linkPaint, gridSize, selected, cornerEffect, selectedFilter);
            return;
        }

        resetBuckets(normalBuckets);
        resetBuckets(selectedBuckets);
        gradientNormal.clear();
        gradientSelected.clear();

        List<Item> visible = visible(gridSize, viewport);
        for (int i = 0, size = visible.size(); i < size; i++) {
            Item item = visible.get(i);
            if (item.hidden()) continue;
            // 挪线时由画布绘制临时线，原线仍保存在任务中。
            if (movingPin != null && (item.start.getPin() == movingPin || item.end.getPin() == movingPin)) continue;
            item.ensure(gridSize);
            if (!RectF.intersects(viewport, item.bounds)) continue;

            boolean selectedPass = isSelected(item, selected);
            if (item.shader != null) {
                (selectedPass ? gradientSelected : gradientNormal).add(item);
            } else {
                SparseArray<Path> buckets = selectedPass ? selectedBuckets : normalBuckets;
                Path bucket = buckets.get(item.color);
                if (bucket == null) {
                    bucket = new Path();
                    buckets.put(item.color, bucket);
                }
                bucket.addPath(item.path);
            }
        }

        linkPaint.setPathEffect(cornerEffect);
        // 常规连线：细线
        linkPaint.setStrokeWidth(gridSize / 4f);
        linkPaint.setShader(null);
        linkPaint.setColorFilter(null);
        drawBuckets(canvas, linkPaint, normalBuckets);
        drawGradients(canvas, linkPaint, gradientNormal);

        // 选中卡片相关连线：加粗 + 加亮，画在常规线之上
        linkPaint.setStrokeWidth(gridSize / 2f);
        linkPaint.setColorFilter(selectedFilter);
        drawBuckets(canvas, linkPaint, selectedBuckets);
        drawGradients(canvas, linkPaint, gradientSelected);

        linkPaint.setShader(null);
        linkPaint.setColorFilter(null);
        linkPaint.setStrokeWidth(gridSize / 4f);
    }

    // 仅在导出前的主线程计算，包含离屏端点、跨屏连线和转弯处。
    void includeBounds(RectF area, float gridSize) {
        for (Item item : items) {
            if (item.hidden()) continue;
            item.ensure(gridSize);
            area.union(item.bounds);
        }
    }

    private static boolean isSelected(Item item, Set<ActionCard> selected) {
        if (selected == null || selected.isEmpty()) return false;
        ActionCard startCard = item.start.getCard();
        if (startCard != null && selected.contains(startCard)) return true;
        ActionCard endCard = item.end.getCard();
        return endCard != null && selected.contains(endCard);
    }

    // 每帧先把上一帧的合并路径清空，再按本帧可见线重填（Path 对象跨帧复用，不重新分配）
    private static void resetBuckets(SparseArray<Path> buckets) {
        for (int i = 0, size = buckets.size(); i < size; i++) {
            buckets.valueAt(i).rewind();
        }
    }

    private void drawBuckets(Canvas canvas, Paint paint, SparseArray<Path> buckets) {
        for (int i = 0, size = buckets.size(); i < size; i++) {
            Path path = buckets.valueAt(i);
            if (path.isEmpty()) continue;
            paint.setColor(buckets.keyAt(i));
            canvas.drawPath(path, paint);
        }
    }

    private void drawGradients(Canvas canvas, Paint paint, List<Item> list) {
        for (int i = 0, size = list.size(); i < size; i++) {
            Item item = list.get(i);
            paint.setShader(item.shader);
            paint.setColor(Color.WHITE);
            canvas.drawPath(item.path, paint);
        }
        paint.setShader(null);
    }

    // 导出截图：后台线程绘制，直接按端点现算现画，不改任何缓存字段
    private void drawUncached(Canvas canvas, Paint linkPaint, float gridSize,
                              Set<ActionCard> selected, PathEffect cornerEffect,
                              ColorFilter selectedFilter) {
        PointF start = new PointF();
        PointF end = new PointF();
        for (int i = 0, size = items.size(); i < size; i++) {
            Item item = items.get(i);
            if (item.hidden()) continue;
            item.start.getSlotPosInContent(gridSize, start);
            item.end.getSlotPosInContent(gridSize, end);
            Path path = CardLayoutHelper.calculateLinkPath(gridSize, start, end,
                    item.start.getPin().isVertical());
            boolean selectedPass = isSelected(item, selected);
            linkPaint.setPathEffect(cornerEffect);
            linkPaint.setStrokeWidth(selectedPass ? gridSize / 2f : gridSize / 4f);
            linkPaint.setColorFilter(selectedPass ? selectedFilter : null);
            if (item.end.getPin().isSameClass(item.start.getPin())) {
                linkPaint.setShader(null);
                linkPaint.setColor(item.end.getPinColor());
            } else {
                linkPaint.setShader(new LinearGradient(start.x, start.y, end.x, end.y,
                        item.start.getPinColor(), item.end.getPinColor(), Shader.TileMode.CLAMP));
                linkPaint.setColor(Color.WHITE);
            }
            canvas.drawPath(path, linkPaint);
        }
        linkPaint.setShader(null);
        linkPaint.setColorFilter(null);
        linkPaint.setStrokeWidth(gridSize / 4f);
    }
}
