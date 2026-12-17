package top.bogey.touch_tool.ui.blueprint;

import android.app.ActivityManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.util.Size;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.PopupWindow;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.navigation.NavBackStackEntry;
import androidx.navigation.NavController;

import java.io.File;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.imageview.ShapeableImageView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Stack;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.action.task.CustomEndAction;
import top.bogey.touch_tool.bean.action.task.CustomStartAction;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.service.ITaskExeObserver;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskExecutionRegistry;
import top.bogey.touch_tool.service.TaskExecutionRegistry.TaskExecution;
import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.DialogTaskCaptureBinding;
import top.bogey.touch_tool.databinding.ItemBlueprintGroupBinding;
import top.bogey.touch_tool.databinding.PopupBlueprintMenuBinding;
import top.bogey.touch_tool.databinding.ViewBlueprintBinding;
import top.bogey.touch_tool.databinding.ViewBlueprintOverflowBinding;
import top.bogey.touch_tool.databinding.ViewBlueprintSelectionToolbarBinding;
import top.bogey.touch_tool.databinding.ViewBlueprintSearchBinding;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.code.TaskCode;
import top.bogey.touch_tool.ui.blueprint.code.TaskCodeDialog;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionDialog;
import top.bogey.touch_tool.ui.blueprint.undo.BlueprintUndoManager;
import top.bogey.touch_tool.ui.blueprint.undo.ExchangeCommand;
import top.bogey.touch_tool.ui.blueprint.undo.TaskCodeApplyCommand;
import top.bogey.touch_tool.ui.tool.log.LogFloatView;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.PngStreamWriter;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.AnimUtil;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

public class BlueprintView extends Fragment {
    private ZoomBarView zoomBar;
    private SteeringWheelView steeringWheel;
    private long lastRunClick;
    private boolean showingStop;
    private ColorStateList runIconTint;
    private volatile String observedTaskId;
    private final Handler runHandler = new Handler(Looper.getMainLooper());
    private final ITaskExeObserver runObserver = new ITaskExeObserver() {
        // 分支可能在后台线程结束，回主线程后按当前任务的全部运行重新判断。
        private void refresh(TaskExecution execution) {
            if (execution.getTaskId().equals(observedTaskId)) runHandler.post(BlueprintView.this::updateRunButton);
        }

        @Override
        public void onStart(TaskExecution execution) {
            refresh(execution);
        }

        @Override
        public void onStop(TaskExecution execution) {
            refresh(execution);
        }

        @Override
        public void onFinish(TaskExecution execution) {
            refresh(execution);
        }
    };
    private long arrangeRevision;
    private long taskOpenRevision;

    // 复制组：带名字，方便区分与重命名
    public static class CopyGroup {
        private String name;
        private final List<Action> actions;

        public CopyGroup(List<Action> actions) {
            this.actions = actions;
        }
    }

    private final static List<CopyGroup> copyGroups = new ArrayList<>();

    private final Stack<Task> taskStack = new Stack<>();

    private ViewBlueprintBinding binding;
    private ViewBlueprintOverflowBinding overflowBinding;
    private ViewBlueprintSelectionToolbarBinding selectionToolbar;
    private ViewBlueprintSearchBinding searchBinding;
    // 删除确认只对本次选区有效，重新选择时一并撤销定时回调。
    private Runnable cancelPendingDelete;
    private static boolean showEditTools = false;

    // 撤销/重做：按编辑会话保存，切任务/退出/任务代码应用后清空
    private BlueprintUndoManager undoManager;
    private Task lastTask;
    private boolean searching = false;
    // 顶栏自适应档位：单行全量、单行紧凑、两行、折叠
    private static final int TOP_MODE_FULL = 0;
    private static final int TOP_MODE_COMPACT = 1;
    private static final int TOP_MODE_TWO_ROW = 2;
    private static final int TOP_MODE_FOLD = 3;
    private int topBarMode = TOP_MODE_FULL;

