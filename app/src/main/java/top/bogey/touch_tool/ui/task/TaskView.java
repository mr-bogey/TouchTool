package top.bogey.touch_tool.ui.task;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;

import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.search.SearchView;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.Supplier;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.other.Usage;
import top.bogey.touch_tool.bean.save.SearchHistorySaver;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaveListener;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.PopupTaskMenuBinding;
import top.bogey.touch_tool.databinding.ViewTagListItemBinding;
import top.bogey.touch_tool.databinding.ViewTaskBinding;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.utils.AnimUtil;
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionItemRecyclerViewAdapter;
import top.bogey.touch_tool.ui.custom.dialog.EditTaskDialog;
import top.bogey.touch_tool.ui.tool.task_manager.ExportTaskDialog;
import top.bogey.touch_tool.ui.shortcut.TaskPickerDialog;
import top.bogey.touch_tool.ui.tool.task_manager.ImportTaskDialog;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ShortcutUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

public class TaskView extends Fragment implements TaskSaveListener {
    // 退出蓝图/旋转后 TaskView 会重建，记住用户最后停留的分组标签
    private static String lastSelectedTag = null;

    private ViewTaskBinding binding;
    private MenuItem searchMenuItem = null;
    // 标签补齐并恢复完之前不记录选中项；恢复时的程序化选中也不能回写
    private boolean trackingTag = false;
    private boolean restoringTag = false;
    private int tagRevision;
    private final Runnable refreshTags = this::resetTags;

    boolean selecting = false;
    final Set<String> selected = new HashSet<>();
    private Future<?> preparation;
    private AlertDialog loadingDialog;
    private int selectionRevision;

    private TaskPageViewAdapter adapter;
    // 列表首屏加载完成回调：主界面据此把「设置」页预热挪到列表就绪之后，避免抢主线程
    private Runnable listReadyCallback;

    private final MenuProvider menuProvider = new MenuProvider() {

        @Override
        public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
            menuInflater.inflate(R.menu.menu_task, menu);
            searchMenuItem = menu.findItem(R.id.cleanSearch);
        }

