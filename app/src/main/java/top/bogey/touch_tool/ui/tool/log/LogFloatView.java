package top.bogey.touch_tool.ui.tool.log;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.RectF;
import android.text.Editable;
import android.util.Size;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.save.log.LogSave;
import top.bogey.touch_tool.bean.save.log.LogSaveListener;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.FloatLogBinding;
import top.bogey.touch_tool.ui.custom.ChoiceMenu;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

@SuppressLint("ViewConstructor")
public class LogFloatView extends FrameLayout implements FloatInterface, LogSaveListener {
    private final FloatLogBinding binding;
    private final LogFloatViewAdapter adapter;
    private final String tag = LogFloatView.class.getName();

    private final int minWidth, minHeight;
    private int maxWidth, maxHeight;

    private volatile Task task;
    // 为布局与绘制留出时间，仍合并同一批写入通知。
    private static final long REFRESH_DELAY_MS = 48;
    private final AtomicBoolean refreshPending = new AtomicBoolean();
    private final Runnable refresh = () -> {
        refreshPending.set(false);
        refreshLogs();
    };
    private int originWidth = 0, originHeight = 0;
    private int width = 0, height = 0;

    private float lastX = 0, lastY = 0;
    private boolean canDrag = false;
    private boolean dragging = false;
    private boolean expanded = true;

    @SuppressLint("ClickableViewAccessibility")
    public LogFloatView(@NonNull Context context) {
        this(context, null);
    }

