package top.bogey.touch_tool.ui;

import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.Animation;
import android.view.animation.AnimationUtils;
import android.view.animation.DecelerateInterpolator;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;
import androidx.lifecycle.Lifecycle;
import androidx.navigation.NavController;
import androidx.navigation.NavDestination;
import androidx.navigation.Navigation;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.LinkedHashMap;
import java.util.Map;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.ActivityMainBinding;
import top.bogey.touch_tool.service.A11yServiceController;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.ui.blueprint.BlueprintLayoutCache;
import top.bogey.touch_tool.ui.blueprint.BlueprintView;
import top.bogey.touch_tool.ui.blueprint.selecter.gamepad.GamepadConfigDialog;
import top.bogey.touch_tool.ui.setting.SettingView;
import top.bogey.touch_tool.ui.task.TaskView;
import top.bogey.touch_tool.ui.tool.ToolView;
import top.bogey.touch_tool.ui.tool.task_manager.ImportTaskDialog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.gamepad.GamepadInputManager;

public class MainActivity extends FloatViewActivity {
    public static final String INTENT_KEY_OPEN_TASK = "INTENT_KEY_OPEN_TASK";
    // 蓝图页的导航参数名，与 nav_main.xml 的 argument 保持一致
    public static final String ARG_TASK_ID = "taskId";

    private static final String KEY_TAB_ID = "KEY_TAB_ID";
    // 底部 Tab：三个页面常驻在 tabBox 里，切页只做 show/hide，不走导航图也不重建视图
    private static final int TAB_TASK = R.id.task;
    private static final int TAB_TOOL = R.id.tool;
    private static final int TAB_SETTING = R.id.setting;
    private static final int[] TAB_IDS = {TAB_TASK, TAB_TOOL, TAB_SETTING};
    // 底部导航栏显隐动画时长，与 nav 转场动画保持一致
    private static final long NAV_BAR_ANIM_DURATION = 300L;
    // 列表就绪后预热「设置」页的延时：留一点余量，不和首屏动画抢同一帧
    private static final long TAB_WARM_UP_DELAY = 400L;
    // 列表迟迟没就绪时的兜底预热延时
    private static final long TAB_WARM_UP_FALLBACK_DELAY = 5000L;

    private ActivityMainBinding binding;
    private final Map<Integer, Fragment> tabFragments = new LinkedHashMap<>();
    private int currentTabId = View.NO_ID;
    private boolean syncingMenu = false;
    private boolean navListenerBound = false;
    private final Runnable warmUpRunnable = this::warmUpSettingTab;
    private boolean warmUpDeferred;
    private final BlueprintLayoutCache blueprintLayout = new BlueprintLayoutCache();

    // 蓝图页面只取本 Activity 准备的空布局。
    public BlueprintLayoutCache getBlueprintLayout() {
        return blueprintLayout;
    }

    // 当前可见的页面：二级页优先，没有二级页时是当前选中的 Tab 页
    public static Fragment getCurrentFragment() {
        MainActivity activity = MainApplication.getInstance().getActivity();
        if (activity == null) return null;
        Fragment host = activity.getSupportFragmentManager().getPrimaryNavigationFragment();
        if (host != null) {
            Fragment destination = host.getChildFragmentManager().getPrimaryNavigationFragment();
            if (destination != null && !(destination instanceof HomeFragment)) return destination;
        }
        return activity.getCurrentTabFragment();
    }

    // 当前选中的 Tab 页（蓝图等二级页不在其中）
    public Fragment getCurrentTabFragment() {
        return tabFragments.get(currentTabId);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 回到前台后再补上状态保存期间推迟的预热。
        if (warmUpDeferred) {
            warmUpDeferred = false;
            binding.getRoot().removeCallbacks(warmUpRunnable);
            binding.getRoot().postDelayed(warmUpRunnable, TAB_WARM_UP_DELAY);
        }
        // 给了系统无障碍权限但应用内总开关没开的，回前台时自动补开（首次授权后无需再点总开关）
        MainAccessibilityService.syncEnableState();
        A11yServiceController.onMainOpened(this);
    }

