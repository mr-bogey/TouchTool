package top.bogey.touch_tool.ui.task;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.save.task.TaskSummary;
import top.bogey.touch_tool.bean.save.task.TaskSummarySaver;
import top.bogey.touch_tool.databinding.ViewTaskPageBinding;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.ui.DragViewHolderHelper;

public class TaskPageViewAdapter extends RecyclerView.Adapter<TaskPageViewAdapter.ViewHolder> {
    private final TaskView taskView;
    final List<String> tags = new ArrayList<>();
    private boolean search = false;
    private Page initialPage;
    private final Set<ViewHolder> attachedPages = new HashSet<>();
    private final Set<TaskPageItemRecyclerViewAdapter> adapters = new HashSet<>();
    // 列表加载完成回调：主界面据此把「设置」页预热挪到列表就绪之后
    private Runnable loadFinishedListener;

    record Page(String tag, List<String> ids, List<TaskSummary> summaries) {
        // 分组和搜索共用摘要快照，直接按最终顺序显示。
        static Page read(TaskSaver saver, String tag, boolean search) {
            List<String> ids = search ? saver.searchTaskIds(tag) : saver.getTaskIds(tag);
            List<TaskSummary> summaries = new ArrayList<>(ids.size());
            for (String id : ids) summaries.add(TaskSummarySaver.getInstance().get(id));
            return new Page(tag, ids, summaries);
        }
    }

    public TaskPageViewAdapter(TaskView taskView) {
        this.taskView = taskView;
    }

    public void setOnLoadFinishedListener(Runnable listener) {
        this.loadFinishedListener = listener;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ViewHolder viewHolder = new ViewHolder(ViewTaskPageBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        TaskSaver.getInstance().addListener(viewHolder.adapter);
        adapters.add(viewHolder.adapter);
        return viewHolder;
    }

    @Override
    public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) {
        super.onDetachedFromRecyclerView(recyclerView);
        for (TaskPageItemRecyclerViewAdapter adapter : adapters) {
            if (adapter == null) continue;
            TaskSaver.getInstance().removeListener(adapter);
        }
    }

    // 任务页常驻，蓝图覆盖列表时子项不会 detach。监听页面所在窗口的布局以暂停隐藏列表。
    @Override
    public void onViewAttachedToWindow(@NonNull ViewHolder holder) {
        super.onViewAttachedToWindow(holder);
        attachedPages.add(holder);
        holder.adapter.refreshSelection();
        holder.root.getViewTreeObserver().addOnGlobalLayoutListener(holder);
        holder.onGlobalLayout();
    }

    @Override
    public void onViewDetachedFromWindow(@NonNull ViewHolder holder) {
        attachedPages.remove(holder);
        holder.root.getViewTreeObserver().removeOnGlobalLayoutListener(holder);
        holder.adapter.setDetailsVisible(false);
        super.onViewDetachedFromWindow(holder);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.refresh(tags.get(position));
    }

    @Override
    public int getItemCount() {
        return tags.size();
    }

    // 翻页复用期间，上一组的槽位不能参与新分组的全选。
    void toggleAll(int position) {
        if (position < 0 || position >= tags.size()) return;
        for (ViewHolder holder : attachedPages) {
            if (holder.getBindingAdapterPosition() == position && holder.pageReady) {
                holder.adapter.toggleAll();
                return;
            }
        }
    }

    // 同时更新相邻页面，避免跨分组切换时残留勾选。
    void refreshSelection() {
        for (ViewHolder page : attachedPages) page.adapter.refreshSelection();
    }

    public void setTags(List<String> tags, Page initialPage) {
        search = false;
        if (Objects.equals(tags, this.tags)) return;
        this.initialPage = initialPage;
        int oldSize = this.tags.size();
        int newSize = tags.size();
        this.tags.clear();
        this.tags.addAll(tags);
        notifyItemRangeChanged(0, Math.min(oldSize, newSize));
        if (oldSize < newSize) {
            notifyItemRangeInserted(oldSize, newSize - oldSize);
        } else if (oldSize > newSize) {
            notifyItemRangeRemoved(newSize, oldSize - newSize);
        }
    }

