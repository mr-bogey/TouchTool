package top.bogey.touch_tool.ui.task;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.flexbox.FlexDirection;
import com.google.android.flexbox.FlexWrap;
import com.google.android.flexbox.FlexboxLayoutManager;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.TagSaver;
import top.bogey.touch_tool.databinding.ViewTagListBinding;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.TagNameUtil;
import top.bogey.touch_tool.utils.ui.DragViewHolderHelper;

public class TagView extends BottomSheetDialog {
    private final TaskView taskView;

    public TagView(@NonNull Context context, TaskView taskView, List<Task> tasks) {
        super(context);
        this.taskView = taskView;

        ViewTagListBinding binding = ViewTagListBinding.inflate(LayoutInflater.from(context));
        setContentView(binding.getRoot());

        BottomSheetBehavior<FrameLayout> behavior = getBehavior();
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        behavior.setSkipCollapsed(true);

        TagViewAdapter adapter = new TagViewAdapter(taskView, tasks);
        binding.tagBox.setAdapter(adapter);
        FlexboxLayoutManager layoutManager = (FlexboxLayoutManager) binding.tagBox.getLayoutManager();
        if (layoutManager != null) {
            layoutManager.setFlexWrap(FlexWrap.WRAP);
            layoutManager.setFlexDirection(FlexDirection.ROW);
        }
        DragViewHolderHelper helper = new DragViewHolderHelper(DragViewHolderHelper.HORIZONTAL | DragViewHolderHelper.VERTICAL, adapter);
        ItemTouchHelper touchHelper = new ItemTouchHelper(helper);
        touchHelper.attachToRecyclerView(binding.tagBox);

        // 空标签提示随列表数量切换
        binding.emptyText.setVisibility(adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
        adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override
            public void onChanged() {
                updateEmptyState(binding, adapter);
            }

            @Override
            public void onItemRangeInserted(int positionStart, int itemCount) {
                updateEmptyState(binding, adapter);
            }

            @Override
            public void onItemRangeRemoved(int positionStart, int itemCount) {
                updateEmptyState(binding, adapter);
            }
        });

        binding.addButton.setOnClickListener(v -> AppUtil.showEditDialog(context, R.string.task_tag_add, "", result -> {
            if (result == null) return;
            String tag = result.trim();
            if (!TagNameUtil.check(context, tag)) return;
            if (!TagSaver.getInstance().addTag(tag)) {
                Toast.makeText(context, R.string.tag_exists, Toast.LENGTH_SHORT).show();
                return;
            }
            adapter.addTag(tag);
        }));

        MainActivity activity = MainApplication.getInstance().getActivity();
        View decorView = activity.getWindow().getDecorView();
        behavior.setMaxWidth(decorView.getWidth());
    }

    private void updateEmptyState(ViewTagListBinding binding, TagViewAdapter adapter) {
        binding.emptyText.setVisibility(adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onDetachedFromWindow() {
        taskView.hideBottomBar();
        super.onDetachedFromWindow();
    }
}