    // 手柄录入/测试会话激活时，在主窗口这一层接管匹配的手柄输入；
    // 会话没激活时完全走原有分发，方向键导航、按键快捷键都不受影响
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (GamepadInputManager.getInstance().handleForegroundKeyEvent(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (GamepadInputManager.getInstance().handleForegroundMotionEvent(event)) return true;
        return super.dispatchGenericMotionEvent(event);
    }

    // MainActivity 自己消费旋转事件（configChanges）：手柄弹窗需要按新方向重建窗口尺寸
    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        GamepadConfigDialog.notifyConfigurationChanged();
        if (binding != null && binding.tabBox.getVisibility() == View.VISIBLE) blueprintLayout.prepare(this);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainApplication.getInstance().setActivity(this);

        binding = ActivityMainBinding.inflate(getLayoutInflater());

        setContentView(binding.getRoot());

        SettingSaver.getInstance().init(this);
        blueprintLayout.prepare(this);

        restoreTabs(savedInstanceState);
        setupNavigation();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        binding.getRoot().removeCallbacks(warmUpRunnable);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(KEY_TAB_ID, currentTabId);
    }

    @Override
    protected void onStart() {
        super.onStart();

        bindNavListener();

        String runningError = SettingSaver.APP_RUNNING_ERROR.get();
        if (runningError != null && !runningError.isEmpty()) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.dialog_title)
                    .setMessage(R.string.running_error_tips)
                    .setPositiveButton(R.string.copy_and_join, (dialog, which) -> {
                        AppUtil.copyToClipboard(this, runningError, true);
                        AppUtil.gotoUrl(this, getString(R.string.setting_qq_group_url));
                        dialog.dismiss();
                    })
                    .setNegativeButton(R.string.copy, (dialog, which) -> {
                        AppUtil.copyToClipboard(this, runningError, true);
                        dialog.dismiss();
                    })
                    .setNeutralButton(R.string.cancel, null)
                    .show();
            SettingSaver.APP_RUNNING_ERROR.set("");
        }

        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    // ---------- 底部 Tab 常驻页 ----------

    private static boolean isTab(int id) {
        return id == TAB_TASK || id == TAB_TOOL || id == TAB_SETTING;
    }

    private static String tabTag(int id) {
        return "tab_" + id;
    }

    private static int tabIndex(int id) {
        for (int i = 0; i < TAB_IDS.length; i++) {
            if (TAB_IDS[i] == id) return i;
        }
        return -1;
    }

    private Fragment createTab(int id) {
        // R.id 在应用模块里不是编译期常量，只能用 if 分支而非 switch
        if (id == TAB_TASK) return new TaskView();
        if (id == TAB_TOOL) return new ToolView();
        return new SettingView();
    }

    // 取（或建）Tab 页实例：只建对象，入树由 showTab/warmUpSettingTab 负责
    private Fragment ensureTab(int id) {
        Fragment fragment = tabFragments.get(id);
        if (fragment != null) return fragment;
        // 旋转/进程重建时 FragmentManager 已经恢复过实例，复用它们避免重复入树
        Fragment restored = getSupportFragmentManager().findFragmentByTag(tabTag(id));
        if (restored != null) {
            tabFragments.put(id, restored);
            return restored;
        }
        fragment = createTab(id);
        tabFragments.put(id, fragment);
        return fragment;
    }

    // 启动时恢复：旋转只重建容器，Tab 页与选中项按 saved 状态还原
    private void restoreTabs(@Nullable Bundle savedInstanceState) {
        if (savedInstanceState != null) {
            currentTabId = savedInstanceState.getInt(KEY_TAB_ID, TAB_TASK);
            for (int id : TAB_IDS) {
                Fragment fragment = getSupportFragmentManager().findFragmentByTag(tabTag(id));
                if (fragment != null) tabFragments.put(id, fragment);
            }
        }
        if (tabFragments.containsKey(currentTabId)) return;
        // 首次创建：只建「任务」页，其余按需创建
        currentTabId = View.NO_ID;
        showTab(TAB_TASK, false);
        scheduleWarmUpSetting();
    }

    // 预热「设置」页：等任务列表首屏加载完再建。固定 1200ms 延时经常和列表卡片解析撞车，
    // 主线程被设置页的构建挡住，卡片会晚出现一秒左右（真机实测卡 700ms）
    private void scheduleWarmUpSetting() {
        Fragment fragment = tabFragments.get(TAB_TASK);
        if (fragment instanceof TaskView taskView) {
            // 列表就绪后再留一小段余量，让首屏动画先播完
            taskView.setOnListReady(() -> binding.getRoot().postDelayed(warmUpRunnable, TAB_WARM_UP_DELAY));
        }
        // 列表迟迟没就绪时的兜底，避免设置页永远不预热
        binding.getRoot().postDelayed(warmUpRunnable, TAB_WARM_UP_FALLBACK_DELAY);
    }

    // 切换 Tab：目标页已建好就直接切，没建过则先给一帧骨架反馈再把建页推迟到下一帧
    private void selectTab(int id, boolean animate) {
        if (id == currentTabId) return;
        // 容器被二级页盖住时一律不播切页动画：View 动画在不可见容器里不会推进，
        // 会挂起到容器重新可见的那一帧才补播，表现为返回时「闪一下、像重新加载」
        boolean playAnim = animate && binding.tabBox.getVisibility() == View.VISIBLE;
        if (tabFragments.containsKey(id)) {
            showTab(id, playAnim);
            return;
        }
        // 建页会阻塞主线程一两百毫秒，这一帧先把目标页的顶栏画出来，避免「点了没反应」
        showTabSkeleton(id);
        binding.getRoot().post(() -> {
            if (isFinishing() || isDestroyed()) return;
            showTab(id, playAnim);
            hideTabSkeleton();
        });
    }

    // 真正切页：入树/显示目标页，旧页播完退出动画再隐藏，两页都保留视图
    private void showTab(int id, boolean animate) {
        if (id == currentTabId) return;
        Fragment target = ensureTab(id);
        Fragment current = currentTabId == View.NO_ID ? null : tabFragments.get(currentTabId);
        boolean forward = tabIndex(currentTabId) < 0 || tabIndex(id) > tabIndex(currentTabId);

        FragmentTransaction transaction = getSupportFragmentManager().beginTransaction().setReorderingAllowed(true);
        if (current != null && current != target) {
            if (current.isAdded() && animate) {
                // 旧页要等退出动画播完再 hide，否则动画刚开始它就被藏起来了
                startExitAnimation(current, forward);
            } else if (current.isAdded()) {
                transaction.hide(current);
            }
            transaction.setMaxLifecycle(current, Lifecycle.State.STARTED);
        }
        if (!target.isAdded()) {
            transaction.add(R.id.tabBox, target, tabTag(id));
        } else {
            transaction.show(target);
        }
        transaction.setMaxLifecycle(target, Lifecycle.State.RESUMED);
        transaction.commitNow();

        currentTabId = id;
        View view = target.getView();
        if (view != null) {
            binding.tabBox.bringChildToFront(view);
            // 视图已经建好再起动画，动画的首帧与页面的首帧对齐，不会出现「半程滑入」
            if (animate) view.startAnimation(AnimationUtils.loadAnimation(this, forward ? R.anim.slide_in_right : R.anim.slide_in_left));
        }
        syncMenuSelection(id);
    }

    // 旧页退出：动画结束后再隐藏；期间用户切回来则放弃隐藏
    private void startExitAnimation(@NonNull Fragment fragment, boolean forward) {
        View view = fragment.getView();
        if (view == null) return;
        Animation animation = AnimationUtils.loadAnimation(this, forward ? R.anim.slide_out_left : R.anim.slide_out_right);
        animation.setAnimationListener(new Animation.AnimationListener() {
            @Override
            public void onAnimationStart(Animation animation) {
            }

            @Override
            public void onAnimationEnd(Animation animation) {
                if (fragment == tabFragments.get(currentTabId) || !fragment.isAdded()) return;
                getSupportFragmentManager().beginTransaction()
                        .setReorderingAllowed(true)
                        .hide(fragment)
                        .commitAllowingStateLoss();
            }

            @Override
            public void onAnimationRepeat(Animation animation) {
            }
        });
        view.startAnimation(animation);
    }

    // 空闲预热「设置」页：第一次切过去时已经是现成的视图，只有冷启动路径才付构建成本
    private void warmUpSettingTab() {
        if (isFinishing() || isDestroyed()) return;
        if (tabFragments.containsKey(TAB_SETTING)) return;
        // 列表就绪和兜底回调都可能在打开蓝图后到达，避免在编辑期间构建隐藏的设置页。
        if (getSupportFragmentManager().isStateSaved()
                || binding.tabBox.getVisibility() != View.VISIBLE || hasSecondPage()) {
            warmUpDeferred = true;
            return;
        }
        Fragment fragment = ensureTab(TAB_SETTING);
        FragmentTransaction transaction = getSupportFragmentManager().beginTransaction().setReorderingAllowed(true);
        transaction.add(R.id.tabBox, fragment, tabTag(TAB_SETTING));
        transaction.hide(fragment);
        transaction.setMaxLifecycle(fragment, Lifecycle.State.STARTED);
        transaction.commitNow();
    }

    private void showTabSkeleton(int id) {
        MenuItem item = binding.menuView.getMenu().findItem(id);
        binding.tabSkeletonBar.setTitle(item == null ? "" : item.getTitle());
        binding.tabSkeleton.setVisibility(View.VISIBLE);
    }

    private void hideTabSkeleton() {
        binding.tabSkeleton.setVisibility(View.GONE);
    }

    private void syncMenuSelection(int id) {
        MenuItem item = binding.menuView.getMenu().findItem(id);
        if (item == null || item.isChecked()) return;
        syncingMenu = true;
        binding.menuView.setSelectedItemId(id);
        syncingMenu = false;
    }

    // ---------- 导航（二级页） ----------

    private void setupNavigation() {
        binding.menuView.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            // 同步选中项时也要回 true：返回 false 会被 BottomNavigationView 当成「未处理」而撤销选中
            if (syncingMenu) return true;
            if (!isTab(id)) return false;
            selectTab(id, true);
            return true;
        });
        syncMenuSelection(currentTabId == View.NO_ID ? TAB_TASK : currentTabId);

        // 返回键：栈顶是二级页时先交给导航栈弹栈；只剩 Tab 页时，非「任务」Tab 先回「任务」页，
        // 与原先「Tab 在导航返回栈里」的行为一致
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                // 二级页（蓝图/虚拟屏/模型管理/已安装插件）压栈时不能走下面的 Tab 兜底：
                // 否则返回键会被用来切 Tab、导航栈不动，用户看到的是「按一次没反应，再按一次直接落到任务页」
                if (hasSecondPage()) {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                    setEnabled(true);
                    return;
                }
                if (currentTabId != View.NO_ID && currentTabId != TAB_TASK) {
                    selectTab(TAB_TASK, true);
                    return;
                }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
                setEnabled(true);
            }
        });
    }

    // 导航栈顶是否停在二级页（导航图起始目的地是只有占位界面的 HomeFragment）
    private static boolean hasSecondPage() {
        NavController controller = navController();
        if (controller == null) return false;
        NavDestination destination = controller.getCurrentDestination();
        return destination != null && destination.getId() != R.id.tab_home;
    }

    // 二级页的目的地监听：NavHostFragment 的视图在 onCreate 之后才挂上，只能等 onStart 再绑，
    // 用标记去重，避免每次回前台重复注册
    private void bindNavListener() {
        if (navListenerBound) return;
        NavController controller = navController();
        if (controller == null) return;
        navListenerBound = true;
        controller.addOnDestinationChangedListener((navController, navDestination, bundle) ->
                applyDestination(navDestination.getId()));
        NavDestination current = controller.getCurrentDestination();
        if (current != null) applyDestination(current.getId());
    }

    // 二级页压栈时藏起 Tab 容器（否则半透明的二级页会透出底下的 Tab 页），并收走底部导航栏
    private void applyDestination(int id) {
        boolean home = id == R.id.tab_home;
        // 二级页覆盖期间不测量底下的任务列表，返回时按最新数据布局。
        binding.tabBox.setVisibility(home ? View.VISIBLE : View.GONE);
        if (home) {
            blueprintLayout.prepare(this);
            if (warmUpDeferred) {
                warmUpDeferred = false;
                binding.getRoot().removeCallbacks(warmUpRunnable);
                binding.getRoot().postDelayed(warmUpRunnable, TAB_WARM_UP_DELAY);
            }
            showBottomNavigation();
        } else {
            hideBottomNavigation();
        }
    }

    @Nullable
    public static NavController navController() {
        MainActivity activity = MainApplication.getInstance().getActivity();
        if (activity == null) return null;
        try {
            return Navigation.findNavController(activity, R.id.conView);
        } catch (Exception e) {
            return null;
        }
    }

    // 打开蓝图页：Tab 页常驻在导航图之外，二级页统一从这里进
    public static void openBlueprint(String taskId) {
        NavController controller = navController();
        if (controller == null) return;
        if (controller.getCurrentDestination() != null && controller.getCurrentDestination().getId() != R.id.tab_home) {
            controller.popBackStack(R.id.tab_home, false);
        }
        Bundle args = new Bundle();
        args.putString(ARG_TASK_ID, taskId);
        controller.navigate(R.id.blueprint, args);
    }

    // 打开虚拟屏设置页（设置 Tab 的二级页）
    public static void openSettingPlayView() {
        NavController controller = navController();
        if (controller == null) return;
        controller.navigate(R.id.setting_play_view);
    }

    // 打开模型管理页（工具 Tab 的二级页）
    public static void openModelManagerView() {
        NavController controller = navController();
        if (controller == null) return;
        controller.navigate(R.id.modelManagerView);
    }

    // 打开已安装插件页（工具 Tab 的二级页）
    public static void openInstalledPluginView() {
        NavController controller = navController();
        if (controller == null) return;
        controller.navigate(R.id.installedPluginView);
    }

    @Override
    public boolean onSupportNavigateUp() {
        NavController controller = navController();
        return (controller != null && controller.navigateUp()) || super.onSupportNavigateUp();
    }

    // ---------- 底部导航栏显隐 ----------

    // 立即隐藏底部导航栏：进入选择模式时用，避免导航栏 GONE 引起容器重排，
    // 让随之出现的工具栏先落在旧位置再跳下来
    public void hideBottomNavigationImmediately() {
        View view = binding.menuView;
        view.animate().cancel();
        view.setVisibility(View.GONE);
        view.setAlpha(1f);
        view.setTranslationY(0f);
    }

    public void showBottomNavigationImmediately() {
        View view = binding.menuView;
        view.animate().cancel();
        view.setVisibility(View.VISIBLE);
        view.setAlpha(1f);
        view.setTranslationY(0f);
    }

    // 底部导航栏随页面切换淡入，避免瞬间出现
    public void showBottomNavigation() {
        View view = binding.menuView;
        view.animate().cancel();
        if (view.getVisibility() == View.VISIBLE && view.getAlpha() == 1f && view.getTranslationY() == 0f) return;
        view.setVisibility(View.VISIBLE);
        view.setTranslationY(view.getHeight());
        view.setAlpha(0f);
        view.animate().translationY(0f).alpha(1f)
                .setDuration(NAV_BAR_ANIM_DURATION)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    // 底部导航栏随页面切换淡出，避免瞬间消失造成闪屏
    public void hideBottomNavigation() {
        View view = binding.menuView;
        view.animate().cancel();
        if (view.getVisibility() != View.VISIBLE) return;
        view.setTranslationY(0f);
        view.setAlpha(1f);
        view.animate().translationY(view.getHeight()).alpha(0f)
                .setDuration(NAV_BAR_ANIM_DURATION)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    view.setVisibility(View.GONE);
                    view.setTranslationY(0f);
                    view.setAlpha(1f);
                })
                .start();
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        setIntent(null);

        Uri uri = null;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        } else if (Intent.ACTION_VIEW.equals(intent.getAction())) {
            uri = intent.getData();
        }
        if (uri != null) {
            ImportTaskDialog.showDialog(this, uri);
        }

        if (INTENT_KEY_OPEN_TASK.equals(intent.getAction())) {
            String taskId = intent.getStringExtra(InstantActivity.TASK_ID);
            if (taskId == null || taskId.isEmpty()) return;
            if (!BlueprintView.tryPushStackById(taskId)) {
                selectTab(TAB_TASK, false);
                openBlueprint(taskId);
            }
        }
    }
}