    public void search(String name) {
        search = true;
        initialPage = null;
        int oldSize = this.tags.size();
        int newSize = 1;
        tags.clear();
        tags.add(name);
        notifyItemRangeChanged(0, Math.min(oldSize, newSize));
        if (oldSize < newSize) {
            notifyItemRangeInserted(oldSize, newSize - oldSize);
        } else if (oldSize > newSize) {
            notifyItemRangeRemoved(newSize, oldSize - newSize);
        }
    }

    public class ViewHolder extends RecyclerView.ViewHolder implements android.view.ViewTreeObserver.OnGlobalLayoutListener {
        private final TaskPageItemRecyclerViewAdapter adapter;
        private final ViewTaskPageBinding binding;
        private final View root;
        private boolean searching;
        private boolean pageReady;
        // 切分组后丢弃旧快照。
        private int loadGeneration = 0;

        public ViewHolder(@NonNull ViewTaskPageBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            root = binding.getRoot();

            adapter = new TaskPageItemRecyclerViewAdapter(taskView);
            adapter.setStateListener(this::updateEmptyState);
            // 页面刚建、列表还没数据：先显示进度，别给用户一块空白
            adapter.setLoading(true);
            binding.tasksBox.setAdapter(adapter);
            // 列表位是先占好再回填的，位置不会变，插入/移动动画只会让卡片在首屏叠成一团
            binding.tasksBox.setItemAnimator(null);
            DragViewHolderHelper helper = new DragViewHolderHelper(DragViewHolderHelper.HORIZONTAL | DragViewHolderHelper.VERTICAL, adapter);
            ItemTouchHelper touchHelper = new ItemTouchHelper(helper);
            touchHelper.attachToRecyclerView(binding.tasksBox);
            adapter.setHelper(touchHelper);

            // 空分类提示与顶栏「导入任务」走同一个入口
            binding.emptyImportButton.setOnClickListener(v -> taskView.importTask());
            adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
                @Override
                public void onChanged() {
                    updateEmptyState();
                }

                @Override
                public void onItemRangeInserted(int positionStart, int itemCount) {
                    updateEmptyState();
                }

                @Override
                public void onItemRangeRemoved(int positionStart, int itemCount) {
                    updateEmptyState();
                }
            });
            updateEmptyState();
        }

        // 只在可见性跨界时处理当前已挂载的槽位。
        @Override
        public void onGlobalLayout() {
            adapter.setDetailsVisible(root.isShown());
        }

        public void refresh(String tag) {
            pageReady = false;
            searching = search;
            final boolean searchMode = searching;
            final int generation = ++loadGeneration;
            Page prepared = initialPage;
            if (!searchMode && prepared != null && prepared.tag().equals(tag)) {
                initialPage = null;
                showPage(prepared);
                return;
            }
            ThreadUtil.execute(() -> {
                Page page = Page.read(TaskSaver.getInstance(), tag, searchMode);
                root.post(() -> {
                    if (generation == loadGeneration) showPage(page);
                });
            });
        }

        // 摘要到达即可显示列表，后续详情由实际挂载到屏幕的卡片请求。
        private void showPage(Page page) {
            pageReady = true;
            adapter.showPage(page.tag(), page.ids(), page.summaries());
            if (loadFinishedListener != null) loadFinishedListener.run();
        }

        // 列表空时显示提示：解析中显示进度，只有解析完仍为空才显示「该分类没有任务」
        private void updateEmptyState() {
            boolean loading = adapter.isLoading();
            boolean empty = adapter.getItemCount() == 0;
            binding.loadingBox.setVisibility(loading && empty ? View.VISIBLE : View.GONE);
            binding.emptyBox.setVisibility(!loading && empty ? View.VISIBLE : View.GONE);
            binding.emptyText.setText(searching ? R.string.task_search_empty : R.string.task_empty);
            // 搜索没有结果时只显示「没有找到」，不提示新建/导入
            binding.emptyDesc.setVisibility(searching ? View.GONE : View.VISIBLE);
            binding.emptyImportButton.setVisibility(searching ? View.GONE : View.VISIBLE);
        }
    }
}
