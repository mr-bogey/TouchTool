package top.bogey.touch_tool.utils.ui;

import android.content.Context;
import android.util.AttributeSet;

import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.StaggeredGridLayoutManager;

import top.bogey.touch_tool.utils.AppLog;

/**
 * 在瀑布流的列归属恢复前阻止回收和间隙检查。
 *
 * <p>RecyclerView 1.2.1 的滚动停止回调是
 * {@code onScrollStateChanged → checkForGaps → hasGapsToFix → checkSpanForGap → Span.getStartLine()
 * → calculateCachedStart()}，最后一跳直接取 {@code mViews.get(0)}，不做空判断；
 * 列表所在页面被回收再挂回来时，库在 detach 里把各 span 清空（子 View 还留着），
 * 此时滚停回调可能读到空列，惯性滚动的回收也要求每个子项已有列归属。
 */
public class SafeStaggeredGridLayoutManager extends StaggeredGridLayoutManager {
    private static final String TAG = "StaggeredGrid";
    private RecyclerView attachedList;
    private boolean waitingForSpanLayout;
    private final Runnable rebuildSpans = this::invalidateSpanAssignments;

    public SafeStaggeredGridLayoutManager(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public SafeStaggeredGridLayoutManager(int spanCount, int orientation) {
        super(spanCount, orientation);
    }

    @Override
    public void onAttachedToWindow(RecyclerView view) {
        super.onAttachedToWindow(view);
        attachedList = view;
        if (waitingForSpanLayout) view.requestLayout();
    }

    @Override
    public void onDetachedFromWindow(RecyclerView view, RecyclerView.Recycler recycler) {
        // 父类会清空列，但子项可能仍留在 RecyclerView。
        waitingForSpanLayout = true;
        view.removeCallbacks(rebuildSpans);
        attachedList = null;
        super.onDetachedFromWindow(view, recycler);
    }

    @Override
    public void onLayoutCompleted(RecyclerView.State state) {
        super.onLayoutCompleted(state);
        waitingForSpanLayout = false;
        if (attachedList != null) attachedList.removeCallbacks(rebuildSpans);
    }

    @Override
    public int scrollVerticallyBy(int dy, RecyclerView.Recycler recycler, RecyclerView.State state) {
        return spansReady() ? super.scrollVerticallyBy(dy, recycler, state) : 0;
    }

    @Override
    public int scrollHorizontallyBy(int dx, RecyclerView.Recycler recycler, RecyclerView.State state) {
        return spansReady() ? super.scrollHorizontallyBy(dx, recycler, state) : 0;
    }

    @Override
    public void onScrollStateChanged(int state) {
        if (state == RecyclerView.SCROLL_STATE_IDLE && !spansReady()) return;
        try {
            super.onScrollStateChanged(state);
        } catch (IndexOutOfBoundsException e) {
            // span 已清空但子 View 还挂着：跳过这一帧的间隙检查，列表本身不受影响
            AppLog.e(TAG, "滚停检查间隙越界，已跳过（StaggeredGridLayoutManager 已知缺陷）", e);
        }
    }

    // 公开索引为 -1 表示子项尚未分配列。把重排放到滚动回调之外，等布局恢复后再继续。
    private boolean spansReady() {
        if (waitingForSpanLayout) return false;
        for (int i = 0, count = getChildCount(); i < count; i++) {
            if (getChildAt(i).getLayoutParams() instanceof LayoutParams params) {
                int span = params.getSpanIndex();
                if (span >= 0 && span < getSpanCount()) continue;
            }
            waitingForSpanLayout = true;
            if (attachedList != null) attachedList.postOnAnimation(rebuildSpans);
            else invalidateSpanAssignments();
            return false;
        }
        return true;
    }
}
