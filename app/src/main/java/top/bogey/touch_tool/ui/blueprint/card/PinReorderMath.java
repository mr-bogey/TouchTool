package top.bogey.touch_tool.ui.blueprint.card;

import java.util.List;

/**
 * 针脚拖动排序的纯数学：让位进度、相邻格位、换位守卫与顺序写回。
 * 只做数值与列表推导、不碰 View，避免「拖一行换几个格位、哪些行不许换、重排后针脚怎么回写」
 * 这些判断散在 RecyclerView 的回调里，只靠手感才能验证。
 */
public final class PinReorderMath {
    // 指尖走过被拖行的多少比例才提交换位：剩下的一段交给换位动画，画面是连续的
    public static final float MOVE_THRESHOLD = 0.5f;
    // 让位最多推到九成：平移量与换位后的格位完全相同的话，ItemAnimator 会认为不用动画、
    // 也就不会把这段平移清零，那一行会一直停在偏移位置上（拖得飞快时一个事件就能推满一整行）
    public static final float MAX_LET_GAP = 0.9f;

    private PinReorderMath() {
    }

    /**
     * 让位进度：指尖沿拖动轴越过当前格位边界的距离占被拖行长度的比例，夹在 0~1。
     *
     * @param offset        沿拖动轴的位移（只取大小，方向由调用方判定）
     * @param draggedExtent 被拖动行在该轴上的长度
     * @return 0 表示还没越过格位边界，1 表示已经走出整整一行
     */
    public static float progress(float offset, float draggedExtent) {
        if (draggedExtent <= 0f) return 0f;
        float value = Math.abs(offset) / draggedExtent;
        if (value <= 0f) return 0f;
        if (value >= 1f) return 1f;
        return value;
    }

    /**
     * 拖动轴上的分量：竖直针脚的列表横向排布（拖动轴是横轴），水平针脚的列表纵向排布。
     *
     * @param horizontal 列表是否横向排布
     */
    public static float axisOffset(float x, float y, boolean horizontal) {
        return horizontal ? x : y;
    }

    /**
     * 相邻行要让出的距离：方向与被拖动行相反，进度满一格时正好让出一整行。
     * 让满时该行的视觉位置正好等于换位后的格位，换位那一刻不会跳；最多推到 {@link #MAX_LET_GAP}。
     *
     * @param direction        拖动方向，1 为向后（下/右），-1 为向前（上/左）
     * @param progress         让位进度（见 {@link #progress}）
     * @param neighborExtent   相邻行在该轴上的长度
     * @return 该行 translation 的目标值，0 表示不需要让位
     */
    public static float letGapOffset(int direction, float progress, float neighborExtent) {
        if (direction == 0 || neighborExtent <= 0f) return 0f;
        if (progress <= 0f) return 0f;
        float value = Math.min(MAX_LET_GAP, progress) * neighborExtent;
        return -direction * value;
    }

    /**
     * 拖动方向上的相邻格位下标。
     *
     * @return 越界（首/末行）或方向为 0 时返回 -1
     */
    public static int neighborIndex(int from, int direction, int count) {
        if (direction == 0 || from < 0 || from >= count) return -1;
        int index = from + direction;
        if (index < 0 || index >= count) return -1;
        return index;
    }

    /**
     * 这次换位能不能提交：区间内每一行都必须可拖动（默认针脚所在行不许排序）。
     *
     * @param movable 每个格位是否可拖动，下标即格位
     */
    public static boolean canMove(int from, int to, boolean[] movable) {
        if (movable == null || movable.length == 0) return false;
        if (from == to) return false;
        int min = Math.min(from, to);
        int max = Math.max(from, to);
        if (min < 0 || max >= movable.length) return false;
        for (int i = min; i <= max; i++) {
            if (!movable[i]) return false;
        }
        return true;
    }

    /**
     * 把重排后的针脚按原占位写回：只有参与排序的那些槽位会被替换，默认针脚的位置不动。
     * 用引用比较（Pin 没有值语义），数量对不上就整体放弃，避免只写一半把顺序弄坏。
     *
     * @param target 针脚列表本身（就地改）
     * @param before 排序前的拖动针脚顺序
     * @param after  排序后的拖动针脚顺序
     * @return 是否写回成功；false 时 target 不会发生任何改动
     */
    public static <T> boolean writeBack(List<T> target, List<T> before, List<T> after) {
        if (before.size() != after.size() || before.isEmpty()) return false;
        int[] slots = new int[before.size()];
        int found = 0;
        for (int i = 0; i < target.size() && found < slots.length; i++) {
            if (containsSame(before, target.get(i))) slots[found++] = i;
        }
        if (found != slots.length) return false;
        for (int i = 0; i < slots.length; i++) {
            target.set(slots[i], after.get(i));
        }
        return true;
    }

    // 引用比较：同一个针脚对象才算同一个针脚
    private static <T> boolean containsSame(List<T> list, T value) {
        for (T item : list) {
            if (item == value) return true;
        }
        return false;
    }
}