        @Override
        public boolean onMenuItemSelected(@NonNull MenuItem menuItem) {
            if (menuItem.getItemId() == R.id.cleanSearch) {
                binding.searchBar.setText("");
                resetTags();
            }
            return false;
        }
    };

    // 顶栏更多：导入与创建快捷方式收在这里，搜索框内只保留清除搜索
    private void showMoreMenu() {
        if (binding == null) return;
        PopupTaskMenuBinding menu = PopupTaskMenuBinding.inflate(getLayoutInflater());

        menu.rowImport.setOnClickListener(v -> {
            dismissPopup(menu.getRoot());
            importTask();
        });
        menu.rowShortcut.setOnClickListener(v -> {
            dismissPopup(menu.getRoot());
            makeShortcut();
        });

        PopupWindow popup = new PopupWindow(menu.getRoot(),
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setElevation(DisplayUtil.dp2px(requireContext(), 6));
        menu.getRoot().setTag(popup);

        int[] location = new int[2];
        binding.moreButton.getLocationOnScreen(location);
        int y = location[1] + binding.moreButton.getHeight();
        popup.showAtLocation(binding.moreButton, Gravity.TOP | Gravity.END,
                (int) DisplayUtil.dp2px(requireContext(), 8), y);
    }

    private void dismissPopup(View view) {
        if (view == null) return;
        Object tag = view.getTag();
        if (tag instanceof PopupWindow popup) popup.dismiss();
    }

    private final OnBackPressedCallback callback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            if (selecting) {
                hideBottomBar();
            } else {
                binding.searchView.hide();
            }
        }
    };

    @Override
    public void onPause() {
        saveSelectedTag();
        cancelPreparation();
        super.onPause();
    }

    @Override
    public void onResume() {
        super.onResume();
        // 蓝图返回等场景不会重建视图，但标签列表可能已被刷新；回前台时再兜底恢复一次
        if (binding != null) binding.tabBox.post(this::restoreSelectedTag);
    }

    @Override
    public void onDestroyView() {
        saveSelectedTag();
        tagRevision++;
        binding.getRoot().removeCallbacks(refreshTags);
        TaskSaver.getInstance().removeListener(this);
        cancelPreparation();
        if (selecting && getActivity() instanceof MainActivity activity) activity.showBottomNavigationImmediately();
        selecting = false;
        selected.clear();
        callback.setEnabled(false);
        binding.tasksBox.setAdapter(null);
        super.onDestroyView();
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        getParentFragmentManager().beginTransaction().detach(this).commitAllowingStateLoss();
        getParentFragmentManager().beginTransaction().attach(this).commitAllowingStateLoss();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        // 进程被回收后静态字段丢失，从设置里取回上次停留的分组
        if (lastSelectedTag == null) {
            String savedTag = SettingSaver.TASK_LAST_GROUP.get();
            if (savedTag != null && !savedTag.isEmpty()) lastSelectedTag = savedTag;
        }
        MainActivity activity = (MainActivity) requireActivity();
        activity.getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), callback);

        binding = ViewTaskBinding.inflate(inflater, container, false);

        binding.searchBar.addMenuProvider(menuProvider, getViewLifecycleOwner());

        TaskSaver.getInstance().addListener(this);

        TaskSearchItemAdapter searchAdapter = new TaskSearchItemAdapter(this);
        binding.searchBox.setAdapter(searchAdapter);

        binding.searchView.getEditText().addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                if (s.length() == 0) {
                    searchAdapter.setTasks("", new ArrayList<>());
                } else {
                    searchAdapter.setTasks(s.toString(), TaskSaver.getInstance().searchTasks(s.toString()));
                }
            }
        });

        binding.searchView.addTransitionListener((searchView, oldState, newState) -> callback.setEnabled(newState == SearchView.TransitionState.SHOWN || selecting));

        binding.searchView.getEditText().setOnEditorActionListener((textView, i, keyEvent) -> {
            Editable text = binding.searchView.getText();
            String textString = text.toString();
            SearchHistorySaver.getInstance().addSearchHistory(textString);
            refreshSearchHistory();
            binding.searchBar.setText(textString);
            resetTags();
            binding.searchView.hide();
            return false;
        });

        binding.cleanButton.setOnClickListener(v -> {
            SearchHistorySaver.getInstance().cleanSearchHistory();
            refreshSearchHistory();
        });
        refreshSearchHistory();

        binding.moreButton.setOnClickListener(v -> showMoreMenu());

        adapter = new TaskPageViewAdapter(this);
        adapter.setOnLoadFinishedListener(() -> {
            if (listReadyCallback == null) return;
            Runnable callback = listReadyCallback;
            listReadyCallback = null;   // 只通知一次
            callback.run();
        });
        binding.tasksBox.setAdapter(adapter);
        // 关掉跨分组平滑滚动：点远处分组时 ViewPager2 会逐页滑过去，中间分组跟着被创建、解析，
        // 标签下划线和内容也会错开；这里改成瞬时切到目标分组
        new TabLayoutMediator(binding.tabBox, binding.tasksBox, true, false, (tab, position) -> tab.setText(adapter.tags.get(position))).attach();
        // 用户切分组时立即记住：进程被停掉后也能从设置里恢复上次停留的分组
        binding.tabBox.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                // 页面已经是瞬时切换了，但 Material 选中标签时仍会让下划线从旧分组滑过去，
                // 这里把下划线直接定位到目标分组，保证与内容同步（选中态/设置写入不受影响）
                binding.tabBox.setScrollPosition(tab.getPosition(), 0f, true, true);

                if (!trackingTag || restoringTag) return;
                // 搜索态只有一个「搜索词」标签，不能当成用户分组写进设置
                if (!binding.searchBar.getText().toString().isEmpty()) return;
                CharSequence text = tab.getText();
                if (text == null || text.length() == 0) return;
                lastSelectedTag = text.toString();
                SettingSaver.TASK_LAST_GROUP.set(lastSelectedTag);
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });
        resetTags();

        binding.tagButton.setOnClickListener(v -> showTags());
        binding.screenRunButton.setOnClickListener(v -> {
            if (selected.size() != 1) return;
            String id = selected.iterator().next();
            prepareSelection(() -> TaskSaver.getInstance().getTask(id), task -> {
                if (task == null) return;
                hideBottomBar();
                top.bogey.touch_tool.ui.display.ScreenPicker.show(requireContext(), task, true);
            });
        });
        binding.selectAllButton.setOnClickListener(v -> selectAll());
        binding.deleteButton.setOnClickListener(v -> {
            Set<String> ids = new HashSet<>(selected);
            prepareSelection(() -> TaskSaver.getInstance().getTaskUses(ids), usages -> confirmDelete(ids, usages));
        });
        binding.exportButton.setOnClickListener(v -> {
            Set<String> ids = new HashSet<>(selected);
            prepareSelection(() -> ExportTaskDialog.prepare(loadSelected(ids)), prepared -> {
                hideBottomBar();
                ExportTaskDialog.showPrepared(requireContext(), prepared);
            });
        });
        binding.moveButton.setOnClickListener(v -> showTags());
        binding.copyButton.setOnClickListener(v -> {
            if (!selecting || selected.isEmpty() || preparation != null) return;
            Set<String> ids = new HashSet<>(selected);
            Context app = requireContext().getApplicationContext();
            hideBottomBar();
            Toast.makeText(app, R.string.task_copy_start, Toast.LENGTH_SHORT).show();
            TaskSaver.getInstance().copyTasks(ids, count -> Toast.makeText(app,
                    app.getString(R.string.task_copy_result, count, ids.size()), Toast.LENGTH_SHORT).show());
        });

        binding.addButton.setOnClickListener(v -> {
            String currentTag = getCurrentTag();
            Task task = new Task();
            task.addTag(currentTag);
            EditTaskDialog dialog = new EditTaskDialog(requireContext(), task);
            dialog.setTitle(R.string.task_add);
            dialog.setCallback(result -> {
                if (result) task.save();
            });
            dialog.show();
        });

        return binding.getRoot();
    }

    // 只读操作先固定选择，标签和导出面板不在主线程解析冷任务。
    private static List<Task> loadSelected(Set<String> ids) {
        List<Task> tasks = new ArrayList<>();
        for (String id : ids) {
            if (Thread.currentThread().isInterrupted()) break;
            Task task = TaskSaver.getInstance().getTask(id);
            if (task != null) tasks.add(task);
        }
        return tasks;
    }

    // 普通入口管理标签，多选入口预先读取选中任务。
    private void showTags() {
        if (!selecting) {
            new TagView(requireContext(), this, List.of()).show();
            return;
        }
        Set<String> ids = new HashSet<>(selected);
        prepareSelection(() -> loadSelected(ids), tasks -> new TagView(requireContext(), this, tasks).show());
    }

    // 快速命中缓存时直接打开，慢读取可取消。过期结果不能在新页面上弹窗。
    private <T> void prepareSelection(Supplier<T> read, Consumer<T> show) {
        if (!selecting || selected.isEmpty() || preparation != null) return;
        int revision = ++selectionRevision;
        try {
            preparation = ThreadUtil.getExecutorService().submit(() -> {
                try {
                    T result = read.get();
                    AppUtil.runOnUiThread(() -> {
                        if (revision != selectionRevision) return;
                        finishPreparation();
                        if (isResumed() && getView() != null) show.accept(result);
                    });
                } catch (java.util.concurrent.CancellationException ignored) {
                    // 选择已改变，取消方负责收起加载提示。
                } catch (Exception e) {
                    AppLog.e(e);
                    AppUtil.runOnUiThread(() -> preparationFailed(revision));
                }
            });
            binding.getRoot().postDelayed(() -> {
                if (revision != selectionRevision || !isResumed()) return;
                loadingDialog = new MaterialAlertDialogBuilder(requireContext())
                        .setMessage(R.string.task_loading)
                        .setNegativeButton(R.string.cancel, (dialog, which) -> cancelPreparation())
                        .setOnCancelListener(dialog -> cancelPreparation())
                        .show();
            }, 250);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            AppLog.e(e);
            preparationFailed(revision);
        }
    }

    // 失败时保留选择，方便重试。
    private void preparationFailed(int revision) {
        if (revision != selectionRevision) return;
        finishPreparation();
        if (isResumed()) Toast.makeText(requireContext(), R.string.blueprint_task_load_failed, Toast.LENGTH_SHORT).show();
    }

    // 取消尚未展示的结果。
    private void cancelPreparation() {
        if (preparation != null) preparation.cancel(true);
        finishPreparation();
    }

    // 使延迟显示的加载提示和旧回调同时失效。
    private void finishPreparation() {
        selectionRevision++;
        preparation = null;
        if (loadingDialog != null) loadingDialog.dismiss();
        loadingDialog = null;
    }

    // 引用检查和最终确认共用同一批 id。
    private void confirmDelete(Set<String> ids, List<Usage> usages) {
        if (usages.isEmpty()) {
            AppUtil.showDialog(requireContext(), R.string.remove_tips, result -> {
                if (result) deleteTasks(ids);
            });
            return;
        }
        LinearLayout tips = SelectActionItemRecyclerViewAdapter.getTipsLinearLayout(requireContext(), usages, R.string.task_delete_tips);
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.remove_task)
                .setView(tips)
                .setPositiveButton(R.string.enter, null)
                .setNegativeButton(R.string.force_delete, (dialog, which) -> deleteTasks(ids))
                .show();
        int px = (int) DisplayUtil.dp2px(requireContext(), 32);
        DisplayUtil.setViewMargin(tips, px, px / 2, px, px / 2);
    }

    // 用户确认后再移除任务及对应快捷方式。
    private void deleteTasks(Set<String> ids) {
        for (String id : ids) {
            TaskSaver.getInstance().removeTask(id);
            ShortcutUtil.disableForTask(requireContext(), id);
        }
        hideBottomBar();
    }

    // 导入任务：顶栏更多菜单与空分类提示共用
    public void importTask() {
        MainActivity activity = (MainActivity) requireActivity();
        activity.launcherOpenDocument((code, intent) -> {
            if (code == Activity.RESULT_OK && intent != null) {
                ImportTaskDialog.showDialog(activity, intent.getData());
            }
        }, "*/*");
    }

    // 创建桌面快捷方式：先从手动任务里选一个再请求固定
    private void makeShortcut() {
        TaskPickerDialog.show(requireContext(), getString(R.string.make_shortcut), task -> {
            if (ShortcutUtil.requestPin(requireContext(), task)) {
                Toast.makeText(requireContext(), R.string.make_shortcut_tips, Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(requireContext(), R.string.make_shortcut_failed, Toast.LENGTH_SHORT).show();
            }
        });
    }

    public void resetTags() {
        ViewTaskBinding current = binding;
        String string = current.searchBar.getText().toString();
        int revision = ++tagRevision;
        if (string.isEmpty()) {
            boolean firstPage = adapter.getItemCount() == 0;
            String savedTag = lastSelectedTag;
            // 冷开时和分组一起读取上次停留页，省掉首屏的第二次后台往返。
            ThreadUtil.execute(() -> {
                TaskSaver saver = TaskSaver.getInstance();
                List<String> tags = saver.getTaskTags();
                TaskPageViewAdapter.Page page = firstPage && !tags.isEmpty()
                        ? TaskPageViewAdapter.Page.read(saver, savedTag != null && tags.contains(savedTag)
                                ? savedTag : tags.get(0), false) : null;
                current.getRoot().post(() -> {
                    if (!isAdded() || revision != tagRevision) return;
                    // 补齐 tab 与恢复选中期间不让选择监听把中间态写回设置
                    restoringTag = true;
                    try {
                        adapter.setTags(tags, page);
                        // 先同步恢复（TabLayoutMediator 的 tab 补齐在 notify 内同步完成），
                        // 再下一帧兜底一次；同步恢复保证第一帧就是原分组，不会先闪第一个分组
                        restoreSelectedTag();
                    } finally {
                        restoringTag = false;
                    }
                    binding.tabBox.post(() -> {
                        if (!isAdded() || revision != tagRevision) return;
                        restoringTag = true;
                        try {
                            restoreSelectedTag();
                        } finally {
                            restoringTag = false;
                            trackingTag = true;
                        }
                    });
                    if (searchMenuItem != null) searchMenuItem.setVisible(false);
                });
            });
        } else {
            adapter.search(string);
            if (searchMenuItem != null) searchMenuItem.setVisible(true);
        }
    }

    public void refreshSearchHistory() {
        binding.historyBox.removeAllViews();
        for (String history : SearchHistorySaver.getInstance().getSearchHistory()) {
            ViewTagListItemBinding itemBinding = ViewTagListItemBinding.inflate(LayoutInflater.from(getContext()), binding.historyBox, true);
            Chip chip = itemBinding.getRoot();
            chip.setCloseIconVisible(true);
            chip.setOnCloseIconClickListener(v -> {
                SearchHistorySaver.getInstance().removeSearchHistory(history);
                binding.historyBox.removeView(chip);
            });

            chip.setCheckable(false);
            chip.setText(history);

            chip.setOnClickListener(v -> binding.searchView.getEditText().setText(history));
        }
    }

    public String getCurrentTag() {
        TabLayout.Tab tab = binding.tabBox.getTabAt(binding.tabBox.getSelectedTabPosition());
        if (tab == null || tab.getText() == null) return null;
        return tab.getText().toString();
    }

    // 列表首屏加载完成时回调（只回调一次）
    public void setOnListReady(Runnable callback) {
        listReadyCallback = callback;
    }

    // 离开页面/进蓝图时保存当前分组；搜索态不保存，避免把搜索词当成不存在的分组
    public void saveSelectedTag() {
        if (binding == null) return;
        if (!binding.searchBar.getText().toString().isEmpty()) return;
        String tag = getCurrentTag();
        if (tag == null || tag.isEmpty()) return;
        lastSelectedTag = tag;
        SettingSaver.TASK_LAST_GROUP.set(tag);
    }

    // 分组列表异步刷新完成后，恢复到进入蓝图前的分组；标签已删除时回退到第一个分组
    private void restoreSelectedTag() {
        if (binding == null || lastSelectedTag == null || binding.tabBox.getTabCount() == 0) return;
        for (int i = 0; i < binding.tabBox.getTabCount(); i++) {
            TabLayout.Tab tab = binding.tabBox.getTabAt(i);
            if (tab == null || tab.getText() == null) continue;
            if (lastSelectedTag.equals(tab.getText().toString())) {
                if (binding.tabBox.getSelectedTabPosition() == i) return;
                boolean prev = restoringTag;
                restoringTag = true;
                try {
                    binding.tabBox.selectTab(tab);
                } finally {
                    restoringTag = prev;
                }
                return;
            }
        }
    }

    public void gotoTargetTag(String tag) {
        if (tag == null || tag.isEmpty()) return;
        for (int i = 0; i < binding.tabBox.getTabCount(); i++) {
            TabLayout.Tab tab = binding.tabBox.getTabAt(i);
            if (tab == null || tab.getText() == null) continue;
            if (tag.equals(tab.getText().toString())) {
                lastSelectedTag = tag;
                SettingSaver.TASK_LAST_GROUP.set(tag);
                binding.tabBox.selectTab(tab);
            }
        }
    }

    // 立即显示多选操作栏。
    public void showBottomBar() {
        MainApplication.getInstance().getActivity().hideBottomNavigationImmediately();

        // 长按当帧就可操作，避免快速返回后排队的动画又把工具栏拉出来。
        binding.addButton.animate().cancel();
        binding.addButton.setVisibility(View.GONE);
        binding.bottomBar.animate().cancel();
        binding.bottomBar.setAlpha(1f);
        binding.bottomBar.setTranslationY(0f);
        binding.bottomBar.setVisibility(View.VISIBLE);

        selecting = true;
        selected.clear();
        callback.setEnabled(true);
    }

    // 退出多选时清掉各页勾选。
    public void hideBottomBar() {
        if (!selecting) return;
        selected.clear();
        refreshSelection();
        // 选择工具栏先下沉收走，再恢复底部导航栏与添加按钮
        AnimUtil.hide(binding.bottomBar, 16f, AnimUtil.DEFAULT_DURATION, () -> {
            MainApplication.getInstance().getActivity().showBottomNavigation();
            AnimUtil.show(binding.addButton, 16f);
        });

        selecting = false;
        callback.setEnabled(false);
    }

    // 使用列表已展示的分组或搜索结果，不重新读取任务库。
    public void selectAll() {
        if (!selecting) return;
        adapter.toggleAll(binding.tasksBox.getCurrentItem());
        refreshSelection();
    }

    // 勾选改变后，之前的后台结果不能继续使用。
    void refreshSelection() {
        binding.screenRunBox.setVisibility(selected.size() == 1 ? View.VISIBLE : View.GONE);
        cancelPreparation();
        adapter.refreshSelection();
    }

    @Override
    public void onCreate(Task task) {
        scheduleTagRefresh();
    }

    @Override
    public void onUpdate(Task task) {
        scheduleTagRefresh();
    }

    @Override
    public void onRemove(Task task) {
        scheduleTagRefresh();
    }

    // 同一批导入或保存只提交一次分组刷新。
    private void scheduleTagRefresh() {
        AppUtil.runOnUiThread(() -> {
            View root = getView();
            if (root == null) return;
            root.removeCallbacks(refreshTags);
            root.post(refreshTags);
        });
    }
}
