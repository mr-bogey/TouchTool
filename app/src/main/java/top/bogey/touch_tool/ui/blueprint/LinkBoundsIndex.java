package top.bogey.touch_tool.ui.blueprint;

import android.graphics.RectF;

import java.util.List;

/** 按绘制路径的包围盒登记，已包含描边余量，不依赖两端的卡片可见性。 */
final class LinkBoundsIndex<T> extends BlueprintSpatialIndex<T> {
    LinkBoundsIndex(float grid) {
        super(grid * CELL_GRIDS);
    }

    void update(T item, RectF bounds) {
        put(item, bounds.left, bounds.top, bounds.right, bounds.bottom);
    }

    List<T> query(RectF viewport) {
        return find(viewport.left, viewport.top, viewport.right, viewport.bottom);
    }
}