    // 搜索结果数量角标：为空时隐藏底色与阴影
    private void setResultCount(CharSequence text) {
        boolean visible = text != null && text.length() > 0;
        searchBinding.resultCount.setText(text);
        searchBinding.resultCountBox.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    // 辅助工具：四边跳转按钮 + 缩放条（Step 8：首次打开时才真正创建，避免壳首帧开销）
    private void initEditTools() {
        binding.cardLayout.setOnScaleChangedListener(scaleValue -> {
            if (zoomBar != null) zoomBar.setPercent((scaleValue - 0.2f) / 1.8f);
        });
        applyControlLayout();
        applyEditToolsVisible(binding.searchButton.isChecked());
    }

    // 首次显示辅助工具时才 new ZoomBarView/SteeringWheelView
    private void ensureEditTools() {
        if (zoomBar != null && steeringWheel != null) return;
        if (zoomBar == null) {
            // 缩放条：0~1 对应 0.2~2.0 倍
            zoomBar = new ZoomBarView(requireContext());
            binding.zoomBarHost.addView(zoomBar, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            zoomBar.setListener(percent -> binding.cardLayout.setScaleValue(0.2f + percent * 1.8f));
        }
        if (steeringWheel == null) {
            // 方向盘：一键到边界 / 平移画布
            steeringWheel = new SteeringWheelView(requireContext());
            binding.steeringWheelHost.addView(steeringWheel, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            steeringWheel.setListener(new SteeringWheelView.Listener() {
                @Override
                public void onCenterToggled(boolean jumpEnabled) {
                    // 模式切换提示由控件通过无障碍描述播报
                }

                @Override
                public void onDirection(int direction) {
                    if (steeringWheel.isJumpEnabled()) binding.cardLayout.jumpToEdge(direction, true);
                    else binding.cardLayout.panToEdge(direction);
                }
            });
        }
    }

    // 控制栏位置：方向盘与缩放条按横竖屏摆放（与 mod 一致）
    // 复制缓冲状态：粘贴按钮用与暂存一致的图标角标显示数量
    private void updateCopyPasteState() {
        boolean empty = copyGroups.isEmpty();
        binding.pasteButton.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.pasteButton.setText("");
        binding.pasteButton.setContentDescription(getString(R.string.control_paste_count, copyGroups.size()));
        if (empty) {
            if (binding.pasteButton.getIcon() instanceof BadgeIconDrawable badgeIcon) badgeIcon.setCount(0);
            return;
        }
        if (binding.pasteButton.getIcon() instanceof BadgeIconDrawable badgeIcon) {
            badgeIcon.setCount(copyGroups.size());
            return;
        }
        android.graphics.drawable.Drawable icon = binding.pasteButton.getIcon();
        if (icon == null) return;
        // 与工具栏其它图标同色：直接设 iconTint，绘制时按动态主色着色
        binding.pasteButton.setIconTint(android.content.res.ColorStateList.valueOf(
                DisplayUtil.getAttrColor(binding.pasteButton.getContext(), androidx.appcompat.R.attr.colorPrimary)));
        BadgeIconDrawable badgeIcon = new BadgeIconDrawable(binding.pasteButton.getContext(), icon);
        badgeIcon.setCount(copyGroups.size());
        binding.pasteButton.setIcon(badgeIcon);
    }
    private void applyControlLayout() {
        int dp = (int) DisplayUtil.dp2px(requireContext(), 1);
        boolean portrait = DisplayUtil.isPortrait(requireContext());

        android.view.ViewGroup.LayoutParams zoomParams = binding.zoomSliderBox.getLayoutParams();
        if (zoomParams instanceof android.view.ViewGroup.MarginLayoutParams zoom) {
            zoom.width = dp * 40;
            zoom.height = dp * (portrait ? 203 : 120);
            zoom.leftMargin = dp * 21;
            zoom.bottomMargin = dp * (portrait ? 209 : 80);
            if (zoom instanceof androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams lp) {
                lp.gravity = android.view.Gravity.START | android.view.Gravity.BOTTOM;
            }
            binding.zoomSliderBox.setLayoutParams(zoom);
        }

        android.view.ViewGroup.LayoutParams wheelParams = binding.steeringWheelBox.getLayoutParams();
        if (wheelParams instanceof android.view.ViewGroup.MarginLayoutParams wheel) {
            wheel.width = dp * 80;
            wheel.height = dp * 80;
            wheel.leftMargin = dp * (portrait ? 11 : 73);
            wheel.bottomMargin = dp * (portrait ? 108 : 88);
            if (wheel instanceof androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams lp) {
                lp.gravity = android.view.Gravity.START | android.view.Gravity.BOTTOM;
            }
            binding.steeringWheelBox.setLayoutParams(wheel);
        }
    }
    private void applyEditToolsVisible(boolean searching) {
        int visible = (showEditTools && !searching) ? View.VISIBLE : View.GONE;
        binding.zoomSliderBox.setVisibility(visible);
        binding.steeringWheelBox.setVisibility(visible);
        if (showEditTools) {
            ensureEditTools();                          // 首次显示时才真正创建
            zoomBar.setPercent((binding.cardLayout.getScaleValue() - 0.2f) / 1.8f);
        }
    }

    public static boolean tryPushStack(Task task) {
        Fragment fragment = MainActivity.getCurrentFragment();
        if (fragment instanceof BlueprintView blueprintView) {
            blueprintView.pushStack(task);
            return true;
        }
        return false;
    }

    // 外部入口与首屏共用异步解析，避免大任务阻塞 Activity 的 Intent 回调。
    public static boolean tryPushStackById(String taskId) {
        Fragment fragment = MainActivity.getCurrentFragment();
        if (fragment instanceof BlueprintView blueprintView && blueprintView.binding != null) {
            blueprintView.loadTaskAsync(taskId, false);
            return true;
        }
        return false;
    }

    public static boolean tryFocusAction(Task task, Action action) {
        if (task == null || action == null) return false;

        Fragment fragment = MainActivity.getCurrentFragment();
        if (fragment instanceof BlueprintView blueprintView) {
            Task top = blueprintView.curTask();
            if (!task.equals(top)) {
                blueprintView.pushStack(task);
                blueprintView.binding.cardLayout.focusCardWhenReady(action.getId());   // 去掉 postDelayed
            } else {
                blueprintView.binding.cardLayout.focusCardWhenReady(action.getId());
            }

            ActivityManager manager = (ActivityManager) blueprintView.requireActivity().getSystemService(Context.ACTIVITY_SERVICE);
            try {
                manager.moveTaskToFront(blueprintView.requireActivity().getTaskId(), 0);
            } catch (Exception e) {
                AppLog.e(e);
            }

            return true;
        }
        return false;
    }

    public static void tryRefreshPinView() {
        Fragment fragment = MainActivity.getCurrentFragment();
        if (fragment instanceof BlueprintView blueprintView) {
            blueprintView.binding.cardLayout.refreshPinView();
        }
    }

    public static void tryShowFloatingToolBar(boolean show) {
        Fragment fragment = MainActivity.getCurrentFragment();
        if (fragment instanceof BlueprintView blueprintView && blueprintView.binding != null) {
            blueprintView.showSelectionToolbar(show);
        }
    }

    // 第一次选中卡片时挂载工具栏，清空选中后切回常驻工具栏。
    private void showSelectionToolbar(boolean show) {
        if (show) ensureSelectionToolbar();
        if (selectionToolbar == null) return;
        if (cancelPendingDelete != null) cancelPendingDelete.run();
        if (show) {
            AnimUtil.swapSequential(binding.baseToolBar, 16f, selectionToolbar.getRoot(), 16f);
            boolean locked = binding.cardLayout.getSelectedActions().stream().anyMatch(Action::isLocked);
            selectionToolbar.lockButton.setIconResource(locked ? R.drawable.icon_lock : R.drawable.icon_lock_open);
            selectionToolbar.lockButton.setChecked(locked);
        } else {
            AnimUtil.swapSequential(selectionToolbar.getRoot(), 16f, binding.baseToolBar, 16f);
        }
    }

    // 任务菜单：卡片弹窗，与设置页右上角菜单同款；「辅助工具」为本项目自有项
    private void showTaskMenu() {
        Task currTask = curTask();
        if (currTask == null) return;

        PopupBlueprintMenuBinding menu = PopupBlueprintMenuBinding.inflate(getLayoutInflater());

        menu.rowBlueprintFit.setOnClickListener(v -> {
            dismissPopup(menu.getRoot());
            binding.cardLayout.fitBlueprint();
        });
        menu.rowTaskLog.setOnClickListener(v -> {
            dismissPopup(menu.getRoot());
            Task rootTask = currTask;
            while (rootTask.getParent() != null) rootTask = rootTask.getParent();
            new LogFloatView(requireContext(), rootTask).show();
        });
        menu.rowTaskCapture.setOnClickListener(v -> {
            dismissPopup(menu.getRoot());
            showTaskCapture();
        });
        // 任务代码：把整个任务（标题、标签、变量、子任务、动作清单）当文本（JSON）编辑，保存后回写并重载画布
        menu.rowTaskCode.setOnClickListener(v -> {
            dismissPopup(menu.getRoot());
            openTaskCode(currTask, false);
        });
        // 卡片代码：先选一张卡片，再打开任务代码并定位到它的代码段
        menu.rowTaskCardCode.setOnClickListener(v -> {
            dismissPopup(menu.getRoot());
            openTaskCode(currTask, true);
        });
        // 子任务沿用根任务的屏幕，运行参数和自动预览集中在选择器中。
        menu.rowTaskDisplayMode.setVisibility(currTask.getParent() == null ? View.VISIBLE : View.GONE);
        menu.taskDisplayModeText.setText("运行屏幕 · " + top.bogey.touch_tool.ui.display.ScreenPicker.label(currTask));
        menu.rowTaskDisplayMode.setOnClickListener(v -> {
            dismissPopup(menu.getRoot());
            top.bogey.touch_tool.ui.display.ScreenPicker.show(requireContext(), currTask, false);
        });

        // 记录日志细节：只有顶层任务能改，卡片里打开的子任务不显示这一行
        menu.rowTaskDetailLog.setVisibility(currTask.getParent() == null ? View.VISIBLE : View.GONE);
        menu.detailLogSwitch.setChecked(currTask.hasFlag(Task.FLAG_DEBUG));
        menu.rowTaskDetailLog.setOnClickListener(v -> menu.detailLogSwitch.toggle());
        menu.detailLogSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (currTask.hasFlag(Task.FLAG_DEBUG) == isChecked) return;
            currTask.toggleFlag(Task.FLAG_DEBUG);
            currTask.save();
        });

        // 辅助工具只在第三档折叠时回到更多菜单；其余档位由顶栏/溢出栏承载
        boolean auxFolded = topBarMode == TOP_MODE_FOLD;
        menu.rowEditTools.setVisibility(auxFolded ? View.VISIBLE : View.GONE);
        menu.editToolsSwitch.setChecked(showEditTools);
        menu.rowEditTools.setOnClickListener(v -> menu.editToolsSwitch.toggle());
        menu.editToolsSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> applyAuxTools(isChecked));

        PopupWindow popup = new PopupWindow(menu.getRoot(),
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setElevation(DisplayUtil.dp2px(requireContext(), 6));
        menu.getRoot().setTag(popup);

        int[] location = new int[2];
        binding.moreButton.getLocationOnScreen(location);
        int y = location[1] + binding.moreButton.getHeight();
        // 横屏或小窗下限制菜单高度，让底部开关可以滚动到可见区域。
        int available = popup.getMaxAvailableHeight(binding.moreButton);
        menu.getRoot().measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        if (available > 0 && menu.getRoot().getMeasuredHeight() > available) popup.setHeight(available);
        popup.showAtLocation(binding.moreButton, Gravity.TOP | Gravity.END, (int) DisplayUtil.dp2px(requireContext(), 8), y);
    }

    private void dismissPopup(View view) {
        if (view == null) return;
        Object tag = view.getTag();
        if (tag instanceof PopupWindow popup) popup.dismiss();
    }

    // 任务截图：后台按原始尺寸流式生成，再给一个采样预览
    private void showTaskCapture() {
        File file = new File(requireContext().getCacheDir(), "task_capture.png");
        AlertDialog progress = new MaterialAlertDialogBuilder(requireContext())
                .setMessage(R.string.task_capture_generating)
                .setCancelable(false)
                .create();
        progress.show();

        // 先在 UI 线程把画布切到原始比例，再交给后台线程逐带渲染与编码
        CardLayoutView.CaptureContext context = binding.cardLayout.prepareTaskCapture();

        new Thread(() -> {
            boolean success = true;
            try {
                PngStreamWriter.write(file, context.width, context.height,
                        (canvas, bandTop, bandHeight) -> binding.cardLayout.drawCaptureBand(canvas, context, bandTop));
            } catch (Exception e) {
                AppLog.e(e);
                success = false;
            }
            boolean finalSuccess = success;
            binding.getRoot().post(() -> {
                binding.cardLayout.restoreTaskCapture();
                if (progress.isShowing()) progress.dismiss();
                if (!finalSuccess) {
                    Toast.makeText(requireContext(), R.string.task_capture_failed, Toast.LENGTH_SHORT).show();
                    return;
                }
                showCapturePreview(file, context.width, context.height);
            });
        }).start();
    }

    // 大图不整张解码，按采样率取一张预览；保存与分享都用原始文件
    private void showCapturePreview(File file, int width, int height) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);

