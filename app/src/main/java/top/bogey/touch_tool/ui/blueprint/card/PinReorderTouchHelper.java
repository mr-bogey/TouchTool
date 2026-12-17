package top.bogey.touch_tool.ui.blueprint.card;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

import top.bogey.touch_tool.utils.ui.DragViewHolderHelper;
import top.bogey.touch_tool.utils.ui.IDragAbleRecycleViewAdapter;

// 针脚拖动排序：长按开始抓顺序、松手结束记一条撤销命令
// 拖动中把要换过去的相邻行按指尖位移连续让开（位移只写 translation，不改行序），
// 换位时这一行已经让到新格位上，ItemTouchHelper 的换位动画只补剩下的一小段，所以画面是连续的
public class PinReorderTouchHelper extends DragViewHolderHelper {
    // 让位行落回原位的时长，与针脚列表的换位动画保持一致
    private static final long SETTLE_DURATION = 120L;

    private final ActionCard card;
    // 只有动态针脚列表支持连续让位；自定义卡片/列表卡的适配器只走通用拖动
    @Nullable
    private final DynamicPinsActionAdapter rowAdapter;

    // 正在让位的相邻行
    private View letGapRow;
    // 正在落回原位的行与它的动画：再次让位前要先停掉，免得两段动画抢同一个 translation
    private View settlingRow;
    private ValueAnimator settleAnimator;
    // 拖动中的行与它上一帧所在的格位：格位变了说明刚换过位
    @Nullable
    private RecyclerView.ViewHolder draggedHolder;
    private int draggedPosition = RecyclerView.NO_POSITION;
    // 拖动起点在父容器里的坐标：换位后被拖行的格位会挪，只有拿它才能算出累计拖动方向
    private int dragStartLeft;
    private int dragStartTop;

    public PinReorderTouchHelper(int dragDirs, IDragAbleRecycleViewAdapter adapter, ActionCard card) {
        super(dragDirs, adapter);
        this.card = card;
        this.rowAdapter = adapter instanceof DynamicPinsActionAdapter dynamicAdapter ? dynamicAdapter : null;
    }

    // 指尖走过半行就换位：前一半是相邻行跟着指尖让开，后一半交给 120ms 的换位动画补完
    @Override
    public float getMoveThreshold(@NonNull RecyclerView.ViewHolder viewHolder) {
        return PinReorderMath.MOVE_THRESHOLD;
    }

    // 默认实现要「整行都被拖过去」才认领目标，换位会拖到一整行才发生；这里直接认拖动方向上的相邻行
    @Override
    public RecyclerView.ViewHolder chooseDropTarget(@NonNull RecyclerView.ViewHolder selected,
                                                    @NonNull List<RecyclerView.ViewHolder> dropTargets,
                                                    int curX, int curY) {
        if (rowAdapter == null) return super.chooseDropTarget(selected, dropTargets, curX, curY);

        int from = selected.getBindingAdapterPosition();
        if (from == RecyclerView.NO_POSITION) return null;

        int direction = dragDirection(selected.itemView, curX - selected.itemView.getLeft(), curY - selected.itemView.getTop());
        int target = PinReorderMath.neighborIndex(from, direction, rowAdapter.getItemCount());
        if (target < 0) return null;
        for (RecyclerView.ViewHolder candidate : dropTargets) {
            if (candidate.getBindingAdapterPosition() == target) return candidate;
        }
        return null;
    }

