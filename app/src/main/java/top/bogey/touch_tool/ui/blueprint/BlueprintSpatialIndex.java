package top.bogey.touch_tool.ui.blueprint;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;

/** 未缩放内容坐标下的稀疏网格。仅由画布线程读写，长线和超大卡片只登记一次。 */
class BlueprintSpatialIndex<T> {
    static volatile boolean SPATIAL_INDEX = true;
    static volatile boolean VERIFY_SPATIAL_INDEX = false;
    static final int CELL_GRIDS = 64;
    private static final int MAX_TILES = 32;
    private final float cell;
    private final IdentityHashMap<T, Entry<T>> entries = new IdentityHashMap<>();
    private final ArrayList<Entry<T>> layers = new ArrayList<>();
    private final HashMap<Long, ArrayList<Entry<T>>> buckets = new HashMap<>();
    private final ArrayList<Entry<T>> wide = new ArrayList<>();
    private final ArrayList<ArrayList<Entry<T>>> touched = new ArrayList<>();
    private final SpatialQuery<T> query = new SpatialQuery<>();
    private int holes;
    private int references;
    private int changes;

    private static final class Entry<T> {
        final T value;
        int layer;
        float l, t, r, b;

        Entry(T value, int layer) {
            this.value = value;
            this.layer = layer;
        }

        boolean intersects(float left, float top, float right, float bottom) {
            return l < right && t < bottom && r > left && b > top;
        }
    }

    BlueprintSpatialIndex(float cell) {
        if (!(cell > 0) || !Float.isFinite(cell)) throw new IllegalArgumentException("分区尺寸无效");
        this.cell = cell;
    }

    // 向下取整覆盖负坐标。极大值饱和到最外侧分区，精确相交仍按原浮点范围判定。
    private int tile(float value) {
        return (int) Math.floor((double) value / cell);
    }

    private static long key(int x, int y) {
        return ((long) (x * 0x9e3779b9) << 32) | (y & 0xffffffffL);
    }

    // 先判断单轴跨度再求积，避免两轴都跨过 int 全域时乘法溢出。
    private static boolean exceeds(int x, int y, int endX, int endY, int limit) {
        long w = (long) endX - x + 1, h = (long) endY - y + 1;
        return w > limit || h > limit || w * h > limit;
    }

    // 保留原层级，仅跨分区时才改桶。
    boolean put(T value, float l, float t, float r, float b) {
        if (!(l < r && t < b)) return remove(value);
        Entry<T> e = entries.get(value);
        boolean relocate = true;
        if (e == null) {
            e = new Entry<>(value, layers.size());
            layers.add(e);
            entries.put(value, e);
        } else {
            if (e.l == l && e.t == t && e.r == r && e.b == b) return false;
            relocate = tile(e.l) != tile(l) || tile(e.t) != tile(t) || tile(e.r) != tile(r) || tile(e.b) != tile(b);
            if (relocate) register(e, false);
        }
        e.l = l;
        e.t = t;
        e.r = r;
        e.b = b;
        if (relocate) register(e, true);
        changes++;
        return true;
    }

    private void register(Entry<T> e, boolean insert) {
        int x = tile(e.l), y = tile(e.t), endX = tile(e.r), endY = tile(e.b);
        if (exceeds(x, y, endX, endY, MAX_TILES)) {
            if (insert) wide.add(e);
            else wide.remove(e);
            return;
        }
        for (long i = x; i <= endX; i++) {
            for (long j = y; j <= endY; j++) {
                long k = key((int) i, (int) j);
                if (insert) {
                    buckets.computeIfAbsent(k, ignored -> new ArrayList<>(2)).add(e);
                    references++;
                } else {
                    ArrayList<Entry<T>> bucket = buckets.get(k);
                    bucket.remove(e);
                    if (bucket.isEmpty()) buckets.remove(k);
                    references--;
                }
            }
        }
    }

    // 批量删除留下的空位达到阈值后原地压缩，移动不会改变顺序。
    boolean remove(T value) {
        Entry<T> e = entries.remove(value);
        if (e == null) return false;
        if (!query.results.isEmpty()) query.reset();
        register(e, false);
        layers.set(e.layer, null);
        changes++;
        if (++holes > 64 && holes > entries.size() / 3) {
            int n = 0;
            for (int i = 0; i < layers.size(); i++) {
                Entry<T> live = layers.get(i);
                if (live == null) continue;
                live.layer = n;
                layers.set(n++, live);
            }
            layers.subList(n, layers.size()).clear();
            holes = 0;
        }
        return true;
    }

    // 宽视口与高度重叠场景直接顺序遍历，限制枚举空分区和反复去重的开销。
    List<T> find(float l, float t, float r, float b) {
        query.reset();
        if (!(l < r && t < b)) return query.results;
        int x = tile(l), y = tile(t), endX = tile(r), endY = tile(b);
        int max = Math.max(32, entries.size() / 3);
        if (!SPATIAL_INDEX || entries.size() < 32 || exceeds(x, y, endX, endY, max)) {
            return scan(l, t, r, b);
        }
        // 先数桶内引用，密集视口只走一次全量过滤。
        touched.clear();
        int cost = wide.size();
        for (long i = x; i <= endX; i++) {
            for (long j = y; j <= endY; j++) {
                query.cells++;
                ArrayList<Entry<T>> bucket = buckets.get(key((int) i, (int) j));
                if (bucket == null) continue;
                cost += bucket.size();
                if (cost > max) {
                    touched.clear();
                    return scan(l, t, r, b);
                }
                touched.add(bucket);
            }
        }
        collect(wide, l, t, r, b);
        for (int i = 0; i < touched.size(); i++) collect(touched.get(i), l, t, r, b);
        touched.clear();
        for (int i = query.hits.nextSetBit(0); i >= 0; i = query.hits.nextSetBit(i + 1))
            query.results.add(layers.get(i).value);
        if (VERIFY_SPATIAL_INDEX) verify(l, t, r, b);
        return query.results;
    }

    private void collect(ArrayList<Entry<T>> bucket, float l, float t, float r, float b) {
        for (int i = 0; i < bucket.size(); i++) {
            Entry<T> e = bucket.get(i);
            if (query.visited.get(e.layer)) continue;
            query.visited.set(e.layer);
            query.candidates++;
            if (e.intersects(l, t, r, b)) query.hits.set(e.layer);
        }
    }

    private List<T> scan(float l, float t, float r, float b) {
        query.scanned = true;
        query.candidates = entries.size();
        for (int i = 0; i < layers.size(); i++) {
            Entry<T> e = layers.get(i);
            if (e != null && e.intersects(l, t, r, b)) query.results.add(e.value);
        }
        return query.results;
    }

    // 同一帧核对身份、顺序和总数，不创建额外结果列表。
    private void verify(float l, float t, float r, float b) {
        int n = 0;
        for (Entry<T> e : layers) {
            if (e == null || !e.intersects(l, t, r, b)) continue;
            if (n >= query.results.size() || query.results.get(n++) != e.value)
                throw new AssertionError("空间索引候选缺失或顺序不符");
        }
        if (n != query.results.size()) throw new AssertionError("空间索引出现重复项");
    }

    int size() { return entries.size(); }
    int cellCount() { return buckets.size(); }
    int memberships() { return references; }
    int wideCount() { return wide.size(); }
    int changes() { return changes; }
    SpatialQuery<T> stats() { return query; }
}