        int sample = 1;
        while (bounds.outWidth / sample > 1080 || bounds.outHeight / sample > 1080) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        Bitmap preview = BitmapFactory.decodeFile(file.getAbsolutePath(), options);

        DialogTaskCaptureBinding captureBinding = DialogTaskCaptureBinding.inflate(getLayoutInflater());
        captureBinding.captureImage.setImageBitmap(preview);
        captureBinding.captureTips.setText(getString(R.string.task_capture_tips, width, height));

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.task_capture)
                .setView(captureBinding.getRoot())
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    dialog.dismiss();
                    AppUtil.writePictureFile(requireContext(), MainApplication.appName,
                            "Picture_" + System.currentTimeMillis(), file);
                })
                .setNegativeButton(R.string.share_to_action, (dialog, which) -> {
                    dialog.dismiss();
                    AppUtil.shareImageFile(requireContext(), file);
                })
                .setNeutralButton(R.string.cancel, (dialog, which) -> dialog.dismiss())
                .show();
    }

    private final OnBackPressedCallback callback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            popStack();
        }
    };

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        refreshUI();
        // 旋转不重建页面：点位针脚输入框仍显示旧屏幕的像素，需要按新屏幕重新解析
        if (binding != null) binding.cardLayout.refreshPinView();
    }

    // 顶部三栏统一由 topBar 承担状态栏 margin，避免各控件各算一套
    private void updateTopBarMargin() {
        if (binding == null) return;
        int top = (int) (DisplayUtil.dp2px(requireContext(), 8)
                + DisplayUtil.getStatusBarHeight(requireContext()));
        DisplayUtil.setViewMargin(binding.topBar, 0, top, 0, 0);
        applyTopBarMode();
    }

    // 顶栏四档：宽屏单行全量 -> 紧凑单行 -> 两行 -> 折叠辅助工具
    private void applyTopBarMode() {
        if (binding == null) return;
        int widthDp = getResources().getConfiguration().screenWidthDp;
        if (widthDp >= 400) {
            topBarMode = TOP_MODE_FULL;
        } else if (widthDp >= 360) {
            topBarMode = TOP_MODE_COMPACT;
        } else if (widthDp >= 320) {
            topBarMode = TOP_MODE_TWO_ROW;
        } else {
            topBarMode = TOP_MODE_FOLD;
        }

        boolean twoRows = topBarMode >= TOP_MODE_TWO_ROW;
        boolean auxFolded = topBarMode == TOP_MODE_FOLD;
        boolean mainHistoryVisible = !searching && !twoRows;
        binding.undoButton.setVisibility(mainHistoryVisible ? View.VISIBLE : View.GONE);
        binding.redoButton.setVisibility(mainHistoryVisible ? View.VISIBLE : View.GONE);
        binding.auxButton.setVisibility(mainHistoryVisible && !auxFolded ? View.VISIBLE : View.GONE);

        boolean overflowVisible = !searching && twoRows;
        if (overflowVisible) ensureOverflowToolbar();
        if (overflowBinding != null) {
            overflowBinding.getRoot().setVisibility(overflowVisible ? View.VISIBLE : View.GONE);
            overflowBinding.overflowAuxButton.setVisibility(auxFolded ? View.GONE : View.VISIBLE);
            overflowBinding.overflowAuxButton.setChecked(showEditTools);
        }
        binding.auxButton.setChecked(showEditTools);

        int buttonWidthDp = topBarMode == TOP_MODE_FULL ? 36 : 32;
        setTopBarButtonWidth((int) DisplayUtil.dp2px(requireContext(), buttonWidthDp));

        updateTitleMaxWidth();
        updateUndoButtons();
        applyEditToolsVisible(searching);
    }

    // 跳回按钮只在连线聚焦时出现，出现后再算一次标题上限，避免顶栏被挤出屏幕
    private void updateTitleMaxWidth() {
        if (binding == null) return;
        int widthDp = getResources().getConfiguration().screenWidthDp;
        int buttonWidthDp = topBarMode == TOP_MODE_FULL ? 36 : 32;
        int mainButtons = topBarMode >= TOP_MODE_TWO_ROW ? 4 : 7; // 两行/折叠时首行只放搜索/运行/保存/更多
        if (binding.jumpBackButton.getVisibility() == View.VISIBLE) mainButtons++;
        int saveWidthDp = mainButtons * buttonWidthDp + Math.max(0, mainButtons - 1) * 2;
        int fixedWidthDp = 16 + 36 + 8 + 16 + saveWidthDp;
        int maxWidthDp = Math.max(0, Math.min(96, widthDp - fixedWidthDp - 4));
        if (maxWidthDp < 16) maxWidthDp = 0; // 只剩几个像素时不显示残缺标题
        int maxWidthPx = (int) DisplayUtil.dp2px(requireContext(), maxWidthDp);
        if (binding.title.getMaxWidth() != maxWidthPx) binding.title.setMaxWidth(maxWidthPx);
    }

    // 窄屏需要第二行时才创建溢出按钮。
    private void ensureOverflowToolbar() {
        if (overflowBinding != null) return;
        overflowBinding = ViewBlueprintOverflowBinding.bind(binding.overflowStub.inflate());
        overflowBinding.overflowAuxButton.setChecked(showEditTools);
        overflowBinding.overflowAuxButton.addOnCheckedChangeListener((buttonView, isChecked) -> applyAuxTools(isChecked));
        bindHistoryButtons(overflowBinding.overflowUndoButton, overflowBinding.overflowRedoButton);
    }

    private void setTopBarButtonWidth(int px) {
        setTopBarButtonWidths(px, binding.jumpBackButton, binding.undoButton, binding.redoButton,
                binding.searchButton, binding.runButton, binding.saveButton, binding.auxButton, binding.moreButton);
        if (overflowBinding != null) {
            setTopBarButtonWidths(px, overflowBinding.overflowUndoButton, overflowBinding.overflowRedoButton,
                    overflowBinding.overflowAuxButton);
        }
    }

    private void setTopBarButtonWidths(int px, MaterialButton... buttons) {
        for (MaterialButton button : buttons) {
            ViewGroup.LayoutParams params = button.getLayoutParams();
            if (params == null || params.width == px) continue;
            params.width = px;
            button.setLayoutParams(params);
        }
    }

    private void refreshUI() {
        updateTopBarMargin();
        boolean portrait = DisplayUtil.isPortrait(requireContext());
        int toolMargin = (int) DisplayUtil.dp2px(requireContext(), portrait ? 48 : 24);
        if (selectionToolbar != null) DisplayUtil.setViewMargin(selectionToolbar.getRoot(), 0, 0, 0, toolMargin);
        DisplayUtil.setViewMargin(binding.baseToolBar, 0, 0, 0, toolMargin);
        DisplayUtil.setViewMargin(binding.cachedPinBar, 0, 0, 0,
                (int) DisplayUtil.dp2px(requireContext(), portrait ? 30 : 6));
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        TaskExecutionRegistry.addObserver(runObserver);
        updateRunButton();
        setHideActivityBackground(false);
        ViewBlueprintBinding current = binding;
        current.getRoot().post(() -> {
            if (binding == current) current.cardLayout.initCacheBoxArea(current.baseToolBar, current.cachedPinBox);
        });
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        Bundle arguments = getArguments();
        if (arguments == null) throw new IllegalArgumentException();
        BlueprintViewArgs args = BlueprintViewArgs.fromBundle(arguments);
        String taskId = args.getTaskId();
        // 冷任务边解析边创建蓝图界面，结果在视图完成初始化后再入栈。
        loadTaskAsync(taskId, true);

        Window window = requireActivity().getWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false);
        } else {
            View decor = window.getDecorView();
            // 保留昼夜主题决定的系统栏图标明暗。
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }

        binding = requireActivity() instanceof MainActivity activity
                ? activity.getBlueprintLayout().take(activity) : null;
        if (binding == null) binding = ViewBlueprintBinding.inflate(inflater, container, false);
        searching = false;

        // 撤销/重做：会话级双栈，按钮状态随历史变化
        undoManager = new BlueprintUndoManager();
        undoManager.setOnChangedListener(() -> {
            arrangeRevision++;
            updateUndoButtons();
        });
        binding.cardLayout.setUndoManager(undoManager);
        // 撤销/重做在顶栏右侧，搜索激活时临时让位
        bindHistoryButtons(binding.undoButton, binding.redoButton);
        updateUndoButtons();

        binding.backButton.setOnClickListener(v -> {
            if (taskStack.size() > 1) {
                popStack();
            } else {
                requireActivity().getOnBackPressedDispatcher().onBackPressed();
            }
        });

        runIconTint = binding.runButton.getIconTint();
        showingStop = false;
        binding.runButton.setOnClickListener(v -> toggleTaskRun());
        binding.saveButton.setOnClickListener(v -> {
            Task currTask = curTask();
            if (currTask != null) currTask.save();
        });

        binding.searchButton.addOnCheckedChangeListener((buttonView, isChecked) -> {
            // 搜索栏从上方落下/收回，避免瞬间弹出
            if (isChecked) {
                ensureSearchControls();
                AnimUtil.show(searchBinding.searchBox, -8f);
                AnimUtil.show(searchBinding.searchOptionBox, -8f);
            } else if (searchBinding != null) {
                AnimUtil.hide(searchBinding.searchBox, -8f);
                AnimUtil.hide(searchBinding.searchOptionBox, -8f);
            }
            // 搜索时把标题、撤销/重做、辅助工具与跳回按钮的宽度让给输入框
            searching = isChecked;
            binding.title.setVisibility(isChecked ? View.GONE : View.VISIBLE);
            binding.cardLayout.setSearchActive(isChecked);
            applyTopBarMode();
            if (searchBinding != null) searchBinding.searchEdit.setText("");
        });

        // 辅助工具开关：顶栏/溢出栏/更多菜单三处同步，实际状态仍是 showEditTools
        binding.auxButton.setChecked(showEditTools);
        binding.auxButton.addOnCheckedChangeListener((buttonView, isChecked) -> applyAuxTools(isChecked));

        binding.jumpBackButton.addOnLayoutChangeListener((v, left, top, right, bottom,
                                                          oldLeft, oldTop, oldRight, oldBottom) -> updateTitleMaxWidth());
        binding.moreButton.setOnClickListener(v -> showTaskMenu());

        binding.addButton.setOnClickListener(v -> binding.cardLayout.whenLoaded(() -> {
            Task currTask = curTask();
            if (currTask == null) return;
            new SelectActionDialog(requireContext(), currTask, action -> {
                ActionCard card = binding.cardLayout.addCard(action);
                if (card == null) return;
                binding.cardLayout.initCardPos(card);
            }).show();
        }));

        binding.sortButton.setOnClickListener(v -> arrangeCards());

        binding.editButton.setOnClickListener(v -> {
            boolean editable = !binding.editButton.isChecked();
            SettingSaver.BLUEPRINT_EDITABLE.set(editable);
            binding.cardLayout.setEditable(editable);
            updateUndoButtons();
        });
        binding.editButton.setChecked(!SettingSaver.BLUEPRINT_EDITABLE.get());
        binding.cardLayout.setEditable(SettingSaver.BLUEPRINT_EDITABLE.get());
        updateUndoButtons();

        // 粘贴：切换与暂存组同样式的复制组面板
        binding.pasteButton.setOnClickListener(v -> binding.cardLayout.whenLoaded(() -> {
            if (copyGroups.isEmpty()) return;
            toggleCopyPanel();
        }));
        updateCopyPasteState();

        binding.pasteButton.setOnLongClickListener(v -> {
            copyGroups.clear();
            updateCopyPasteState();
            return true;
        });

        binding.cachedPinBox.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
            @Override
            public void onChildViewAdded(View parent, View child) {
                binding.cachedPinBar.setVisibility(View.VISIBLE);
            }

            @Override
            public void onChildViewRemoved(View parent, View child) {
                binding.cachedPinBar.setVisibility(binding.cachedPinBox.getChildCount() == 0 ? View.GONE : View.VISIBLE);
            }
        });

        refreshUI();

        initEditTools();
        binding.cardLayout.setJumpBackButton(binding.jumpBackButton);
        binding.jumpBackButton.setOnClickListener(v -> binding.cardLayout.jumpBack());
        // 点画布收起复制面板（与暂存面板一致）
        binding.cardLayout.setOnCanvasTouchListener(() -> {
            if (copyPanel != null) copyPanel.setVisibility(View.GONE);
        });
        binding.cardLayout.initSavedGroupViews(binding.savedGroupPanel, binding.savedGroupListBox);
        binding.cardLayout.setSavedGroupBarButton(binding.savedGroupBarButton);
        binding.cardLayout.addSavedGroupBadge(binding.savedGroupBarButton);
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), callback);

        return binding.getRoot();
    }

    // 选择操作只依赖当前视图，首次选中时才构造并绑定控件。
    private void ensureSelectionToolbar() {
        if (selectionToolbar != null) return;
        ViewBlueprintSelectionToolbarBinding toolbar =
                ViewBlueprintSelectionToolbarBinding.bind(binding.selectionToolbarStub.inflate());
        selectionToolbar = toolbar;
        int margin = (int) DisplayUtil.dp2px(requireContext(), DisplayUtil.isPortrait(requireContext()) ? 48 : 24);
        DisplayUtil.setViewMargin(toolbar.getRoot(), 0, 0, 0, margin);
        binding.cardLayout.bindSavedGroupSelectionButton(toolbar.savedGroupButton);
        binding.cardLayout.addSavedGroupBadge(toolbar.savedGroupButton);
        toolbar.exchangeButton.setOnClickListener(v -> AppUtil.showEditDialog(getContext(), R.string.task_exchange_to_custom, "", result -> {
            if (result.isEmpty()) return;

            Task currTask = curTask();
            if (currTask == null) return;
            Task innerTask = new Task();
            List<Action> selectedActionsCopy = binding.cardLayout.getSelectedActionsCopy();
            int offsetX = Integer.MAX_VALUE, offsetY = Integer.MAX_VALUE;
            for (Action action : selectedActionsCopy) {
                Point pos = action.getPos();
                offsetX = Math.min(offsetX, pos.x);
                offsetY = Math.min(offsetY, pos.y);
            }
            for (Action action : selectedActionsCopy) {
                action.getPos().offset(-offsetX, -offsetY);
                // 避免与已有的action重叠
                action.getPos().offset(20, 0);
            }
            selectedActionsCopy.forEach(innerTask::addAction);

            innerTask.addAction(new CustomStartAction());
            innerTask.addAction(new CustomEndAction());
            innerTask.setTitle(result);
            currTask.addTask(innerTask);
            currTask.save();
            pushStack(innerTask);
            // pushStack 切任务会清空历史，因此命令在进入子任务之后再记录
            if (undoManager != null) {
                undoManager.record(new ExchangeCommand(currTask, innerTask,
                        () -> {
                            if (curTask() == innerTask) popStack();
                        },
                        () -> {
                            if (curTask() != innerTask) pushStack(innerTask);
                        }));
            }
        }));

        toolbar.lockButton.setOnClickListener(v -> {
            boolean locked = toolbar.lockButton.isChecked();
            toolbar.lockButton.setIconResource(locked ? R.drawable.icon_lock : R.drawable.icon_lock_open);
            toolbar.lockButton.setChecked(locked);
            List<Action> selectedActions = binding.cardLayout.getSelectedActions();
            List<Boolean> before = new ArrayList<>();
            selectedActions.forEach(action -> before.add(action.isLocked()));
            selectedActions.forEach(action -> {
                action.setLocked(locked);
                ActionCard card = binding.cardLayout.getActionCard(action);
                if (card != null) card.refreshCardLockState();
            });
            binding.cardLayout.recordActionLock(selectedActions, before);
        });

        // 复制：多次复制会累积成多组，粘贴按钮角标显示组数
        // 单击复制：直接在原地复制一份并选中（不进粘贴板）
        toolbar.copyButton.setOnClickListener(v -> binding.cardLayout.whenLoaded(() -> {
            List<Action> selectedActions = binding.cardLayout.getSelectedActionsCopy();
            if (selectedActions.isEmpty()) return;
            binding.cardLayout.addSelectedCopies(selectedActions);
        }));

        // 长按复制：放进复制面板，供多次粘贴使用
        toolbar.copyButton.setOnLongClickListener(v -> {
            binding.cardLayout.whenLoaded(() -> {
                List<Action> selectedActions = binding.cardLayout.getSelectedActionsCopy();
                if (!selectedActions.isEmpty()) copyGroups.add(new CopyGroup(selectedActions));
                updateCopyPasteState();
                binding.cardLayout.cleanSelectedCards();
            });
            return true;
        });
        toolbar.deleteButton.setOnClickListener(v -> binding.cardLayout.whenLoaded(() -> {
            if (cancelPendingDelete != null) {
                cancelPendingDelete.run();
                // 多选删除合成一条撤销命令
                binding.cardLayout.removeCards(new HashSet<>(binding.cardLayout.selectedCards));
                binding.cardLayout.selectedCards.clear();
                toolbar.getRoot().setVisibility(View.GONE);
            } else {
                toolbar.deleteButton.setChecked(true);
                toolbar.deleteButton.setContentDescription(toolbar.deleteButton.getContext().getString(R.string.control_confirm_delete));
                cancelPendingDelete = () -> {
                    toolbar.deleteButton.removeCallbacks(cancelPendingDelete);
                    toolbar.deleteButton.setChecked(false);
                    toolbar.deleteButton.setContentDescription(toolbar.deleteButton.getContext().getString(R.string.control_bar_delete));
                    cancelPendingDelete = null;
                };
                toolbar.deleteButton.postDelayed(cancelPendingDelete, 1500);
            }
        }));

    }

    // 图标、主题色和读屏提示同步切换，保留原按钮的布局与点击区域。
    private void updateRunButton() {
        if (binding == null) return;
        boolean running = observedTaskId != null && TaskExecutionRegistry.isTaskRunning(observedTaskId);
        if (showingStop == running) return;
        showingStop = running;
        MaterialButton button = binding.runButton;
        button.setIconResource(running ? R.drawable.icon_stop : R.drawable.icon_play_arrow);
        button.setIconTint(running ? ColorStateList.valueOf(DisplayUtil.getAttrColor(
                button.getContext(), androidx.appcompat.R.attr.colorError)) : runIconTint);
        button.setContentDescription(getString(running ? R.string.stop_task_action : R.string.blueprint_run_task));
    }

    // 停止优先于启动节流。任务恰好结束时，点到尚未刷新的停止图标也不能重新启动。
    private void toggleTaskRun() {
        Task current = curTask();
        if (current == null) return;
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (showingStop || TaskExecutionRegistry.isTaskRunning(current.getId())) {
            if (service != null) service.stopTask(current);
            updateRunButton();
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now - lastRunClick < 300) return;
        lastRunClick = now;
        if (service == null || !service.isEnabled()) {
            Toast.makeText(requireContext(), R.string.blueprint_run_hint, Toast.LENGTH_SHORT).show();
            return;
        }
        for (Action action : current.getActions()) {
            if (action instanceof ManualStartAction manual) {
                // 执行会复制整个任务，先释放视口外卡片降低内存峰值。
                binding.cardLayout.releaseOffscreenCards();
                service.runTask(current, manual);
                updateRunButton();
                return;
            }
        }
        int hint = current.getActions(StartAction.class).isEmpty()
                ? R.string.blueprint_run_no_manual : R.string.blueprint_run_trigger_only;
        Toast.makeText(requireContext(), hint, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onDestroyView() {
        observedTaskId = null;
        TaskExecutionRegistry.removeObserver(runObserver);
        runHandler.removeCallbacksAndMessages(null);
        super.onDestroyView();
        taskOpenRevision++;
        setHideActivityBackground(SettingSaver.APP_HIDE_ACTIVITY_BACKGROUND.get());

        while (!taskStack.empty()) {
            Task t = taskStack.pop();
            t.save();
            TaskSaver.getInstance().unpin(t.getId());
        }

        Window window = requireActivity().getWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(true);
        } else {
            View decor = window.getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                    & ~(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN));
        }

        // 主动释放卡片树并断开 binding：否则视图树可能被 Fragment 字段/导航缓存留住，
        // 每次打开大任务都会留下约一窗卡片（实测约 +110MB），几次就 OOM
        if (undoManager != null) {
            undoManager.setOnChangedListener(null);
            undoManager.clear();
            undoManager = null;
        }
        lastTask = null;
        if (binding != null) {
            binding.cardLayout.setUndoManager(null);
            binding.cardLayout.releaseAllCards();
            binding = null;
        }
        searchBinding = null;
        copyPanel = null;
        copyPanelList = null;
        overflowBinding = null;
        if (cancelPendingDelete != null) cancelPendingDelete.run();
        selectionToolbar = null;
        steeringWheel = null;
        zoomBar = null;
    }

    // 空栈安全取当前任务（异步加载期间栈可能还没压入）
    private Task curTask() {
        return taskStack.isEmpty() ? null : taskStack.peek();
    }

    // 冷任务在后台读取，缓存命中时也要等首个界面初始化结束。
    private void loadTaskAsync(String taskId, boolean closeOnFailure) {
        long revision = ++taskOpenRevision;
        TaskSaver.getInstance().loadAsync(taskId, task -> {
            if (binding != null) finishLoadingTask(revision, task, closeOnFailure);
            else new Handler(Looper.getMainLooper()).post(() -> finishLoadingTask(revision, task, closeOnFailure));
        });
    }

    private void finishLoadingTask(long revision, Task task, boolean closeOnFailure) {
        if (revision != taskOpenRevision || !isAdded() || binding == null) return;
        if (task != null) {
            pushStack(task);
        } else if (closeOnFailure) {
            Toast.makeText(requireContext(), R.string.blueprint_task_load_failed, Toast.LENGTH_SHORT).show();
            requireActivity().getOnBackPressedDispatcher().onBackPressed();
        }
    }

    public void pushStack(Task task) {
        if (task == null) return;

        if (!taskStack.empty()) taskStack.peek().save();

        Task previous = taskStack.empty() ? null : taskStack.peek();
        taskStack.remove(task);
        taskStack.push(task);
        // 蓝图会话存活期间 pin 住当前任务，禁止 TaskSaver 回收
        if (previous != null && previous != task) TaskSaver.getInstance().unpin(previous.getId());
        TaskSaver.getInstance().pin(task.getId());

        setTask(task);
    }

    public void popStack() {
        if (taskStack.empty()) return;
        Task task = taskStack.pop();
        task.save();
        TaskSaver.getInstance().unpin(task.getId());

        if (!taskStack.empty()) {
            task = taskStack.peek();
            TaskSaver.getInstance().pin(task.getId());
            setTask(task);
        }
    }

    public void setTask(Task task) {
        arrangeRevision++;
        taskOpenRevision++;
        // 先提交残留的针脚值编辑：切任务会移除旧卡片，detach 时再提交会往新任务历史里塞旧命令
        PinView.commitActiveValueEdit();
        // 切到不同任务（按对象身份，避免回收后重新解析出同 id 新实例）时历史失效；
        // 撤销/重做过程中跨任务跳转（转自定义任务）保留栈
        if (undoManager != null && !undoManager.isApplying() && lastTask != null && lastTask != task) {
            undoManager.clear();
        }
        if (lastTask != task) lastRunClick = 0;
        lastTask = task;
        observedTaskId = task.getId();
        updateRunButton();
        binding.cardLayout.setTask(task);
        binding.title.setText(task.getTitle());
        callback.setEnabled(taskStack.size() > 1);
        updateUndoButtons();
    }

    // 快照与提交都在主线程；切任务、再次排列或编辑发生时，丢弃过期结果。
    private void arrangeCards() {
        CardLayoutView layout = binding.cardLayout;
        Task task = layout.getTask();
        if (task == null || !layout.isLoaded() || !layout.isEditable()) return;
        NavController navigation = MainActivity.navController();
        if (navigation == null) return;
        NavBackStackEntry navigationEntry = navigation.getCurrentBackStackEntry();
        PinView.commitActiveValueEdit();
        long revision = ++arrangeRevision;
        Map<String, Point> before = layout.capturePositions();
        List<Action> roots = task.getActions(StartAction.class);
        roots.addAll(task.getActions(CustomStartAction.class));
        CardLayoutHelper.Arrangement snapshot = CardLayoutHelper.captureArrangement(layout, task, roots);
        ThreadUtil.execute(() -> {
            Map<String, Point> after = snapshot.calculate();
            layout.post(() -> {
                if (binding == null || binding.cardLayout != layout || arrangeRevision != revision
                        || navigation.getCurrentBackStackEntry() != navigationEntry
                        || layout.getTask() != task || !layout.isEditable() || !before.equals(layout.capturePositions())) return;
                after.forEach((id, pos) -> {
                    Action action = task.getAction(id);
                    if (action != null && !action.isLocked()) action.setPos(pos.x, pos.y);
                });
                layout.refreshArrangedCards();
                layout.recordArrange(before);
                task.save();
            });
        });
    }

    // 任务代码整体替换后的统一重载：作废场景缓存后按新任务树重建画布
    private void reloadTaskAfterCode(Task task) {
        if (binding == null) return;
        task.save();
        binding.cardLayout.invalidateScene(task.getId());
        setTask(task);
        updateUndoButtons();
    }

    private String safeTaskCode(Task task) {
        try {
            return TaskCode.dump(task);
        } catch (Exception e) {
            return null;
        }
    }

    // 打开任务代码：应用前文本现在才生成，避免每次打开任务菜单都整树 dump
    private void openTaskCode(Task task, boolean cardPicker) {
        String codeBefore = safeTaskCode(task);
        Runnable onApplied = buildCodeApplied(task, codeBefore);
        if (cardPicker) {
            TaskCodeDialog.showCardPicker(requireContext(), task, onApplied);
        } else {
            TaskCodeDialog.show(requireContext(), task, onApplied);
        }
    }

    private Runnable buildCodeApplied(Task task, String codeBefore) {
        return () -> {
            reloadTaskAfterCode(task);
            // 整树替换后旧命令引用的对象已失效：先清空，再把本次应用记成一条可撤销命令。
            // 应用后文本由命令在撤销时现场截取，避免这里再 dump 一次大任务
            if (undoManager != null) {
                undoManager.clear();
                if (codeBefore != null) {
                    undoManager.record(new TaskCodeApplyCommand(task, codeBefore,
                            () -> reloadTaskAfterCode(task)));
                }
            }
            if (isAdded()) {
                Toast.makeText(requireContext(), R.string.task_code_applied, Toast.LENGTH_SHORT).show();
            }
        };
    }

    private void applyAuxTools(boolean enabled) {
        if (showEditTools != enabled) {
            showEditTools = enabled;
            applyControlLayout();
        }
        if (binding == null) return;
        if (binding.auxButton.isChecked() != enabled) binding.auxButton.setChecked(enabled);
        if (overflowBinding != null && overflowBinding.overflowAuxButton.isChecked() != enabled) {
            overflowBinding.overflowAuxButton.setChecked(enabled);
        }
        applyEditToolsVisible(binding.searchButton.isChecked());
    }

    private void bindHistoryButtons(MaterialButton undo, MaterialButton redo) {
        undo.setOnClickListener(v -> {
            String label = undoManager == null ? "" : undoManager.getUndoLabel();
            if (binding.cardLayout.undo()) showHistoryToast(R.string.blueprint_undo_done, label);
        });
        redo.setOnClickListener(v -> {
            String label = undoManager == null ? "" : undoManager.getRedoLabel();
            if (binding.cardLayout.redo()) showHistoryToast(R.string.blueprint_redo_done, label);
        });
        // 长按撤销按钮清空历史；不额外占位
        undo.setOnLongClickListener(v -> {
            if (undoManager != null) undoManager.clear();
            Toast.makeText(requireContext(), R.string.blueprint_history_cleared, Toast.LENGTH_SHORT).show();
            return true;
        });
    }

    // 按钮灰显：没有历史或编辑锁定时不可点；搜索激活时隐藏，给输入框让位
    private void updateUndoButtons() {
        if (binding == null || undoManager == null) return;
        boolean editable = binding.cardLayout.isEditable();
        boolean canUndo = !searching && editable && undoManager.canUndo();
        boolean canRedo = !searching && editable && undoManager.canRedo();
        binding.undoButton.setEnabled(canUndo);
        binding.redoButton.setEnabled(canRedo);
        if (overflowBinding != null) {
            overflowBinding.overflowUndoButton.setEnabled(canUndo);
            overflowBinding.overflowRedoButton.setEnabled(canRedo);
        }
    }

    private void showHistoryToast(int resId, String label) {
        if (label == null || label.isEmpty()) return;
        Toast.makeText(requireContext(), getString(resId, label), Toast.LENGTH_SHORT).show();
    }

    // 搜索首次打开时创建控件，避免在蓝图首屏初始化隐藏的输入框和选项。
    private void ensureSearchControls() {
        if (searchBinding != null) return;
        searchBinding = ViewBlueprintSearchBinding.inflate(getLayoutInflater(), binding.searchColumn, true);
        // 第二行独占顶栏宽度，避免窄屏或较长的计数挤掉右侧筛选按钮。
        searchBinding.getRoot().removeView(searchBinding.searchOptionBox);
        binding.topBar.addView(searchBinding.searchOptionBox);
        setResultCount("");

        List<Action> searchActions = new ArrayList<>();
        AtomicInteger index = new AtomicInteger();
        searchBinding.searchEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                searchActions.clear();
                setResultCount("");
            }
        });

        searchBinding.nextButton.setOnClickListener(v -> {
            if (searchActions.isEmpty()) {
                searchActions.addAll(searchActions());
                setResultCount(getString(R.string.search_card_count, 0, 0));
                if (searchActions.isEmpty()) return;

                index.set(0);
                Task currTask = curTask();
                tryFocusAction(currTask, searchActions.get(index.get()));
                setResultCount(getString(R.string.search_card_count, index.get() + 1, searchActions.size()));
            } else {
                index.getAndIncrement();
                if (index.get() >= searchActions.size()) {
                    index.set(0);
                }
                tryFocusAction(curTask(), searchActions.get(index.get()));
                setResultCount(getString(R.string.search_card_count, index.get() + 1, searchActions.size()));
            }
        });

        searchBinding.preButton.setOnClickListener(v -> {
            if (searchActions.isEmpty()) {
                searchActions.addAll(searchActions());
                setResultCount(getString(R.string.search_card_count, 0, 0));
                if (searchActions.isEmpty()) return;

                index.set(searchActions.size() - 1);
                Task currTask = curTask();
                tryFocusAction(currTask, searchActions.get(index.get()));
                setResultCount(getString(R.string.search_card_count, index.get() + 1, searchActions.size()));
            } else {
                index.getAndDecrement();
                if (index.get() < 0) {
                    index.set(searchActions.size() - 1);
                }
                tryFocusAction(curTask(), searchActions.get(index.get()));
                setResultCount(getString(R.string.search_card_count, index.get() + 1, searchActions.size()));
            }
        });

        searchBinding.pinyinCheck.addOnCheckedChangeListener((buttonView, isChecked) -> {
            SettingSaver.BLUEPRINT_SEARCH_WITH_PINYIN.set(isChecked);
            searchActions.clear();
            setResultCount("");
        });
        searchBinding.pinyinCheck.setChecked(SettingSaver.BLUEPRINT_SEARCH_WITH_PINYIN.get());

        searchBinding.posCheck.addOnCheckedChangeListener((buttonView, isChecked) -> {
            SettingSaver.BLUEPRINT_SEARCH_WITH_POSITION.set(isChecked);
            searchActions.clear();
            setResultCount("");
        });
        searchBinding.posCheck.setChecked(SettingSaver.BLUEPRINT_SEARCH_WITH_POSITION.get());

        searchBinding.caseCheck.addOnCheckedChangeListener((buttonView, isChecked) -> {
            SettingSaver.BLUEPRINT_SEARCH_WITH_CASE.set(isChecked);
            searchActions.clear();
            setResultCount("");
        });
        searchBinding.caseCheck.setChecked(SettingSaver.BLUEPRINT_SEARCH_WITH_CASE.get());

        searchBinding.regCheck.addOnCheckedChangeListener((buttonView, isChecked) -> {
            SettingSaver.BLUEPRINT_SEARCH_WITH_REGEX.set(isChecked);
            searchActions.clear();
            setResultCount("");
        });
        searchBinding.regCheck.setChecked(SettingSaver.BLUEPRINT_SEARCH_WITH_REGEX.get());
    }

    private List<Action> searchActions() {
        List<Action> searchActions = new ArrayList<>();
        Editable text = searchBinding.searchEdit.getText();
        if (text == null || text.length() == 0) return searchActions;
        String searchString = text.toString();

        boolean pinyin = searchBinding.pinyinCheck.isChecked();
        boolean matchPos = searchBinding.posCheck.isChecked();
        boolean matchCase = searchBinding.caseCheck.isChecked();
        boolean regex = searchBinding.regCheck.isChecked();

        if (!matchCase) searchString = searchString.toLowerCase();
        Pattern pattern = null;
        if (regex) pattern = AppUtil.getPattern(searchString);

        Task currTask = curTask();
        if (currTask == null) return searchActions;
        for (Action action : currTask.getActions()) {
            boolean matched = false;
            if (matchPos) {
                Point pos = action.getPos();
                String posString = pos.x + "," + pos.y;
                if (regex) {
                    if (pattern != null && pattern.matcher(posString).find()) {
                        searchActions.add(action);
                        matched = true;
                    }
                } else {
                    if (posString.contains(searchString)) {
                        searchActions.add(action);
                        matched = true;
                    }
                }
            }
            if (!matched) {
                String actionString = action.getFullDescription();
                if (!matchCase) {
                    actionString = actionString.toLowerCase();
                }
                if (regex) {
                    if (pattern != null && pattern.matcher(actionString).find()) {
                        searchActions.add(action);
                        matched = true;
                    }
                } else {
                    if (actionString.contains(searchString)) {
                        searchActions.add(action);
                        matched = true;
                    }
                }
            }

            if (!matched && pinyin) {
                if (AppUtil.isPinyinContains(action.getFullDescription(), searchString)) {
                    searchActions.add(action);
                }
            }
        }
        return searchActions;
    }

    private void setHideActivityBackground(boolean hide) {
        int taskId = requireActivity().getTaskId();
        ActivityManager manager = (ActivityManager) requireActivity().getSystemService(Context.ACTIVITY_SERVICE);
        if (manager != null) {
            List<ActivityManager.AppTask> taskList = manager.getAppTasks();
            if (taskList != null) {
                for (ActivityManager.AppTask task : taskList) {
                    ActivityManager.RecentTaskInfo taskInfo = task.getTaskInfo();
                    if (taskInfo == null) continue;
                    if (taskInfo.id == taskId) task.setExcludeFromRecents(hide);
                }
            }
        }
    }
    // ===== 复制组浮动面板（与暂存组同样式）=====
    private com.google.android.material.card.MaterialCardView copyPanel;
    private android.widget.LinearLayout copyPanelList;


    private void toggleCopyPanel() {
        if (copyGroups.isEmpty()) {
            if (copyPanel != null) copyPanel.setVisibility(View.GONE);
            return;
        }
        if (copyPanel == null) buildCopyPanel();
        boolean show = copyPanel.getVisibility() != View.VISIBLE;
        copyPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) refreshCopyPanel();
    }

    private void buildCopyPanel() {
        var panel = top.bogey.touch_tool.databinding.PanelBlueprintCopyBinding.inflate(
                getLayoutInflater(), binding.getRoot(), true);
        copyPanel = panel.getRoot();
        copyPanelList = panel.copyList;
    }

    // 复制组和暂存组共用行尺寸，名称占剩余空间，长名称不挤出操作按钮。
    private void refreshCopyPanel() {
        if (copyPanelList == null) return;
        copyPanelList.removeAllViews();
        int height = getResources().getDimensionPixelSize(R.dimen.blueprint_group_row);
        int padding = getResources().getDimensionPixelSize(R.dimen.blueprint_group_padding);
        var params = copyPanel.getLayoutParams();
        params.height = Math.min(4, copyGroups.size()) * height + padding * 2;
        copyPanel.setLayoutParams(params);
        for (int i = copyGroups.size() - 1; i >= 0; i--) {
            final int index = i;
            CopyGroup group = copyGroups.get(i);
            var row = ItemBlueprintGroupBinding.inflate(getLayoutInflater(), copyPanelList, true);
            String name = group.name;
            if (name == null || name.isEmpty()) name = getString(R.string.blueprint_copy_group_item, index + 1, group.actions.size());
            row.label.setText(name);
            row.label.setOnLongClickListener(v -> {
                top.bogey.touch_tool.utils.AppUtil.showEditDialog(requireContext(),
                        R.string.blueprint_copy_group_name, group.name == null ? "" : group.name, newName -> {
                            group.name = newName == null ? "" : newName;
                            refreshCopyPanel();
                        });
                return true;
            });

            row.move.setVisibility(View.GONE);
            row.paste.setVisibility(View.VISIBLE);
            row.paste.setOnClickListener(v -> {
                binding.cardLayout.pasteActionsAtViewCenter(group.actions);
                refreshCopyPanel();
            });
            row.delete.setOnClickListener(v -> {
                copyGroups.remove(index);
                updateCopyPasteState();
                if (copyGroups.isEmpty()) copyPanel.setVisibility(View.GONE);
                else refreshCopyPanel();
            });
        }
    }

}