    @Override
    public void onSelectedChanged(@Nullable RecyclerView.ViewHolder viewHolder, int actionState) {
        super.onSelectedChanged(viewHolder, actionState);
        // 通用适配器没有让位能力，只记录一次拖动的撤销边界
        if (rowAdapter == null) {
            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) card.beginPinReorder();
            else if (actionState == ItemTouchHelper.ACTION_STATE_IDLE) card.commitPinReorder();
            return;
        }
        if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
            draggedHolder = viewHolder;
            draggedPosition = viewHolder == null ? RecyclerView.NO_POSITION : viewHolder.getBindingAdapterPosition();
            dragStartLeft = viewHolder == null ? 0 : viewHolder.itemView.getLeft();
            dragStartTop = viewHolder == null ? 0 : viewHolder.itemView.getTop();
            card.beginPinReorder();
        } else if (actionState == ItemTouchHelper.ACTION_STATE_IDLE) {
            // 抬手这一帧如果刚换过位，让位行已经落到新格位上，位移要留给 ItemAnimator，不能在这里落回
            int current = draggedHolder == null ? RecyclerView.NO_POSITION : draggedHolder.getBindingAdapterPosition();
            boolean swapped = current != RecyclerView.NO_POSITION && current != draggedPosition;
            if (letGapRow != null && !swapped) settleRow(letGapRow);
            letGapRow = null;
            draggedHolder = null;
            draggedPosition = RecyclerView.NO_POSITION;
            card.commitPinReorder();
        }
    }

    @Override
    public void onChildDraw(@NonNull Canvas canvas, @NonNull RecyclerView recyclerView,
                            @NonNull RecyclerView.ViewHolder viewHolder, float dX, float dY,
                            int actionState, boolean isCurrentlyActive) {
        super.onChildDraw(canvas, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive);
        // 只在实际拖动的那一帧推让位；抬手后的归位动画交给 ItemTouchHelper 自己
        if (rowAdapter == null) return;
        if (actionState != ItemTouchHelper.ACTION_STATE_DRAG || !isCurrentlyActive) return;
        updateLetGap(recyclerView, viewHolder, dX, dY);
    }

    // 把拖动方向上的相邻行按指尖位移让开
    private void updateLetGap(RecyclerView recyclerView, RecyclerView.ViewHolder holder, float dX, float dY) {
        boolean horizontal = rowAdapter.isHorizontalLayout();
        int from = holder.getBindingAdapterPosition();
        boolean swapped = draggedPosition != RecyclerView.NO_POSITION && from != draggedPosition;
        draggedPosition = from;

        int direction = dragDirection(holder.itemView, dX, dY);
        int neighbor = from == RecyclerView.NO_POSITION ? -1
                : PinReorderMath.neighborIndex(from, direction, rowAdapter.getItemCount());

        // 只对可拖动的相邻行让位：跨默认针脚的换位本来就不会提交，别让它先动起来
        View neighborRow = null;
        if (neighbor >= 0 && rowAdapter.isDragRowAt(neighbor)) {
            RecyclerView.ViewHolder neighborHolder = recyclerView.findViewHolderForAdapterPosition(neighbor);
            if (neighborHolder != null) neighborRow = neighborHolder.itemView;
        }

        // 让位行换人或消失：刚换过位就把位移留给 ItemAnimator 当动画起点，
        // 否则就是手指退回/换了目标行，让它自己落回原位
        if (letGapRow != null && letGapRow != neighborRow) {
            View row = letGapRow;
            letGapRow = null;
            if (swapped) {
                rowAdapter.invalidateSlotCacheOf(row);
            } else {
                settleRow(row);
            }
        }
        if (neighborRow == null) return;

        // 让位进度用「指尖越过当前格位边界的距离」算；让位距离按邻居自己的一行算，
        // 让满整整一行时它的视觉位置正好等于换位后的格位
        float along = PinReorderMath.axisOffset(dX, dY, horizontal);
        float draggedExtent = PinReorderMath.axisOffset(holder.itemView.getWidth(), holder.itemView.getHeight(), horizontal);
        float neighborExtent = PinReorderMath.axisOffset(neighborRow.getWidth(), neighborRow.getHeight(), horizontal);
        float progress = PinReorderMath.progress(along * direction, draggedExtent);
        float gap = PinReorderMath.letGapOffset(direction, progress, neighborExtent);
        // 这一行可能还在落回原位的动画里，先停掉再直接写位移
        if (settlingRow == neighborRow) cancelSettle();
        neighborRow.setTranslationX(horizontal ? gap : 0f);
        neighborRow.setTranslationY(horizontal ? 0f : gap);
        rowAdapter.invalidateSlotCacheOf(neighborRow);
        letGapRow = neighborRow;
    }

    // 累计拖动方向：1 为向后（下/右），-1 为向前（上/左）。
    // 不能直接取 dX/dY 的符号：ItemTouchHelper 每换一次位，被拖行的格位就挪一行，它的 translation 会反号
    private int dragDirection(View row, float dX, float dY) {
        if (row == null) return 0;
        boolean horizontal = rowAdapter.isHorizontalLayout();
        float offset = PinReorderMath.axisOffset(row.getLeft() + dX, row.getTop() + dY, horizontal)
                - PinReorderMath.axisOffset(dragStartLeft, dragStartTop, horizontal);
        if (offset > 0f) return 1;
        if (offset < 0f) return -1;
        return 0;
    }

    // 让位行落回原位：手指退回、换目标或取消拖动时用，时长与换位动画一致
    private void settleRow(final View row) {
        if (settlingRow == row) cancelSettle();
        final float fromX = row.getTranslationX();
        final float fromY = row.getTranslationY();
        rowAdapter.invalidateSlotCacheOf(row);
        if (fromX == 0f && fromY == 0f) return;

        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(SETTLE_DURATION);
        animator.addUpdateListener(animation -> {
            float left = 1f - (float) animation.getAnimatedValue();
            row.setTranslationX(fromX * left);
            row.setTranslationY(fromY * left);
            // 行还在动，槽位坐标每帧都在变
            rowAdapter.invalidateSlotCacheOf(row);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                row.setTranslationX(0f);
                row.setTranslationY(0f);
                rowAdapter.invalidateSlotCacheOf(row);
                if (settleAnimator == animation) {
                    settleAnimator = null;
                    settlingRow = null;
                }
            }
        });
        settleAnimator = animator;
        settlingRow = row;
        animator.start();
    }

    private void cancelSettle() {
        ValueAnimator animator = settleAnimator;
        settleAnimator = null;
        settlingRow = null;
        if (animator != null) animator.cancel();
    }
}
