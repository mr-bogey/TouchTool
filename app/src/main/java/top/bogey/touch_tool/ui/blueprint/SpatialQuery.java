package top.bogey.touch_tool.ui.blueprint;

import java.util.ArrayList;
import java.util.BitSet;

/** 一次查询的复用空间。位图按插入层级去重，结果只在下次查询前有效。 */
final class SpatialQuery<T> {
    final BitSet hits = new BitSet();
    final BitSet visited = new BitSet();
    final ArrayList<T> results = new ArrayList<>();
    int candidates;
    int cells;
    boolean scanned;

    void reset() {
        hits.clear();
        visited.clear();
        results.clear();
        candidates = cells = 0;
        scanned = false;
    }
}