    @SuppressLint("ClickableViewAccessibility")
    public LogFloatView(@NonNull Context context, @Nullable Task task) {
        super(context);
        this.task = task;

        minWidth = (int) DisplayUtil.dp2px(context, 168);
        // 顶部操作、两行搜索工具和列表边距之外，至少露出一条普通日志。
        minHeight = (int) DisplayUtil.dp2px(context, 168);
        binding = FloatLogBinding.inflate(LayoutInflater.from(context), this, true);
        updateWindowLimits();
        adapter = new LogFloatViewAdapter();
        if (task == null) binding.title.setContentDescription(context.getString(R.string.control_log_task));

        binding.title.setOnClickListener(v -> {
            List<Task> validTasks = new ArrayList<>();
            List<String> names = new ArrayList<>();
            int selected = -1;
            for (Task entry : TaskSaver.getInstance().getTasks()) {
                if (!entry.isEnable()) continue;
                if (this.task != null && entry.getId().equals(this.task.getId())) selected = validTasks.size();
                validTasks.add(entry);
                names.add(entry.getTitle());
            }
            ChoiceMenu.show(v, names, selected, position -> {
                this.task = validTasks.get(position);
                binding.title.setContentDescription(null);
                binding.title.setText(this.task.getTitle());
                showTaskLogs();
            });
        });

        binding.closeButton.setOnClickListener(v -> dismiss());

        binding.exportButton.setOnClickListener(v -> {
            adapter.refreshLogs();
            StringBuilder builder = new StringBuilder();
            for (LogInfo log : adapter.getLogs()) {
                builder.append("[").append(AppUtil.formatDateTime(context, log.getTime(), false, false)).append("] ");
                if (log.getLogObject() instanceof ActionLog actionLog) {
                    builder.append("[").append(actionLog.isExecute() ? "->" : "<-").append("] ");
                }
                builder.append(log.getLog());
                if (log.getLogObject() instanceof ActionLog actionLog) {
                    builder.append(" ").append(actionLog.getValues().values());
                }
                builder.append("\n");
            }
            AppUtil.shareText(context, builder.toString());
        });

        binding.expandButton.setOnClickListener(v -> {
            expanded = !expanded;
            if (expanded) {
                binding.contentBox.setVisibility(VISIBLE);
                int margin = (int) DisplayUtil.dp2px(context, 8);
                DisplayUtil.setViewMargin(binding.expandButton, margin, 0, 0, 0);
                ViewGroup.LayoutParams params = binding.getRoot().getLayoutParams();
                params.width = width;
                params.height = height;
                binding.getRoot().setLayoutParams(params);
                binding.expandButton.setIconResource(R.drawable.icon_zoom_in_map);
                binding.expandButton.setContentDescription(getContext().getString(R.string.control_collapse_window));
            } else {
                binding.contentBox.setVisibility(GONE);
                DisplayUtil.setViewMargin(binding.expandButton, 0, 0, 0, 0);
                ViewGroup.LayoutParams params = binding.getRoot().getLayoutParams();
                width = params.width;
                height = params.height;
                params.width = binding.expandButton.getWidth();
                params.height = binding.expandButton.getHeight();
                binding.getRoot().setLayoutParams(params);
                // 收起后只剩一个按钮，用「任务日志」的功能图标，别让人认不出这是什么窗口
                binding.expandButton.setIconResource(R.drawable.icon_note_stack);
                binding.expandButton.setContentDescription(getContext().getString(R.string.control_expand_window));

            }
            FloatWindow.updateLayoutParam(tag);
        });

        binding.recyclerView.setItemAnimator(null);
        binding.recyclerView.setAdapter(adapter);

        if (task != null) {
            binding.title.setText(task.getTitle());
            showTaskLogs();
        }

        binding.searchEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                adapter.clearSelection();
            }
        });

        binding.preButton.setOnClickListener(v -> searchLog(false));
        binding.nextButton.setOnClickListener(v -> searchLog(true));
        binding.pinyinCheck.addOnCheckedChangeListener((buttonView, isChecked) -> SettingSaver.BLUEPRINT_SEARCH_WITH_PINYIN.set(isChecked));
        binding.pinyinCheck.setChecked(SettingSaver.BLUEPRINT_SEARCH_WITH_PINYIN.get());
        binding.posCheck.addOnCheckedChangeListener((buttonView, isChecked) -> SettingSaver.BLUEPRINT_SEARCH_WITH_POSITION.set(isChecked));
        binding.posCheck.setChecked(SettingSaver.BLUEPRINT_SEARCH_WITH_POSITION.get());
        binding.caseCheck.addOnCheckedChangeListener((buttonView, isChecked) -> SettingSaver.BLUEPRINT_SEARCH_WITH_CASE.set(isChecked));
        binding.caseCheck.setChecked(SettingSaver.BLUEPRINT_SEARCH_WITH_CASE.get());
        binding.regCheck.addOnCheckedChangeListener((buttonView, isChecked) -> SettingSaver.BLUEPRINT_SEARCH_WITH_REGEX.set(isChecked));
        binding.regCheck.setChecked(SettingSaver.BLUEPRINT_SEARCH_WITH_REGEX.get());

        binding.clearButton.setOnClickListener(v -> {
            if (this.task == null) return;
            LogSaver.getInstance().clearLog(this.task.getId());
            showTaskLogs();
        });
    }

    // 初次打开和旋转都按当前屏幕限制展开尺寸，收起时只更新待恢复的宽高。
    private void updateWindowLimits() {
        Size size = DisplayUtil.getScreenSize(getContext());
        maxWidth = size.getWidth();
        maxHeight = (int) (size.getHeight() * 0.8f);
        if (expanded) {
            ViewGroup.LayoutParams params = binding.getRoot().getLayoutParams();
            params.width = Math.min(params.width, maxWidth);
            params.height = Math.min(params.height, maxHeight);
            binding.getRoot().setLayoutParams(params);
        } else {
            width = Math.min(width, maxWidth);
            height = Math.min(height, maxHeight);
        }
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateWindowLimits();
    }

    private void searchLog(boolean isNext) {
        String s = "";
        Editable text = binding.searchEdit.getText();
        if (text != null) s = text.toString();
        int index = adapter.searchLog(s, isNext);
        if (index >= 0) binding.recyclerView.scrollToPosition(index);
        else scrollToEnd();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (originWidth == 0 || originHeight == 0) {
            originWidth = binding.getRoot().getWidth();
            originHeight = binding.getRoot().getHeight();
            originWidth = Math.max(1, originWidth);
            originHeight = Math.max(1, originHeight);

            width = binding.expandButton.getWidth();
            height = binding.expandButton.getHeight();
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        float x = event.getRawX();
        float y = event.getRawY();
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            canDrag = false;
            int[] location = new int[2];
            binding.recyclerView.getLocationOnScreen(location);
            if (new RectF(location[0], location[1], location[0] + binding.recyclerView.getWidth(), location[1] + binding.recyclerView.getHeight()).contains(x, y)) {
                FloatWindow.setDragAble(tag, false);
                return super.onInterceptTouchEvent(event);
            }

            location = new int[2];
            binding.dragImage.getLocationOnScreen(location);
            if (new RectF(location[0], location[1], location[0] + binding.dragImage.getWidth(), location[1] + binding.dragImage.getHeight()).contains(x, y)) {
                FloatWindow.setDragAble(tag, false);
                lastX = 0;
                lastY = 0;
                canDrag = true;
                return super.onInterceptTouchEvent(event);
            }
            FloatWindow.setDragAble(tag, true);
        } else if (event.getAction() == MotionEvent.ACTION_MOVE) {
            if (!canDrag) return false;
            if ((lastX == 0 && lastY == 0) || (lastX == x && lastY == y)) {
                lastX = x;
                lastY = y;
                return false;
            }
            dragging = true;
            return true;
        }
        return super.onInterceptTouchEvent(event);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float x = event.getRawX();
        float y = event.getRawY();
        switch (event.getAction()) {
            case MotionEvent.ACTION_MOVE -> {
                float dx = x - lastX;
                float dy = y - lastY;
                ViewGroup.LayoutParams params = binding.getRoot().getLayoutParams();
                if (params.width <= 0) params.width = originWidth;
                if (params.height <= 0) params.height = originHeight;
                params.width += (int) dx;
                params.height += (int) dy;
                params.width = Math.clamp(params.width, Math.min(minWidth, maxWidth), maxWidth);
                params.height = Math.clamp(params.height, Math.min(minHeight, maxHeight), maxHeight);
                binding.getRoot().setLayoutParams(params);
                FloatWindow.updateLayoutParam(tag);
                lastX = x;
                lastY = y;
                return true;
            }

            case MotionEvent.ACTION_UP -> {
                if (dragging) {
                    dragging = false;
                    FloatWindow.setDragAble(tag, true);
                }
                return true;
            }
        }
        return false;
    }

    @Override
    public void show() {
        Size size = DisplayUtil.getScreenSize(getContext());
        FloatWindow.with(MainApplication.getInstance().getService())
                .setLayout(this)
                .setTag(tag)
                .setSpecial(true)
                .setLocation(EAnchor.BOTTOM_CENTER, 0, -size.getHeight() / 4)
                .setExistEditText(true)
                .show();
    }

    @Override
    public void dismiss() {
        FloatWindow.dismiss(tag);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        LogSaver.getInstance().addListener(this);
        refreshLogs();
    }

    @Override
    protected void onDetachedFromWindow() {
        LogSaver.getInstance().removeListener(this);
        removeCallbacks(refresh);
        refreshPending.set(false);
        super.onDetachedFromWindow();
    }

    // 合并短时间内的写入，分支线程不直接操作列表。
    @Override
    public void onLogsChanged(LogSave save) {
        Task current = task;
        if (current == null || !save.getKey().equals(current.getId())) return;
        if (refreshPending.compareAndSet(false, true)) postDelayed(refresh, REFRESH_DELAY_MS);
    }

    private void showTaskLogs() {
        adapter.setLogSave(LogSaver.getInstance().getLogSave(task.getId()));
        scrollToEnd();
    }

    // 已经上翻或正在检查针脚时保留阅读位置。
    private void refreshLogs() {
        boolean follow = !adapter.hasSelection() && !binding.recyclerView.canScrollVertically(1);
        adapter.refreshLogs();
        if (follow) scrollToEnd();
    }

    private void scrollToEnd() {
        if (adapter.getItemCount() > 0) binding.recyclerView.scrollToPosition(adapter.getItemCount() - 1);
    }
}
