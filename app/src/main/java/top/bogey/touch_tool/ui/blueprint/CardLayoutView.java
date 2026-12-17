package top.bogey.touch_tool.ui.blueprint;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ComposePathEffect;
import android.graphics.CornerPathEffect;
import android.graphics.DashPathEffect;
import android.graphics.LightingColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.os.Trace;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.OverScroller;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.databinding.ItemBlueprintGroupBinding;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.ShowTextAction;
import top.bogey.touch_tool.bean.action.parent.SyncAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.save.SavedCardGroup;
import top.bogey.touch_tool.bean.save.SavedGroupSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaveListener;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.save.variable.VariableSaveListener;
import top.bogey.touch_tool.bean.save.variable.VariableSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.card.NormalActionCard;
import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutEngine;
import top.bogey.touch_tool.ui.blueprint.card.CardDragMath;
import top.bogey.touch_tool.ui.blueprint.card.ShowTextActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinCachedView;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionByPinDialog;
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionDialog;
import top.bogey.touch_tool.ui.blueprint.undo.AddCardsCommand;
import top.bogey.touch_tool.ui.blueprint.undo.ArrangeCommand;
import top.bogey.touch_tool.ui.blueprint.undo.BlueprintUndoManager;
import top.bogey.touch_tool.ui.blueprint.undo.LinkCommand;
import top.bogey.touch_tool.ui.blueprint.undo.MoveCardsCommand;
import top.bogey.touch_tool.ui.blueprint.undo.PinAddRemoveCommand;
import top.bogey.touch_tool.ui.blueprint.undo.PinLinkSnapshot;
import top.bogey.touch_tool.ui.blueprint.undo.PinReorderCommand;
import top.bogey.touch_tool.ui.blueprint.undo.PinValueCommand;
import top.bogey.touch_tool.ui.blueprint.undo.PropertyCommand;
import top.bogey.touch_tool.ui.blueprint.undo.RemoveCardsCommand;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.PngStreamWriter;

public class CardLayoutView extends FrameLayout implements TaskSaveListener, VariableSaveListener {
    public static final int GRID_DP_SIZE = 12;

    public enum TouchState {
        TOUCH_NONE,
        TOUCH_BACKGROUND,
        TOUCH_CARD,
        TOUCH_PIN,

        TOUCH_SCALE,
        TOUCH_SELECT_AREA,

        TOUCH_DRAG_BACKGROUND,
        TOUCH_DRAG_CARD,
        TOUCH_DRAG_PIN,
        TOUCH_DRAG_LINK
    }

    private static final long LONG_TOUCH_TIME = 300L;

    public interface OnScaleChangedListener {
        void onScaleChanged(float scale);
    }

    private OnScaleChangedListener scaleChangedListener;
    private boolean scaleAllowedForStream;

    // 卡片组暂存：每组是一批动作 id，只存内存不落盘
    private final List<SavedCardGroup> savedCardGroups = new ArrayList<>();
    // 框选等批量改选中时先跳过工具栏刷新
    private boolean batchSelecting = false;
    private final List<ActionCard> savedGroupHighlightCards = new ArrayList<>();
    private int highlightedGroup = -1;
    private boolean savedGroupPanelOpen = false;
    private Runnable onCanvasTouchListener;
    private View savedGroupPanel;
    private ViewGroup savedGroupListBox;
    private View savedGroupButton;
    // 顶栏入口：有暂存组时常驻，用来在没有选中卡片时也能打开面板
    private View savedGroupBarButton;
    private final java.util.Map<android.view.View, com.google.android.material.badge.BadgeDrawable> savedGroupBadges = new java.util.LinkedHashMap<>();

    // 连线跳转：记住跳转前的视图位置，供「跳回」还原
    private PinView focusLinkPin;
    private PinView focusLinkOpposite;
    private View jumpBackButton;
    private boolean searchActive = false;
    private boolean hasSavedOffset = false;
    private float savedOffsetX;
    private float savedOffsetY;

    private final Handler longTouchHandler;
    private final Handler doubleTouchHandler;

    private final float gridSize;
    private final Paint gridPaint;
    private final Paint linkPaint;

    private final ScaleGestureDetector detector;

    private TouchState touchState = TouchState.TOUCH_NONE;
    final Set<ActionCard> selectedCards = new HashSet<>();
    private ActionCard touchedCard;
    // 按下时命中的卡片（onInterceptTouchEvent 只在 DOWN 重算，MOVE 复用）
    private ActionCard interceptCard;

    private final Map<String, String> selectedLinks = new HashMap<>();
    private PinView touchedPin;
    private PinView lastTouchedPin;
    private PinView dragOnPin;

    private RectF selectArea = new RectF();
    private SelectActionDialog actionDialog = null;

    private ViewGroup cacheBox = null;
    private RectF cacheBoxArea = new RectF();
    private final List<CachedPin> cachedPins = new ArrayList<>();

    private float startX, startY, realStartX, realStartY;
    private float lastX, lastY;
    // 拖卡跟手换算：整格位移 + 不足一格的视觉余量（按屏幕像素折算，见 CardDragMath）
    private final CardDragMath.Tracker dragTracker = new CardDragMath.Tracker();
    private boolean movingTouch = false;

    private float offsetX, offsetY, scale;
    // 布局信息按 taskId 键控：修复「recycle 后重新 parse 出新实例身份 → 丢布局信息 + 强引用泄漏」
    private final Map<String, TaskEditLayoutInfo> layoutInfoMap = new HashMap<>();
    // 会话缓存场景：taskId → 已物化卡片，上限 3，返回上层任务时复用
    private final Map<String, CardScene> sceneCache = new LinkedHashMap<>();
    // 会话缓存按「缓存卡片总数」封顶：一个 3000 卡任务物化窗口就 ~260 张（约 100MB），
    // 按任务个数留 3 个会在切几次大任务后把 512MB 堆吃满（已实测 OOM）。
    // 窗口虚拟化之后单窗只有几十张，这里再压到 60 张，缓存只对「小任务来回切」有意义
    private static final int MAX_SCENE_CARDS = 60;
    // 当前是否为恢复的缓存场景（未经 CardLoader 物化）
    private boolean restored = false;

    private final Map<String, ActionCard> cards = new HashMap<>();
    private final Map<String, ActionCard> fadingCards = new HashMap<>();
    private Task task;

    // 视口虚拟化（大任务）：只物化视口附近卡片，远屏卡片按需重建，避免几十万 View 撑爆堆。
    // 普通任务（<= 阈值）仍全量物化，行为与旧版一致。
    private List<Action> allActions = new ArrayList<>();    // 全量动作快照，供按需物化
    private final Map<String, Action> actionById = new HashMap<>();   // id → 动作，队列刷新不再回扫全表
    private boolean virtualize = false;
    private final BlueprintOverview overview;
    private float overviewFloor = BlueprintCamera.MIN_OVERVIEW_SCALE;
    // 虚拟化按需物化队列：元素就是 Action，入队/出队与判重都是 O(1)
    private final java.util.ArrayDeque<Action> materializeQueue = new java.util.ArrayDeque<>();
    private final Set<String> queuedIds = new HashSet<>();
    private boolean materializeScheduled = false;
    private boolean yieldMaterializeFrame;
    private boolean deferredMaterialize;
    private long materializeFrameStart;
    private long frameIntervalNs = 16_666_667L;
    // 同一帧只选一类工作，优先屏内骨架、屏内控件，最后才预取屏外卡片。
    private static final long WIDGET_BUDGET_NS = 3_000_000L;
    private final Set<ActionCard> widgetQueue = new LinkedHashSet<>();
    private final java.util.ArrayDeque<Action> prefetchQueue = new java.util.ArrayDeque<>();
    private final Set<String> warmWidgetIds = new HashSet<>();
    private record Nearby(Action action, float distance) {}
    // 物化窗口（内容坐标）：视口没变就不重算
    private final RectF windowAreaContent = new RectF();
    private final RectF viewportTmp = new RectF();           // 视口（内容坐标），供加载排序复用
    private final Set<String> windowKeepIds = new HashSet<>();   // 窗口内动作 id，复用避免每次 new
    private final List<Action> windowVisibleActions = new ArrayList<>();
    private final RectF windowTmpRect = new RectF();        // 动作矩形临时量（窗口判定/缺口检查复用）
    private boolean shadowRestoreScheduled = false;         // 阴影恢复已排到下一帧
    private final RectF lastRefreshVp = new RectF();        // 上次刷新窗口时的视口，用于去重
    private boolean panUpdateScheduled = false;             // 平移/缩放/边缘滚动的卡片更新合并到下一帧
    // 停手短暂稳定后才挂载/回收卡片，连续平移时保留旧 View 和轻量预览。
    private static final long PAN_SETTLE_MS = 180L;
    private static final long ZOOM_SETTLE_MS = 80L;
    private boolean panSettling;
    private final Runnable settlePan = this::settlePanWindow;
    private final List<Action> previewCandidates = new ArrayList<>();
    private final Set<String> previewCandidateIds = new HashSet<>();
    private final RectF previewCoverage = new RectF();
    private final RectF previewViewport = new RectF();
    private final RectF previewBounds = new RectF();
    private final List<BlueprintOverview.Card> visiblePreviews = new ArrayList<>();
    private final Paint previewInk = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean previewDuringPan;
    private float previewScale;
    // 相机临时态：手势/动画期间只改 offset、不搬子 View（dispatchDraw 整体 translate），一次临时态一对
    // begin/commit；期间卡片坐标就是提交时的基准，谁也不能再 updateCardsPos，否则平移量会被叠两次
    private boolean cameraTransient = false;
    private boolean panCoverageReady;

    // 同一次临时平移中所有子层共用一个变换，只有内容、尺寸、倍率或层级变化需要重算遮挡。
    void invalidateLayerCoverage() {
        panCoverageReady = false;
    }

    private float cameraBaseOffsetX, cameraBaseOffsetY;     // 临时态起点，画布平移量 = 当前偏移 - 基线
    // 只给单指拖动画布续速。双指缩放、拖卡和连线的速度不能带入惯性。
    private final OverScroller panScroller;
    private final Runnable flingTick = this::advanceFling;
    private VelocityTracker panVelocity;
    private float flingStartX, flingStartY;
    private ValueAnimator offsetAnimator;                   // 当前平移动画，用于打断上一次
    // 连线场景：内容坐标 + 场景索引 + 同色合并；只在成员变化时重建（见 LinkScene）
    private final LinkScene linkScene = new LinkScene();
    private final BlueprintRenderer renderer = new BlueprintRenderer();
    private final BlueprintHitTester hitTester = new BlueprintHitTester();
    private final BlueprintEditorOverlay editors = new BlueprintEditorOverlay(this);
    private final Map<String, BlueprintRenderer.Layer> layers = new java.util.LinkedHashMap<>();
    // 一个画布只监听一次分支变化，回主线程后仅重录对应的绘制节点。
    private final Set<String> layerIds = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final top.bogey.touch_tool.utils.thread.BranchMonitor.Listener runningListener = (id, count) -> {
        if (layerIds.contains(id)) post(() -> {
            var layer = layers.get(id);
            if (layer != null) layer.invalidate();
        });
    };
    // 绘制阶段复用的内容坐标视口，避免每帧 new RectF
    private final RectF linkViewport = new RectF();
    private final PointF linkStartTmp = new PointF();
    private final PointF linkEndTmp = new PointF();
    // 框选/选中虚框：区域与 PathEffect 都复用，只在缩放变化时按新网格重建
    private final RectF selectLinkArea = new RectF();
    private DashPathEffect selectDashEffect;
    private CornerPathEffect selectCornerEffect;
    private ComposePathEffect selectPathEffect;
    private float selectEffectGridSize = -1f;
    // 绘制路径里用到的颜色只解析一次：主题/动态色变化随 View 重建
    private final int colorCanvasForeground;
    private final int colorSelection;
    // 导出截图时不做连线裁剪，视口给一个足够大的范围
    private static final float CAPTURE_VIEWPORT = 1_000_000f;
    private boolean capturing = false;
    private final RectF hotCardArea = new RectF();          // 平移路径复用，避免每卡每帧 new RectF
    private final RectF hotWindowArea = new RectF();
    private final RectF hitCardArea = new RectF();          // 点选命中的卡片区域，别和 hotCardArea 抢
    // 连线圆角半径用内容单位（= 网格），缩放只改画布矩阵，因此建一次就够
    private CornerPathEffect linkCornerEffect;
    // 拖拽临时线画在屏幕坐标里，圆角要用缩放后的半径，随缩放重建
    private CornerPathEffect dragCornerEffect;
    private float dragCornerGridSize = -1f;

    // 网格批绘制缓冲：细线/粗线/中心线各一组 float[]，一次 drawLines 画完，避免每帧逐线 drawLine
    private float[] gridThinLines = new float[0];
    private float[] gridBigLines = new float[0];
    private float[] gridCenterLines = new float[0];

    // 拖动中的边缘自动滚动：指针停在边缘带里时按帧推画布，替代「每个 MOVE 事件固定 20px」的事件级滚动
    private final Runnable edgeScrollRunnable = this::edgeScrollTick;
    private boolean edgeScrollScheduled = false;
    private float touchX, touchY;                           // 最近一次触摸位置（屏幕坐标，边缘滚动按它算速度）

    // 按下态高亮：按下瞬间记下命中的卡片/针脚热区，抬起或开始拖动时清除
    private ActionCard pressedCard;
    private PinView pressedPin;
    private final RectF pressedCardArea = new RectF();
    private final RectF pressedPinArea = new RectF();
    private final Paint pressedCardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pressedPinPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    // 选中卡片连线的加亮滤镜：每帧 new 一次是白分支分配
    private final LightingColorFilter selectedLinkFilter;

    private boolean editable = true;

    // 撤销/重做：会话级历史由 BlueprintView 持有并注入，切任务时清空
    private BlueprintUndoManager undoManager;

    // 卡片拖动起点：进入 TOUCH_DRAG_CARD 时记录，抬手指时对比
    private Map<String, Point> dragStartPositions;
    // 长按挪线只预览，落到有效目标后才改模型。缓存面板拖出的线已经断开，不再清源针脚。
    private Pin movingLinkPin;

    private boolean loaded = false;

    // 加载耗时打点：setTask 记录起点，onAllLoaded 记录终点（压测用）
    private long loadStartNanos = 0;
    private boolean windowFillLogged = false;

    // 单卡物化工厂（Constructor 缓存），加载状态机只经它建卡
    private final CardFactory factory = new CardFactory();
    // 加载状态机：令牌/取消 + 帧预算 + 视口优先 + whenLoaded（唯一事实来源）
    private final CardLoader loader = new CardLoader(new CardLoader.Host() {
        @Override public Task getTask() { return task; }
        @Override public boolean attachLayer(Action action) { return CardLayoutView.this.attachLayer(action); }
        // 加载阶段建卡一律懒建值控件：先出卡片骨架，进入可见区再补 widget
        @Override public ActionCard createCard(Action action) { return obtainCard(action, true); }
        @Override public void attachCards(List<ActionCard> batch) { attachBatch(batch); }
        @Override public void onAllLoaded() {
            if (task == null) return;
            long ms = (System.nanoTime() - loadStartNanos) / 1_000_000;
            android.util.Log.d("BlueprintPerf", "load " + task.getTitle() + ": " + ms + " ms, cards=" + (cards.size() + layers.size()));
            // 校验推迟到首帧之后：它要对每张可见卡跑一遍动作校验并改写错误条
            postDelayed(CardLayoutView.this::checkCards, 300);
            invalidate();
            long firstFrameGeneration = loadStartNanos;
            // 让首卡先完成布局和绘制，再补齐剩余窗口；尺寸已就绪时也不能抢这一帧。
            postOnAnimation(() -> post(() -> {
                if (!detached && loadStartNanos == firstFrameGeneration) refreshMaterializedWindow();
            }));
        }
        @Override public RectF viewportInContent() {
            if (getWidth() <= 0 || getHeight() <= 0) return null;
            // 复用成员矩形：返回的只是给排序读取的临时值，调用方不得持有
            viewportTmp.set(-offsetX, -offsetY, getWidth() - offsetX, getHeight() - offsetY);
            return viewportTmp;
        }
        @Override public float scaleGridSize() { return getScaleGridSize(); }
        @Override public boolean isViewLaidOut() { return getWidth() > 0 && getHeight() > 0; }
        @Override public boolean isDetached() { return detached; }
        @Override public long frameIntervalNs() { return frameIntervalNs; }
        @Override public boolean fillAfterReady() { return !virtualize; }
        @Override public boolean isCardWorkPaused() { return isPanCardWorkPaused(); }
        @Override public boolean canMaterialize(String actionId) {
            return actionById.containsKey(actionId) && !cards.containsKey(actionId) && !layers.containsKey(actionId);
        }
    });
    private boolean detached = false;

    // checkCards/syncCards 的 debounce 标记：连续 save 只跑一次
    private boolean checkCardsPending = false;
    private boolean syncCardsPending = false;
    // 进入视口后补校验的卡片：按批合并，错误 Toast 只弹一次
    private final Set<ActionCard> checkPendingCards = new HashSet<>();
    private boolean checkPendingScheduled = false;

    public CardLayoutView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        linkScene.bindLayers(layers);

        setSaveEnabled(false);
        setSaveFromParentEnabled(false);

        longTouchHandler = new Handler(Looper.getMainLooper());
        doubleTouchHandler = new Handler(Looper.getMainLooper());

        panScroller = new OverScroller(context);
        gridSize = DisplayUtil.dp2px(context, GRID_DP_SIZE);
        overview = new BlueprintOverview(context, gridSize, this::postInvalidateOnAnimation);
        previewInk.setStyle(Paint.Style.STROKE);
        previewInk.setStrokeWidth(gridSize * 0.25f);

        colorCanvasForeground = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant);
        colorSelection = DisplayUtil.getAttrColor(context, androidx.appcompat.R.attr.colorPrimary);

        gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        gridPaint.setStrokeWidth(1);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setColor(colorCanvasForeground);
        gridPaint.setAlpha(BlueprintGrid.BASE_ALPHA);

        linkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        linkPaint.setStyle(Paint.Style.STROKE);
        linkPaint.setStrokeCap(Paint.Cap.ROUND);
        linkPaint.setStrokeJoin(Paint.Join.ROUND);

        // 按下态高亮：卡片一层淡色，针脚热区再深一点，抬手即消失
        pressedCardPaint.setStyle(Paint.Style.FILL);
        pressedCardPaint.setColor(DisplayUtil.getAttrColor(context, androidx.appcompat.R.attr.colorPrimary));
        pressedCardPaint.setAlpha(0x14);
        pressedPinPaint.setStyle(Paint.Style.FILL);
        pressedPinPaint.setColor(DisplayUtil.getAttrColor(context, androidx.appcompat.R.attr.colorPrimary));
        pressedPinPaint.setAlpha(0x40);

        selectedLinkFilter = new LightingColorFilter(getResources().getColor(R.color.SelectedPinMul, null), getResources().getColor(R.color.SelectedPinAdd, null));

        detector = new ScaleGestureDetector(context, new ScaleGestureDetector.OnScaleGestureListener() {
            private float previousFocusX;
            private float previousFocusY;

            @Override
            public boolean onScale(@NonNull ScaleGestureDetector detector) {
                float oldScale = scale;
                float newScale = BlueprintCamera.clampGestureScale(scale * detector.getScaleFactor(), overviewFloor);
                float focusX = detector.getFocusX(), focusY = detector.getFocusY();
                if (newScale == oldScale && focusX == previousFocusX && focusY == previousFocusY) return true;

                offsetX = BlueprintCamera.movingFocusOffset(offsetX, previousFocusX, focusX, oldScale, newScale);
                offsetY = BlueprintCamera.movingFocusOffset(offsetY, previousFocusY, focusY, oldScale, newScale);
                previousFocusX = focusX;
                previousFocusY = focusY;
                if (newScale != oldScale) setCameraScale(newScale);
                // 缩放必须当帧落到实处：连线/网格用新 scale、卡片还是旧坐标的话，
                // 一帧之内两套几何并存，画面就是闪的（拖到下一帧合并重排只适合边缘滚动）
                if (!usesOverviewRenderer()) updateCardsPos();
                invalidate();
                return true;
            }

            @Override
            public boolean onScaleBegin(@NonNull ScaleGestureDetector detector) {
                if (!scaleAllowedForStream) return false;
                // 缩放接管前必须收尾：临时态（背景拖拽/平移动画）若还留着，缩放会把平移量在卡片上叠两次
                settleTouchForScale();
                commitCameraTransient();
                previousFocusX = detector.getFocusX();
                previousFocusY = detector.getFocusY();
                touchState = TouchState.TOUCH_SCALE;
                if (virtualize) previewDuringPan = true;
                return true;
            }

            @Override
            public void onScaleEnd(@NonNull ScaleGestureDetector detector) {
                touchState = TouchState.TOUCH_NONE;
                if (virtualize) scheduleZoomWindow();
                else {
                    loader.reorderRemaining();
                    loader.resume();
                    updateCardsPos();
                    scheduleMaterializeFlush();
                }
            }
        }, longTouchHandler);
        // 单手快速缩放：框架的 quick scale（双击后按住上下拖）已能完成，
        // 不再另写一套 GestureDetector——它与 ScaleGestureDetector 抢事件反而容易互相打断
        detector.setQuickScaleEnabled(true);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        top.bogey.touch_tool.utils.thread.BranchMonitor.addListener(runningListener);
        detached = false;
        // 后台准备的空画布尚未进入页面，只有挂到窗口的实例才能接收任务和变量事件。
        TaskSaver.getInstance().addListener(this);
        VariableSaver.getInstance().addListener(this);
        LIVE_VIEWS.put(this, Boolean.TRUE);
        // 为测量、绘制和触摸分发保留预算，高刷设备按实际刷新率缩短时间片。
        if (getDisplay() != null) {
            float rate = getDisplay().getRefreshRate();
            if (rate >= 30 && rate <= 240) frameIntervalNs = (long) (1_000_000_000d / rate);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        top.bogey.touch_tool.utils.thread.BranchMonitor.removeListener(runningListener);
        detached = true;
        stopOffsetAnimation();
        recycleVelocity();
        cameraTransient = false;
        clearLinkGesture();
        cancelPanWindow();
        clearMaterializeQueue();
        cancelEdgeScroll();
        LIVE_VIEWS.remove(this);
        loader.cancel();                                    // 取消在途批次
        super.onDetachedFromWindow();
        TaskSaver.getInstance().removeListener(this);
        VariableSaver.getInstance().removeListener(this);
    }

    // 视图销毁时主动断开所有卡片引用：卡片注册在 Action 上，这棵树一旦被别的对象（Fragment 字段、
    // 导航缓存、静态监听）留住，一窗卡片（数百个 View）会整批存活，切几次大任务就能把 512MB 堆吃满
    public void releaseAllCards() {
        editors.clear();
        cancelPanWindow();
        overview.clear();
        loader.cancel();
        stopOffsetAnimation();                              // 先摘监听再取消，别在销毁路径上补画卡片
        cancelEdgeScroll();
        cameraTransient = false;
        capturing = false;
        pressedCard = null;
        pressedPin = null;
        for (ActionCard card : cards.values()) {
            if (card == null) continue;
            removeView(card);
        }
        cards.clear();
        sceneCache.clear();
        clearCardPool();
        // 页面退出后宿主仍可能被导航、绘制回调短暂持有，断开整棵任务的入口。
        clearSceneReferences();
        task = null;
        virtualize = false;
        previewDuringPan = false;
        allActions.clear();
        actionById.clear();
        clearLinkGesture();
        cardIndex = null;
        offscreenLinks = null;
        childRanks.clear();
        ActionCard.clearMeasureCache();
        clearMaterializeQueue();
        linkScene.clear();
        pendingReposition.clear();
        checkPendingCards.clear();
        selectedCards.clear();
    }

    // 存活实例登记：系统内存紧张时由 MainApplication 统一回调，释放离屏卡片
    private static final java.util.Map<CardLayoutView, Boolean> LIVE_VIEWS =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public static void trimAll() {
        for (CardLayoutView view : new ArrayList<>(LIVE_VIEWS.keySet())) {
            if (view != null) view.releaseOffscreenCards();
        }
    }

    // 释放视口外卡片（虚拟化会按需重建），并清掉会话缓存与连线缓存；执行大任务前也会调用来腾堆
    public void releaseOffscreenCards() {
        cardIndex = null;
        offscreenLinks = null;
        if (!capturing) linkScene.releaseIndex();
        overview.clearPreviews();
        clearCardPool();
        prefetchQueue.clear();
        warmWidgetIds.clear();
        sceneCache.clear();
        // 替换已引用纹理的硬件显示列表，再丢弃图像缓存，避免仅清除 Java 引用。
        for (var layer : layers.values()) {
            if (layer.stamp.texture().matches(layer.getScaleX())) layer.invalidate();
        }
        // 小蓝图只全量加载一次，回收已挂载的卡片后没有窗口队列把它补回来。
        renderer.clear();
        if (!virtualize || capturing) return;
        for (var layer : new ArrayList<>(layers.values())) {
            float x = layer.getX(), y = layer.getY();
            if (x >= getWidth() || x + layer.getWidth() * scale <= 0
                    || y >= getHeight() || y + layer.getHeight() * scale <= 0) {
                removeLayer(layer.action.getId());
                lastRefreshVp.setEmpty();
            }
        }
        if (cards.isEmpty()) return;
        List<String> removes = new ArrayList<>();
        for (Map.Entry<String, ActionCard> entry : cards.entrySet()) {
            ActionCard card = entry.getValue();
            if (card != null && !selectedCards.contains(card) && !cardIntersectsViewport(card)) {
                removes.add(entry.getKey());
            }
        }
        for (String id : removes) {
            ActionCard card = cards.remove(id);
            if (card != null) removeView(card);
        }
        if (!removes.isEmpty()) {
            lastRefreshVp.setEmpty();

            android.util.Log.d("BlueprintPerf", "trim offscreen removed=" + removes.size() + " left=" + cards.size());
        }
    }

    public float getScaleValue() {
        return scale;
    }

    // 以视图中心为锚点缩放，供缩放条调用
    public void setScaleValue(float value) {
        float newScale = BlueprintCamera.clampScale(value);
        if (newScale == scale) return;
        // 缩放条是相机的另一个写者：先把在途的平移/动画收尾，否则平移量会被叠加两次
        stopOffsetAnimation();
        commitCameraTransient();
        offsetX = BlueprintCamera.anchoredOffset(offsetX, getWidth() / 2f, scale, newScale);
        offsetY = BlueprintCamera.anchoredOffset(offsetY, getHeight() / 2f, scale, newScale);
        setCameraScale(newScale);
        scheduleZoomWindow();
        // 与手势缩放一致：缩放条改完当帧就落到卡片上，否则连线和卡片会差一帧
        updateCardsPos();
        invalidate();
    }

    private boolean isOverview() {
        return scale < BlueprintCamera.MIN_SCALE;
    }

    private boolean usesOverviewRenderer() {
        return virtualize && isOverview();
    }

    // 跨过编辑倍率时，重新读取卡片内容；在总览内平移和缩放不重建场景。
    private void setCameraScale(float value) {
        boolean wasOverview = isOverview();
        scale = value;
        if (scale < compactThreshold()) widgetQueue.clear();
        if (wasOverview != isOverview()) {
            lastRefreshVp.setEmpty();
            if (isOverview()) {
                cleanSelectedCards();
                clearCachePins();
            } else {
                overview.clear();
            }
        }
        if (scaleChangedListener != null) scaleChangedListener.onScaleChanged(scale);
    }

    // 将有效卡片居中放进工具栏之间的画布。非常大的任务可以缩到手势默认下限以下。
    public void fitBlueprint() {
        if (task == null || getWidth() <= 0 || getHeight() <= 0) return;
        if (!isOverview()) overview.invalidate();
        RectF area = overview.bounds(task, allActions);
        if (area.isEmpty()) return;
        stopOffsetAnimation();
        commitCameraTransient();
        float margin = DisplayUtil.dp2px(getContext(), 24);
        float top = DisplayUtil.dp2px(getContext(), 80);
        float bottom = getHeight() - DisplayUtil.dp2px(getContext(), 88);
        float fit = Math.min(0.75f,
                Math.min((getWidth() - 2 * margin) / area.width(), (bottom - top) / area.height()));
        if (!Float.isFinite(fit) || fit <= 0f) return;
        overviewFloor = Math.min(overviewFloor, fit);
        offsetX = getWidth() * 0.5f - area.centerX() * fit;
        offsetY = (top + bottom) * 0.5f - area.centerY() * fit;
        setCameraScale(fit);
        if (usesOverviewRenderer()) {
            releaseOverviewCards();
        } else {
            overview.clear();
            updateCardsPos();
        }
        scheduleZoomWindow();
        invalidate();
    }

    public void setOnScaleChangedListener(OnScaleChangedListener listener) {
        scaleChangedListener = listener;
        if (listener != null) listener.onScaleChanged(scale);
    }

    // 跳到指定方向上最远的卡片：0 左、1 上、2 右、3 下
    // 按屏幕比例平移画布
    public void panBy(float dx, float dy) {
        animateOffsetTo(offsetX + dx, offsetY + dy);
    }
    // 平移到某个方向的边界（不改变选中）
    public void panToEdge(int direction) {
        float halfWidth = getWidth() / 2f;
        float halfHeight = getHeight() / 2f;
        float dx = direction == 0 ? halfWidth : direction == 2 ? -halfWidth : 0;
        float dy = direction == 1 ? halfHeight : direction == 3 ? -halfHeight : 0;
        panBy(dx, dy);
    }
    public void jumpToEdge(int direction) {
        jumpToEdge(direction, false);
    }

    // forceSelect=true 时无论当前有无选中，都把目标卡片设为唯一选中（方向盘切换卡片用）
    public void jumpToEdge(int direction, boolean forceSelect) {
        Action edge = null;
        int edgeValue = 0;
        for (Action action : allActions) {
            Point pos = action.getPos();
            if (pos == null) continue;
            int value = (direction == 0 || direction == 2) ? pos.x : pos.y;
            if (edge == null || ((direction == 0 || direction == 1) ? value < edgeValue : value > edgeValue)) {
                edge = action;
                edgeValue = value;
            }
        }
        if (edge == null) return;
        ActionCard target = ensureFocusCard(edge.getId());
        if (target == null) return;

        Point pos = target.getAction().getPos();
        float grid = getScaleGridSize();
        if (direction == 0 || direction == 2) {
            animateOffsetTo(-pos.x * grid + (getWidth() - target.getWidth() * scale) / 2f, offsetY);
        } else {
            animateOffsetTo(offsetX, -pos.y * grid + (getHeight() - target.getHeight() * scale) / 3f);
        }

        if (forceSelect || selectedCards.isEmpty()) {
            cleanSelectedCards();
            addSelectedCard(target);
        }
        target.bringToFront();
    }

    private void animateOffsetTo(float toX, float toY) {
        animateOffsetTo(toX, toY, null);
    }

    private void animateOffsetTo(float toX, float toY, Runnable endAction) {
        // 连续点击方向盘会叠加多个动画：先停掉上一个，避免偏移互相打架、收尾重复执行
        stopOffsetAnimation();
        // 上一段手势若还没收尾，先落到卡片上，动画的基线才不会串味
        commitCameraTransient();

        float fromX = offsetX;
        float fromY = offsetY;

        // 动画期间同样只平移画布，不动子 View；结束后一次性把偏移落到卡片上
        beginCameraTransient();

        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        offsetAnimator = animator;
        animator.addUpdateListener(a -> {
            float fraction = (float) a.getAnimatedValue();
            offsetX = fromX + (toX - fromX) * fraction;
            offsetY = fromY + (toY - fromY) * fraction;
            invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (animation != offsetAnimator) return;   // 已被新动画替换
                offsetAnimator = null;
                commitCameraTransient();                   // 把最终偏移一次性写进卡片并重建缓存
                if (endAction != null) endAction.run();
            }
        });
        animator.start();
    }

    // ===== 卡片组暂存 =====

    public void initSavedGroupViews(View panel, ViewGroup listBox) {
        savedGroupPanel = panel;
        savedGroupListBox = listBox;
        refreshSavedGroupViews();
    }

    // 选中工具栏首次出现时才绑定其中的暂存入口。
    public void bindSavedGroupSelectionButton(View button) {
        savedGroupButton = button;
        button.setOnClickListener(v -> onSavedGroupButtonClick());
        // 长按清空全部暂存组，先确认，避免误触把整组配置清掉
        button.setOnLongClickListener(v -> {
            confirmClearSavedGroups();
            return true;
        });
        refreshSavedGroupViews();
    }

    // 清空全部暂存组：先弹确认框
    private void confirmClearSavedGroups() {
        if (savedCardGroups.isEmpty()) return;
        if (isSavedGroupAddMode()) return;
        new MaterialAlertDialogBuilder(getContext())
                .setTitle(R.string.blueprint_saved_group_clear)
                .setMessage(R.string.blueprint_saved_group_clear_confirm)
                .setPositiveButton(R.string.remove_task, (dialog, which) -> {
                    savedCardGroups.clear();
                    highlightedGroup = -1;
                    savedGroupPanelOpen = false;
                    clearSavedGroupHighlight();
                    saveSavedGroups();
                    refreshSavedGroupViews();
                    Toast.makeText(getContext(), R.string.blueprint_saved_group_cleared, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // 顶栏常驻入口：只要存在暂存组就显示，没有选中卡片时也能打开面板
    // 暂存组数量角标：画进按钮图标右上角，不占宽度也不会被裁切
    public void addSavedGroupBadge(android.view.View anchor) {
        if (anchor == null) return;
        savedGroupBadges.put(anchor, null);
        refreshSavedGroupViews();
    }

    private void updateSavedGroupBadges(boolean empty) {
        for (java.util.Map.Entry<android.view.View, com.google.android.material.badge.BadgeDrawable> entry : savedGroupBadges.entrySet()) {
            android.view.View anchor = entry.getKey();
            if (!(anchor instanceof com.google.android.material.button.MaterialButton button)) continue;
            button.setContentDescription(getResources().getString(R.string.control_saved_count, savedCardGroups.size()));
            if (!(button.getIcon() instanceof BadgeIconDrawable)) {
                android.graphics.drawable.Drawable icon = button.getIcon();
                if (icon == null) continue;
                // 与工具栏其它图标同色：直接设 iconTint，绘制时按动态主色着色
                button.setIconTint(android.content.res.ColorStateList.valueOf(
                        DisplayUtil.getAttrColor(button.getContext(), androidx.appcompat.R.attr.colorPrimary)));
                BadgeIconDrawable badgeIcon = new BadgeIconDrawable(button.getContext(), icon);
                badgeIcon.setCount(empty ? 0 : savedCardGroups.size());
                button.setIcon(badgeIcon);
            } else {
                ((BadgeIconDrawable) button.getIcon()).setCount(empty ? 0 : savedCardGroups.size());
            }
        }
    }
    // 画布按下回调：用于收起其它浮动面板（如复制组面板）
    public void setOnCanvasTouchListener(Runnable listener) {
        onCanvasTouchListener = listener;
    }

    public void setSavedGroupBarButton(View button) {
        savedGroupBarButton = button;
        button.setOnClickListener(v -> {
            if (savedCardGroups.isEmpty()) return;
            savedGroupPanelOpen = !savedGroupPanelOpen;
            refreshSavedGroupViews();
        });
        // 与选中工具栏里的暂存按钮一致：长按可清空
        button.setOnLongClickListener(v -> {
            confirmClearSavedGroups();
            return true;
        });
        refreshSavedGroupViews();
    }

    private Set<String> currentSelectionIds() {
        Set<String> ids = new HashSet<>();
        for (ActionCard card : selectedCards) {
            if (card != null && card.getAction() != null) ids.add(card.getAction().getId());
        }
        return ids;
    }

    private boolean isSavedGroupAddMode() {
        Set<String> ids = currentSelectionIds();
        if (ids.isEmpty()) return false;
        for (SavedCardGroup group : savedCardGroups) {
            if (group.getIds().containsAll(ids)) return false;
        }
        return true;
    }

    private void onSavedGroupButtonClick() {
        if (isSavedGroupAddMode()) {
            Set<String> ids = currentSelectionIds();
            savedCardGroups.add(new SavedCardGroup(buildDefaultGroupName(ids), ids));
            highlightedGroup = savedCardGroups.size() - 1;
            savedGroupPanelOpen = true;
            saveSavedGroups();
        } else {
            savedGroupPanelOpen = !savedGroupPanelOpen;
        }
        refreshSavedGroupViews();
    }

    // 新建组默认用卡片备注命名；都没有备注时用卡片名
    private String buildDefaultGroupName(Set<String> ids) {
        List<ActionCard> groupCards = new ArrayList<>();
        for (String id : ids) {
            ActionCard card = cards.get(id);
            if (card != null) groupCards.add(card);
        }
        // 按位置排序，保证「第一张」每次都是同一张
        groupCards.sort((o1, o2) -> {
            Point p1 = o1.getAction().getPos();
            Point p2 = o2.getAction().getPos();
            int byY = Integer.compare(p1.y, p2.y);
            return byY != 0 ? byY : Integer.compare(p1.x, p2.x);
        });

        for (ActionCard card : groupCards) {
            String description = card.getAction().getDescription();
            if (description != null && !description.trim().isEmpty()) return trimGroupName(description);
        }
        if (!groupCards.isEmpty()) return trimGroupName(groupCards.get(0).getAction().getTitle());
        return "";
    }

    private String trimGroupName(String name) {
        if (name == null) return "";
        String result = name.trim().replace('\n', ' ');
        return result.length() > 16 ? result.substring(0, 16) + "…" : result;
    }

    // 组内容变化后写回本地，切换任务或重启后仍能恢复
    private void saveSavedGroups() {
        if (task == null) return;
        SavedGroupSaver.getInstance().saveGroups(task.getId(), savedCardGroups);
    }

    private List<ActionCard> resolveSavedGroup(int index) {
        List<ActionCard> result = new ArrayList<>();
        if (index >= 0 && index < savedCardGroups.size()) {
            for (String id : savedCardGroups.get(index).getIds()) {
                ActionCard card = ensureFocusCard(id);
                if (card != null) result.add(card);
            }
        }
        return result;
    }

    private void clearSavedGroupHighlight() {
        for (ActionCard card : savedGroupHighlightCards) {
            if (card != null) {
                card.setSavedGroupHighlight(false);
                if (selectedCards.contains(card)) card.setSelected(true);
            }
        }
        savedGroupHighlightCards.clear();
    }

    private void applySavedGroupHighlight(List<ActionCard> groupCards) {
        clearSavedGroupHighlight();
        if (groupCards.isEmpty()) return;
        for (ActionCard card : groupCards) {
            if (card != null && card.getAction() != null && cards.get(card.getAction().getId()) == card) {
                card.setSavedGroupHighlight(true);
                savedGroupHighlightCards.add(card);
            }
        }
    }

    public boolean focusSavedGroup(int index) {
        List<ActionCard> groupCards = resolveSavedGroup(index);
        if (groupCards.isEmpty()) return false;
        highlightedGroup = index;
        // 跳转的同时把组内卡片选中，方便接着拖动或复制
        cleanSelectedCards();
        for (ActionCard card : groupCards) addSelectedCard(card);
        RectF area = calculateCardsArea(groupCards);
        animateOffsetTo(getWidth() / 2f - area.centerX(), getHeight() / 2f - area.centerY(),
                () -> applySavedGroupHighlight(groupCards));
        invalidate();
        refreshSavedGroupViews();
        return true;
    }

    public void moveSavedGroupToViewCenter(int index) {
        List<ActionCard> groupCards = resolveSavedGroup(index);
        if (groupCards.isEmpty()) return;
        highlightedGroup = index;
        if (!moveCardsToViewCenter(groupCards)) {
            Toast.makeText(getContext(), R.string.blueprint_move_selected_here_noop, Toast.LENGTH_SHORT).show();
        }
        applySavedGroupHighlight(groupCards);
        refreshSavedGroupViews();
    }

    public void removeSavedGroup(int index) {
        if (index < 0 || index >= savedCardGroups.size()) return;
        savedCardGroups.remove(index);
        if (savedCardGroups.isEmpty()) {
            highlightedGroup = -1;
            savedGroupPanelOpen = false;
            clearSavedGroupHighlight();
        } else if (highlightedGroup == index) {
            highlightedGroup = -1;
            clearSavedGroupHighlight();
        } else if (highlightedGroup > index) {
            highlightedGroup--;
            applySavedGroupHighlight(resolveSavedGroup(highlightedGroup));
        }
        saveSavedGroups();
        refreshSavedGroupViews();
    }

    private void refreshSavedGroupViews() {
        if (savedGroupPanel == null || savedGroupListBox == null) return;

        boolean addMode = isSavedGroupAddMode();
        boolean empty = savedCardGroups.isEmpty();
        // 按钮本身挂在底部工具栏里，只切换它自己的可见性，不能动整个按钮组
        if (savedGroupButton != null) savedGroupButton.setVisibility(!empty || addMode ? View.VISIBLE : View.GONE);
        updateSavedGroupBadges(empty);
        if (savedGroupBarButton != null) savedGroupBarButton.setVisibility(empty ? View.GONE : View.VISIBLE);

        if (savedGroupButton instanceof MaterialButton button) {
            button.setIconResource(addMode ? R.drawable.icon_radio_button_unchecked : R.drawable.icon_radio_button_checked);
        }

        boolean open = savedGroupPanelOpen && !empty;
        setSavedGroupPanelOpen(open);
        if (!open) return;

        int rowHeight = getResources().getDimensionPixelSize(R.dimen.blueprint_group_row);
        int padding = getResources().getDimensionPixelSize(R.dimen.blueprint_group_padding);
        ViewGroup.LayoutParams params = savedGroupPanel.getLayoutParams();
        if (params != null) {
            params.height = rowHeight * Math.min(4, savedCardGroups.size()) + 2 * padding;
            savedGroupPanel.requestLayout();
        }

        savedGroupListBox.removeAllViews();
        for (int i = 0; i < savedCardGroups.size(); i++) {
            final int index = i;
            var row = ItemBlueprintGroupBinding.inflate(LayoutInflater.from(getContext()), savedGroupListBox, true);
            SavedCardGroup group = savedCardGroups.get(i);
            String name = group.getName();
            if (name.isEmpty()) name = getContext().getString(R.string.blueprint_saved_group_default, i + 1);
            row.label.setText(name + " · " + group.getIds().size());
            row.label.setSelected(i == highlightedGroup);
            row.label.setOnClickListener(v -> focusSavedGroup(index));
            // 长按编号给这一组改名
            row.label.setOnLongClickListener(v -> {
                AppUtil.showEditDialog(getContext(), R.string.blueprint_saved_group_name, group.getName(), newName -> {
                    group.setName(newName == null ? "" : newName);
                    saveSavedGroups();
                    refreshSavedGroupViews();
                });
                return true;
            });
            row.delete.setOnClickListener(v -> removeSavedGroup(index));
            row.move.setOnClickListener(v -> moveSavedGroupToViewCenter(index));
        }
    }

    // 面板带动画展开/收起，避免硬切造成的突兀感
    private void setSavedGroupPanelOpen(boolean open) {
        if (savedGroupPanel == null) return;
        float shift = DisplayUtil.dp2px(getContext(), 8);
        savedGroupPanel.animate().cancel();
        if (open) {
            if (savedGroupPanel.getVisibility() != View.VISIBLE) {
                savedGroupPanel.setVisibility(View.VISIBLE);
                savedGroupPanel.setAlpha(0f);
                savedGroupPanel.setTranslationY(shift);
            }
            savedGroupPanel.animate().alpha(1f).translationY(0f).setDuration(160).start();
        } else if (savedGroupPanel.getVisibility() == View.VISIBLE) {
            savedGroupPanel.animate().alpha(0f).translationY(shift).setDuration(140)
                    .withEndAction(() -> savedGroupPanel.setVisibility(View.GONE)).start();
        }
    }

    // 卡片被删除时，把它的 id 从所有暂存组里剔除，空了就整组移除
    private boolean pruneSavedGroupsOnCardRemoved(ActionCard card) {
        if (card == null || card.getAction() == null) return false;
        return pruneSavedGroupsOnCardRemoved(card.getAction().getId());
    }

    private boolean pruneSavedGroupsOnCardRemoved(String id) {
        if (id == null || savedCardGroups.isEmpty()) return false;

        boolean changed = false;
        boolean clearHighlight = false;
        int shift = 0;
        for (int i = savedCardGroups.size() - 1; i >= 0; i--) {
            Set<String> group = savedCardGroups.get(i).getIds();
            if (!group.remove(id)) continue;
            if (group.isEmpty()) {
                savedCardGroups.remove(i);
                if (i == highlightedGroup) {
                    changed = true;
                    clearHighlight = true;
                } else {
                    if (i < highlightedGroup) shift++;
                    changed = true;
                }
            } else {
                changed = true;
            }
        }
        if (!changed) return false;

        if (clearHighlight) {
            highlightedGroup = -1;
            clearSavedGroupHighlight();
        } else {
            highlightedGroup -= shift;
        }
        saveSavedGroups();
        refreshSavedGroupViews();
        return true;
    }

    // 把一批动作副本粘贴到视图中心（复制卡片用，参考暂存组的居中逻辑）
    public void pasteActionsAtViewCenter(List<Action> actions) {
        if (actions == null || actions.isEmpty()) return;
        cleanSelectedCards();

        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (Action action : actions) {
            Point pos = action.getPos();
            if (pos == null) continue;
            minX = Math.min(minX, pos.x);
            maxX = Math.max(maxX, pos.x);
            minY = Math.min(minY, pos.y);
            maxY = Math.max(maxY, pos.y);
        }
        if (minX == Integer.MAX_VALUE) return;

        float grid = getScaleGridSize();
        if (grid <= 0 || getWidth() <= 0 || getHeight() <= 0) return;
        float areaCx = (minX + maxX) / 2f;
        float areaCy = (minY + maxY) / 2f;
        int dx = Math.round((getWidth() / 2f - offsetX) / grid - areaCx);
        int dy = Math.round((getHeight() / 2f - offsetY) / grid - areaCy);

        for (Action action : actions) {
            Point pos = action.getPos();
            if (pos != null) pos.offset(dx, dy);
        }
        addSelectedCopies(actions);
    }

    // 点按复制和粘贴一组卡片都只记录一次。同步动作可能替换实例，历史只保存实际加入的对象。
    void addSelectedCopies(List<Action> copies) {
        if (copies == null || copies.isEmpty() || task == null) return;
        if (isOverview()) setScaleValue(.65f);
        cleanSelectedCards();
        List<Action> added = new ArrayList<>();
        batchSelecting = true;
        try {
            for (Action copy : copies) {
                ActionCard card = addCardInternal(copy);
                if (card == null) continue;
                added.add(card.getAction());
                addSelectedCard(card);
            }
        } finally {
            batchSelecting = false;
            refreshEditView();
            if (!added.isEmpty() && undoManager != null) undoManager.record(new AddCardsCommand(this, task, added));
        }
    }

    private boolean moveCardsToViewCenter(Collection<ActionCard> collection) {
        if (collection.isEmpty()) return false;
        List<ActionCard> movable = new ArrayList<>();
        for (ActionCard card : new HashSet<>(collection)) {
            if (card == null || card.getAction() == null) continue;
            if (card.getAction().isLocked()) continue;
            if (cards.get(card.getAction().getId()) != card) continue;
            movable.add(card);
        }
        if (movable.isEmpty()) return false;

        float grid = getScaleGridSize();
        if (grid <= 0 || getWidth() <= 0 || getHeight() <= 0) return false;

        RectF area = calculateCardsArea(movable);
        int dx = Math.round((getWidth() / 2f - offsetX - area.centerX()) / grid);
        int dy = Math.round((getHeight() / 2f - offsetY - area.centerY()) / grid);
        if (dx == 0 && dy == 0) return false;

        for (ActionCard card : movable) {
            Point pos = card.getAction().getPos();
            if (pos == null) continue;
            pos.x += dx;
            pos.y += dy;
            updateCardPos(card);
        }
        return true;
    }

    // ===== 连线跳转 / 跳回 =====

    public void setJumpBackButton(View button) {
        jumpBackButton = button;
        updateJumpBackButton();
    }

    // 搜索期间隐藏跳回按钮，把 saveBox 的宽度让给搜索框
    public void setSearchActive(boolean active) {
        searchActive = active;
        updateJumpBackButton();
    }

    private void updateJumpBackButton() {
        if (jumpBackButton == null) return;
        boolean visible = !searchActive && focusLinkPin != null;
        jumpBackButton.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    // 点击针脚：有多条连线时先选一条，再跳到对面那张卡片
    private void focusPinLink(PinView pinView) {
        if (pinView == null) return;
        Map<String, String> links = pinView.getPin().getLinks();
        if (links.isEmpty()) return;
        if (links.size() > 1) {
            showBranchSelector(pinView);
            return;
        }
        Map.Entry<String, String> entry = links.entrySet().iterator().next();
        PinView opposite = findPinView(entry.getValue(), entry.getKey());
        if (opposite != null) showFocusLink(pinView, opposite);
    }

    private PinView findPinView(String ownerId, String pinId) {
        ActionCard card = cards.get(ownerId);
        if (card == null && layers.containsKey(ownerId)) card = editLayer(layers.get(ownerId));
        if (card == null && virtualize && !capturing && task != null && !usesOverviewRenderer()) {
            Action action = actionById.get(ownerId);
            if (action != null && action.getPos() != null && action.getPinById(pinId) != null) {
                removeQueuedAction(ownerId);
                card = obtainCard(action, false);
                attachBatch(List.of(card));
                card.ensureWidgets();
                card.measure(0, 0);
                card.layout(0, 0, card.getMeasuredWidth(), card.getMeasuredHeight());
                placeCardAtBase(card);
            }
        }
        return card == null ? null : card.getPinView(pinId);
    }

    // 点按自绘画布上的连线时复用针脚定位与跳回，拖动和平移仍走原手势状态机。
    private boolean focusCanvasLink(float x, float y) {
        if (!BlueprintEditorOverlay.CANVAS_INTERACTION || !editable || layers.isEmpty() || showPanPreviews()) return false;
        ensureLinkScene();
        var edge = hitTester.link(linkScene, x, y, scale, gridSize,
                DisplayUtil.dp2px(getContext(), 5), linkCornerEffect, selectedCards);
        if (edge == null) return false;
        PinView from = findPinView(edge.from().getOwnerId(), edge.from().getId());
        PinView to = findPinView(edge.to().getOwnerId(), edge.to().getId());
        if (from == null || to == null) return false;
        showFocusLink(from, to);
        return true;
    }

    private void showBranchSelector(PinView pinView) {
        List<Map.Entry<String, String>> entries = new ArrayList<>(pinView.getPin().getLinks().entrySet());
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) labels.add(buildLinkLabel(i, entries.get(i)));

        new MaterialAlertDialogBuilder(getContext())
                .setTitle(R.string.blueprint_focus_link_title)
                .setNegativeButton(R.string.cancel, null)
                .setAdapter(new ArrayAdapter<>(getContext(), R.layout.widget_textview_item, labels), (dialog, which) -> {
                    Map.Entry<String, String> entry = entries.get(which);
                    PinView opposite = findPinView(entry.getValue(), entry.getKey());
                    if (opposite != null) showFocusLink(pinView, opposite);
                })
                .show();
    }

    private String buildLinkLabel(int index, Map.Entry<String, String> entry) {
        Action action = task == null ? null : task.getAction(entry.getValue());
        if (action == null) return (index + 1) + ". " + entry.getKey();
        Pin pin = action.getPinById(entry.getKey());
        return (index + 1) + ". " + action.getTitle() + " · " + (pin == null ? "" : pin.getTitle());
    }

    private void showFocusLink(PinView pin, PinView opposite) {
        if (pin == null || opposite == null) return;
        if (!hasSavedOffset) {
            savedOffsetX = offsetX;
            savedOffsetY = offsetY;
            hasSavedOffset = true;
        }
        focusLinkPin = pin;
        focusLinkOpposite = opposite;
        updateJumpBackButton();
        focusLinkedCard(opposite);
    }

    private void focusLinkedCard(PinView opposite) {
        ActionCard card = cards.get(opposite.getPin().getOwnerId());
        if (card == null) return;
        commitCameraTransient();
        Point pos = card.getAction().getPos();
        offsetX = getWidth() / 2f - pos.x * getScaleGridSize() - card.getWidth() * scale * .5f;
        offsetY = getHeight() / 2f - pos.y * getScaleGridSize() - card.getHeight() * scale * .5f;
        lastRefreshVp.setEmpty();
        refreshMaterializedWindow();
        updateCardsPos();

        cleanSelectedCards();
        addSelectedCard(card);
        card.bringToFront();
        invalidate();
    }

    public void jumpBack() {
        if (!hasSavedOffset) return;
        hasSavedOffset = false;
        focusLinkPin = null;
        focusLinkOpposite = null;
        updateJumpBackButton();
        animateOffsetTo(savedOffsetX, savedOffsetY);
    }

    // 视口预览、上次手势与补位队列都可能经由一张卡引用整个旧任务。
    // 退出、切任务和立即撤销时不要让淡出的旧卡与同 id 的新卡共存。
    private void finishRemoval(String id) {
        ActionCard previous = fadingCards.remove(id);
        if (previous == null) return;
        previous.animate().cancel();
        removeView(previous);
    }

    private void clearSceneReferences() {
        for (String id : new ArrayList<>(fadingCards.keySet())) finishRemoval(id);
        hasSavedOffset = false;
        focusLinkPin = null;
        focusLinkOpposite = null;
        updateJumpBackButton();
        clearLayers();
        touchedCard = null;
        interceptCard = null;
        windowKeepIds.clear();
        windowVisibleActions.clear();
        previewCandidates.clear();
        previewCandidateIds.clear();
        visiblePreviews.clear();
        pendingReposition.clear();
        checkPendingCards.clear();
        previewCoverage.setEmpty();
    }

    public void setTask(Task task) {
        editors.clear();
        Trace.beginSection("task.load");                    // Step 0 打点：任务加载总入口
        loadStartNanos = System.nanoTime();                  // 加载耗时打点起点
        stopOffsetAnimation();
        recycleVelocity();
        windowFillLogged = false;
        lastRefreshVp.setEmpty();
        overview.clear();
        overviewFloor = BlueprintCamera.MIN_OVERVIEW_SCALE;
        loader.cancel();                                    // 作废旧批次
        if (this.task != null) {
            TaskEditLayoutInfo layoutInfo = layoutInfoMap.computeIfAbsent(this.task.getId(), t -> new TaskEditLayoutInfo());
            layoutInfo.setOffsetX(offsetX);
            layoutInfo.setOffsetY(offsetY);
            layoutInfo.setScale(scale);
            // 暂存当前场景（切到不同任务时），返回时复用
            if (this.task != task) stashScene(this.task.getId());
        }
        TaskEditLayoutInfo layoutInfo = layoutInfoMap.computeIfAbsent(task.getId(), t -> new TaskEditLayoutInfo());

        this.task = task;
        loaded = false;                                     // 暂留兼容，最终由 loader.isReady() 替代
        offsetX = layoutInfo.getOffsetX();
        offsetY = layoutInfo.getOffsetY();
        scale = layoutInfo.getScale();
        overviewFloor = Math.min(overviewFloor, scale);
        if (scaleChangedListener != null) scaleChangedListener.onScaleChanged(scale);
        // 切任务时相机重新起算：临时态与连线场景都属于上一个任务
        cameraTransient = false;
        cancelPanWindow();
        linkScene.clear();
        clearCardPool();                                    // 复用池里的卡片属于上一个任务
        pressedCard = null;
        pressedPin = null;
        dragStartPositions = null;
        clearLinkGesture();
        cleanSelectedCards();
        clearCachePins();

        // 虚拟化判定：大任务只建视口窗口，其余按需物化
        cardIndex = null;
        offscreenLinks = null;
        clearSceneReferences();
        // 不同任务可复用相同的动作 ID，实测尺寸只属于上一个场景。
        ActionCard.clearMeasureCache();
        allActions = new ArrayList<>(task.getActions());
        actionById.clear();
        for (int i = 0, size = allActions.size(); i < size; i++) {
            Action action = allActions.get(i);
            if (action != null) actionById.put(action.getId(), action);
        }
        if (isDebuggable()) {
            // 执行链自检放到首卡绘制后，并丢弃已经切走的任务。
            long loadGeneration = loadStartNanos;
            postDelayed(() -> {
                if (detached || this.task != task || loadGeneration != loadStartNanos
                        || !hasExecutionCycle()) return;
                Toast.makeText(getContext(), R.string.blueprint_link_cycle_tip, Toast.LENGTH_SHORT).show();
            }, 450);
        }
        virtualize = allActions.size() > BlueprintWindow.VIRTUALIZE_THRESHOLD;
        previewDuringPan = virtualize && !isOverview();
        clearMaterializeQueue();

        // 切换任务时载入该任务自己的卡片组
        savedCardGroups.clear();
        savedCardGroups.addAll(SavedGroupSaver.getInstance().getGroups(task.getId()));
        highlightedGroup = -1;
        savedGroupPanelOpen = false;
        clearSavedGroupHighlight();
        refreshSavedGroupViews();

        cards.values().forEach(this::removeView);
        cards.clear();

        // 优先复用会话缓存场景，未命中再交给 CardLoader 物化（虚拟化任务不走场景缓存，避免只恢复窗口）
        // 取出并移除：虚拟化任务就算命中旧缓存也不用，顺便把残留场景释放掉
        CardScene scene = sceneCache.remove(task.getId());
        if (virtualize || (scene != null && !scene.getCards().isEmpty()
                && scene.getCards().values().iterator().next().getTask() != task)) scene = null;
        if (scene != null && !scene.getCards().isEmpty()) {
            restored = true;
            for (ActionCard card : scene.getCards().values()) {
                cards.put(card.getAction().getId(), card);
                addView(card);
            }
            updateCardsPos();
            checkCards();
            invalidate();
            linkScene.markDirty();
        } else {
            restored = false;
            loader.load(task);                              // 快照 + 视口排序 + 帧预算
        }
        Trace.endSection();
    }

    // debug 构建判定：本模块没开 buildConfig，按 ApplicationInfo 的 FLAG_DEBUGGABLE 判断
    private boolean isDebuggable() {
        return (getContext().getApplicationInfo().flags
                & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    // 任务内执行链是否成环：动作列表顺序只是存档顺序，不能按“目标下标 <= 当前下标”判回指；
    // 这里只沿执行针脚（isVertical）建邻接表，再做 DFS 三色环检测。
    private boolean hasExecutionCycle() {
        Map<String, List<String>> graph = new HashMap<>(Math.max(16, allActions.size() * 2));
        for (Action action : allActions) {
            if (action == null || action.getId() == null) continue;
            graph.put(action.getId(), new ArrayList<>());
        }
        for (Action action : allActions) {
            if (action == null || action.getId() == null) continue;
            List<String> next = graph.get(action.getId());
            if (next == null) continue;
            for (Pin pin : action.getPins()) {
                if (pin == null || !pin.isOut() || !pin.isVertical()) continue;
                for (String targetId : pin.getLinks().values()) {
                    if (graph.containsKey(targetId)) next.add(targetId);
                }
            }
        }

        Map<String, Integer> state = new HashMap<>(Math.max(16, graph.size() * 2));
        for (String id : graph.keySet()) {
            if (state.getOrDefault(id, 0) == 0 && hasCycleFrom(id, graph, state)) return true;
        }
        return false;
    }

    private boolean hasCycleFrom(String id, Map<String, List<String>> graph, Map<String, Integer> state) {
        state.put(id, 1);
        List<String> next = graph.get(id);
        if (next != null) {
            for (String child : next) {
                int childState = state.getOrDefault(child, 0);
                if (childState == 1) return true;
                if (childState == 0 && hasCycleFrom(child, graph, state)) return true;
            }
        }
        state.put(id, 2);
        return false;
    }

    // 视口虚拟化：物化屏内卡片，离屏卡片回收到有上限的复用池。
    private void refreshMaterializedWindow() {
        if (!virtualize || !loader.isReady() || task == null || capturing || isPanCardWorkPaused()) return;
        if (isOverview()) {
            releaseOverviewCards();
            return;
        }
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        windowAreaContent.set(-offsetX, -offsetY, w - offsetX, h - offsetY);
        if (windowAreaContent.equals(lastRefreshVp)) return;   // 视口没变，无需重算（防布局/动画回环）
        lastRefreshVp.set(windowAreaContent);
        applyWindow();
    }

    // 大任务在总览中只保留模型与绘制命令，完整编辑器在放大后按视口重建。
    private void releaseOverviewCards() {
        editors.clear();
        if (!layers.isEmpty()) {
            clearLayers();
            linkScene.clear();
            lastRefreshVp.setEmpty();
        }
        clearMaterializeQueue();
        clearCardPool();
        if (cards.isEmpty()) return;
        cleanSelectedCards();
        clearCachePins();
        suppressLayout(true);
        try {
            for (ActionCard card : cards.values()) removeView(card);
            cards.clear();
        } finally {
            suppressLayout(false);
        }
        checkPendingCards.clear();
        pendingReposition.clear();
        linkScene.clear();
        lastRefreshVp.setEmpty();
    }

    private boolean showPanPreviews() {
        return previewDuringPan;
    }

    // 索引只保留当前任务的模型。首张卡完成后，第一次窗口查询再建表。
    private CardBoundsIndex cardIndex;
    private OffscreenLinks offscreenLinks;
    private final List<ActionCard> boxHits = new ArrayList<>();
    private final Map<ActionCard, Integer> childRanks = new java.util.IdentityHashMap<>();
    private boolean ranksDirty = true;

    private List<Action> candidates(float left, float top, float right, float bottom) {
        if (!BlueprintSpatialIndex.SPATIAL_INDEX || allActions.size() < 32 || scale <= 0f) return allActions;
        if (cardIndex == null) {
            cardIndex = new CardBoundsIndex(gridSize);
            for (Action action : allActions) {
                if (action != null) cardIndex.update(action, cards.get(action.getId()));
            }
        }
        return cardIndex.query(left, top, right, bottom, scale);
    }

    // 排列、撤销或离屏移动也要同步到当前任务的索引。
    public void updateSpatialBounds(Action action) {
        if (action == null || actionById.get(action.getId()) != action) return;
        if (cardIndex == null || cardIndex.update(action, cards.get(action.getId()))) {
            previewCoverage.setEmpty();
            if (offscreenLinks != null) offscreenLinks.changed(action);
            linkScene.geometryChanged(action.getId());
        }
    }

    // 子 View 顺序与任务顺序独立，仅在入树、移除或置顶后重算。
    private int childRank(ActionCard card) {
        if (ranksDirty) {
            childRanks.clear();
            for (int i = 0; i < getChildCount(); i++) {
                if (getChildAt(i) instanceof ActionCard child) childRanks.put(child, i);
            }
            ranksDirty = false;
        }
        return childRanks.getOrDefault(card, -1);
    }

    @Override public void bringChildToFront(View child) {
        super.bringChildToFront(child);
        invalidateLayerCoverage();
        ranksDirty = true;
    }

    // 大蓝图只挂载可见的绘制节点；小任务、复杂控件、错误和 RTL 保留原编辑树。
    private boolean attachLayer(Action action) {
        if (!virtualize || capturing || getLayoutDirection() != LAYOUT_DIRECTION_LTR
                || cards.containsKey(action.getId()) || !BlueprintRenderer.handles(action)) return false;
        if (layers.containsKey(action.getId())) return true;
        if (BlueprintRenderer.needsNotice(task, action)) return false;
        var stamp = renderer.resolve(getContext(), task, action);
        if (stamp == null) return false;
        BlueprintRenderer.Layer layer = new BlueprintRenderer.Layer(getContext(), action, stamp);
        layers.put(action.getId(), layer);
        ActionCard.recordCanvasSize(getContext(), action.getId(), stamp.width(), stamp.height());
        updateSpatialBounds(action);
        addView(layer, stamp.width(), stamp.height());
        positionLayer(layer);
        return true;
    }

    // 临时平移时父画布已平移，子节点一律使用起点相机。
    private void positionLayer(BlueprintRenderer.Layer layer) {
        layer.position(scale, getScaleGridSize(), cameraTransient ? cameraBaseOffsetX : offsetX,
                cameraTransient ? cameraBaseOffsetY : offsetY);
    }

    void refreshLayer(BlueprintRenderer.Layer layer) {
        if (layers.get(layer.action.getId()) != layer) return;
        var stamp = renderer.resolve(getContext(), task, layer.action);
        if (stamp == null) {
            editLayer(layer);
            return;
        }
        if (layer.stamp == stamp) {
            // 执行槽颜色依赖连接状态，同模板也要重录这一张的显示列表。
            layer.invalidate();
            // 重连前后还是已连接状态，绘制指令可复用，连线对象仍需更新。
            linkScene.cardChanged(layer.action.getId());
            invalidate();
            return;
        }
        layer.replace(stamp);
        positionLayer(layer);
        ActionCard.recordCanvasSize(getContext(), layer.action.getId(), stamp.width(), stamp.height());
        LayoutParams params = (LayoutParams) layer.getLayoutParams();
        params.width = stamp.width();
        params.height = stamp.height();
        layer.setLayoutParams(params);
        layer.invalidate();
        onPinsChanged(layer.action);
    }

    // 只有当前操作实际需要原生控件时，才在相同层级物化一张完整卡片。
    private ActionCard editLayer(BlueprintRenderer.Layer layer) {
        String id = layer.action.getId();
        if (layers.get(id) != layer) return cards.get(id);
        int rank = indexOfChild(layer);
        ActionCard card = factory.create(getContext(), task, layer.action, false);
        removeLayer(id);
        cards.put(id, card);
        addView(card, rank);
        if (!capturing) editors.opened(card);
        card.measure(0, 0);
        card.layout(0, 0, card.getMeasuredWidth(), card.getMeasuredHeight());
        updateCardPos(card);
        return card;
    }

    private void removeLayer(String id) {
        BlueprintRenderer.Layer layer = layers.remove(id);
        if (layer != null) removeView(layer);
    }

    private void clearLayers() {
        for (BlueprintRenderer.Layer layer : layers.values()) removeView(layer);
        layers.clear();
        renderer.clear();
    }

    // 只有当前仍在树上的编辑对象可以归还；选中、预备双击和暂存的针脚都需要保持引用。
    void retireEditor(ActionCard card) {
        Action action = card.getAction();
        if (!virtualize || capturing || !BlueprintEditorOverlay.CANVAS_INTERACTION
                || action == null || cards.get(action.getId()) != card || selectedCards.contains(card)
                || (lastTouchedPin != null && lastTouchedPin.getCard() == card)
                || BlueprintRenderer.needsNotice(task, action)) return;
        for (CachedPin pin : cachedPins) if (pin.getTouchedPin().getCard() == card) return;
        var stamp = renderer.resolve(getContext(), task, action);
        if (stamp == null) return;
        int rank = indexOfChild(card);
        if (rank < 0) return;
        String id = action.getId();
        pendingReposition.remove(card);
        widgetQueue.remove(card);
        checkPendingCards.remove(card);
        cards.remove(id);
        removeView(card);
        var layer = new BlueprintRenderer.Layer(getContext(), action, stamp);
        layers.put(id, layer);
        ActionCard.recordCanvasSize(getContext(), id, stamp.width(), stamp.height());
        addView(layer, rank, new LayoutParams(stamp.width(), stamp.height()));
        positionLayer(layer);
        updateSpatialBounds(action);
    }

    int temporaryEditors() { return editors.count(); }
    public boolean isTemporaryEditor(ActionCard card) {
        return BlueprintEditorOverlay.CANVAS_INTERACTION && editors.contains(card);
    }

    // 只在密集场景使用空间索引。相机偏移由调用方扣除一次。
    private BlueprintHitTester.Hit hitAt(float x, float y) {
        if (layers.isEmpty() && editors.count() == 0) return null;
        List<Action> nearby = BlueprintSpatialIndex.SPATIAL_INDEX && getChildCount() >= 32
                ? candidates(x, y, x, y) : null;
        return hitTester.find(this, x, y, scale, gridSize, nearby);
    }

    @Override public void onViewAdded(View child) {
        super.onViewAdded(child);
        if (child instanceof BlueprintRenderer.Layer layer) {
            invalidateLayerCoverage();
            layerIds.add(layer.action.getId());
            if (offscreenLinks != null) offscreenLinks.mount(layer.action, true);
            linkScene.cardChanged(layer.action.getId());
            ranksDirty = true;
        }
        if (child instanceof ActionCard card && card.getAction() != null) {
            ranksDirty = true;
            if (offscreenLinks != null) offscreenLinks.mount(card.getAction(), true);
            linkScene.cardChanged(card.getAction().getId());
        }
    }

    @Override public void onViewRemoved(View child) {
        super.onViewRemoved(child);
        if (child instanceof BlueprintRenderer.Layer layer) {
            invalidateLayerCoverage();
            layerIds.remove(layer.action.getId());
            if (offscreenLinks != null) offscreenLinks.mount(layer.action, false);
            linkScene.cardChanged(layer.action.getId());
            ranksDirty = true;
        }
        if (child instanceof ActionCard card && card.getAction() != null) {
            ranksDirty = true;
            editors.removed(card);
            childRanks.remove(card);
            if (offscreenLinks != null) offscreenLinks.mount(card.getAction(), false);
            linkScene.cardChanged(card.getAction().getId());
        }
    }

    // 针脚换行、重排或让位只改变槽位，保留未关联的连线分区。
    public void onSlotChanged(Action action) {
        if (action != null) linkScene.geometryChanged(action.getId());
    }

    public void onPinsChanged(Action action) {
        if (action == null) return;
        overview.invalidate();
        updateSpatialBounds(action);
        if (offscreenLinks != null && actionById.get(action.getId()) == action) offscreenLinks.changed(action);
        linkScene.cardChanged(action.getId());
        previewCoverage.setEmpty();
        invalidate();
    }

    private void collectPreviewCandidates(float grid) {
        previewViewport.set(-offsetX, -offsetY, getWidth() - offsetX, getHeight() - offsetY);
        if (previewScale == scale && previewCoverage.contains(previewViewport)) return;
        previewScale = scale;
        previewCoverage.set(previewViewport);
        // 缩小时三格只剩十几像素，至少预留一段平移距离，避免每帧重扫整棵任务。
        float padding = Math.max(grid * 3f, Math.min(getWidth(), getHeight()) * 0.12f);
        previewCoverage.inset(-padding, -padding);
        previewCandidates.clear();
        previewCandidateIds.clear();
        for (Action action : candidates(previewCoverage.left, previewCoverage.top, previewCoverage.right, previewCoverage.bottom)) {
            if (action == null) continue;
            getPreviewBounds(action, grid, previewBounds, false);
            if (RectF.intersects(previewCoverage, previewBounds)) {
                previewCandidates.add(action);
                previewCandidateIds.add(action.getId());
            }
        }
    }

    // 平移绘制和命中只查动作实测尺寸。内容指纹要遍历针脚并格式化值，仅在窗口停稳后查询。
    private void getPreviewBounds(Action action, float grid, RectF out, boolean useContentCache) {
        Point pos = action.getPos();
        if (pos == null) {
            out.setEmpty();
            return;
        }
        float x = pos.x * grid;
        float y = pos.y * grid;
        long packed = ActionCard.measuredSizeOf(action.getId());
        if (packed == 0 && useContentCache) {
            packed = ActionCard.cachedMeasureSize(action, getResources().getDisplayMetrics().scaledDensity);
        }
        float width = packed == 0 ? 24f * grid : (packed >>> 32) * scale;
        float height = packed == 0 ? (5f + action.getPins().size() * 2.2f) * grid : (int) packed * scale;
        if (action instanceof ShowTextAction showText) {
            Point size = showText.getSize();
            if (size != null && size.x > 0 && size.y > 0) {
                width = size.x * grid;
                height = size.y * grid;
            }
        }
        out.set(x, y, x + width, y + height);
    }

    private boolean isRealCardDrawn(Action action) {
        if (layers.containsKey(action.getId())) return true;
        ActionCard card = cards.get(action.getId());
        return card != null && card.isNeedDraw() && card.getWidth() > 0;
    }

    // 预览与真实卡使用同一个内容坐标系和走线路径；只为视口内缺失的卡片计算槽位。
    private void drawPanPreviews(Canvas canvas, float grid) {
        collectPreviewCandidates(grid);
        canvas.save();
        canvas.translate(offsetX, offsetY);
        canvas.scale(scale, scale);
        previewInk.setPathEffect(linkCornerEffect);
        for (Action action : previewCandidates) {
            if (isRealCardDrawn(action)) continue;
            getPreviewBounds(action, grid, previewBounds, false);
            if (!RectF.intersects(previewViewport, previewBounds)) continue;
            BlueprintOverview.Card card = overview.preview(task, action);
            visiblePreviews.add(card);
            for (BlueprintOverview.Slot slot : card.slots.values()) {
                Pin pin = slot.pin;
                if (!pin.isLinked()) continue;
                for (Map.Entry<String, String> link : pin.getLinks().entrySet()) {
                    Action target = actionById.get(link.getValue());
                    if (target == null || target.getPos() == null) continue;
                    PointF end;
                    if (isRealCardDrawn(target)) {
                        BlueprintRenderer.Layer layer = layers.get(target.getId());
                        LinkEndpoint view = layer == null ? cards.get(target.getId()).getPinView(link.getKey())
                                : layer.slot(link.getKey());
                        if (view == null) continue;
                        end = view.getSlotPosInContent(gridSize, linkEndTmp);
                    } else {
                        // 两端都是屏内预览时只从输出端绘制。对端在屏外时仍需保留穿过边界的线。
                        if (!pin.isOut() && previewCandidateIds.contains(target.getId())) {
                            getPreviewBounds(target, grid, previewBounds, false);
                            if (RectF.intersects(previewViewport, previewBounds)) continue;
                        }
                        BlueprintOverview.Slot remote = overview.preview(task, target).slots.get(link.getKey());
                        if (remote == null) continue;
                        end = remote.center;
                    }
                    previewInk.setColor(slot.color);
                    canvas.drawPath(slot.pathTo(link.getKey(), end, gridSize), previewInk);
                }
            }
        }
        for (BlueprintOverview.Card card : visiblePreviews) overview.drawPreview(canvas, card);
        visiblePreviews.clear();
        canvas.restore();
    }

    // 用户主动点预览时立即打开这一张卡，优先于后台补建队列。
    private void openPreviewCard(float x, float y) {
        if (!showPanPreviews() || task == null) return;
        float grid = getScaleGridSize();
        collectPreviewCandidates(grid);
        for (int i = previewCandidates.size() - 1; i >= 0; i--) {
            Action action = previewCandidates.get(i);
            if (isRealCardDrawn(action)) continue;
            if (!overview.preview(task, action).area.contains((x - offsetX) / scale, (y - offsetY) / scale)) continue;
            ActionCard card = cards.get(action.getId());
            removeQueuedAction(action.getId());
            if (card == null) {
                if (action instanceof SyncAction syncAction) syncAction.sync(task);
                card = obtainCard(action, true);
                attachBatch(List.of(card));
            } else {
                updateCardPos(card);
            }
            addSelectedCard(card);
            invalidate();
            return;
        }
    }

    // 卡片视图当前是否真的压在屏幕上（临时态里子 View 停在起点，画布平移量要一起算）。
    // 窗口矩形只是估算，回收前必须用这条「事实」兜底，否则滑一下就会有卡凭空消失
    private boolean cardIntersectsViewport(ActionCard card) {
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return true;                 // 还没布局，宁可保留
        if (card.getWidth() <= 0 || card.getHeight() <= 0) return true;
        Point position = card.getAction().getPos();
        if (position == null) return false;
        float grid = getScaleGridSize();
        float left = position.x * grid + offsetX;
        float top = position.y * grid + offsetY;
        float right = left + card.getWidth() * scale;
        float bottom = top + card.getHeight() * scale;
        return left < width && right > 0 && top < height && bottom > 0;
    }

    // 停稳后按离视口的距离分层，预取范围独立于平移绘制的候选缓存。
    private void applyWindow() {
        float g = getScaleGridSize();
        float margin = BlueprintWindow.margin(getWidth(), getHeight());
        clearMaterializeQueue();
        windowKeepIds.clear();
        windowVisibleActions.clear();
        List<Nearby> nearby = new ArrayList<>(BlueprintWindow.PREFETCH_COUNT);
        for (Action action : candidates(windowAreaContent.left - margin, windowAreaContent.top - margin,
                windowAreaContent.right + margin, windowAreaContent.bottom + margin)) {
            if (action == null || action.getPos() == null) continue;
            getPreviewBounds(action, g, windowTmpRect, false);
            if (windowDistance() > margin) continue;
            getPreviewBounds(action, g, windowTmpRect, true);
            if (RectF.intersects(windowAreaContent, windowTmpRect)) {
                windowKeepIds.add(action.getId());
                windowVisibleActions.add(action);
            } else {
                float distance = windowDistance();
                if (distance > margin) continue;
                // 密集蓝图也只保存最近的几张，等距时沿用任务顺序。
                int slot = nearby.size();
                while (slot > 0 && nearby.get(slot - 1).distance() > distance) slot--;
                if (slot == BlueprintWindow.PREFETCH_COUNT) continue;
                if (nearby.size() == BlueprintWindow.PREFETCH_COUNT) nearby.remove(nearby.size() - 1);
                nearby.add(slot, new Nearby(action, distance));
            }
        }
        for (int i = 0; i < nearby.size(); i++) {
            Nearby candidate = nearby.get(i);
            Action action = candidate.action();
            String id = action.getId();
            windowKeepIds.add(id);
            boolean warm = BlueprintWindow.prefetchWidgets(scale, candidate.distance(), margin, i);
            if (warm) warmWidgetIds.add(id);
            ActionCard card = cards.get(id);
            if (!layers.containsKey(id) && (card == null || (warm && !card.isWidgetsEnsured())))
                prefetchQueue.addLast(action);
        }

        if (!layers.isEmpty()) {
            for (String id : new ArrayList<>(layers.keySet())) if (!windowKeepIds.contains(id)) removeLayer(id);
        }
        // 回收离开窗口的卡片（removeView 触发 detach，释放针脚/动作监听）
        if (!cards.isEmpty()) {
            List<String> remove = null;
            for (String id : cards.keySet()) {
                ActionCard retained = cards.get(id);
                if (windowKeepIds.contains(id) || selectedCards.contains(retained)) continue;
                // 兜底：窗口矩形仍是估算（预算截断/尺寸缺失时会被判成窗外），卡片视图实际压着屏幕就必须留
                ActionCard card = cards.get(id);
                if (card != null && cardIntersectsViewport(card)) {
                    windowKeepIds.add(id);
                    continue;
                }
                if (remove == null) remove = new ArrayList<>();
                remove.add(id);
            }
            if (remove != null) {
                for (int i = 0, size = remove.size(); i < size; i++) {
                    ActionCard card = cards.remove(remove.get(i));
                    if (card != null) {
                        selectedCards.remove(card);
                        removeView(card);
                        // 进复用池：平移往返再次进入视口时直接用回原 View（省掉重建与值控件）
                        poolCard(card);
                    }
                }

                refreshEditView();
            }
        }

        // 松手后从上到下补齐，预览在真实卡片挂载前负责填补空白。
        windowVisibleActions.sort(java.util.Comparator.comparingInt((Action action) -> action.getPos().y)
                .thenComparingInt(action -> action.getPos().x));
        // 暂停在第一张未挂载卡片，避免后面的自绘卡提前插入导致遮挡顺序改变。
        long layerDeadline = System.nanoTime() + WIDGET_BUDGET_NS;
        for (Action action : windowVisibleActions) {
            String id = action.getId();
            ActionCard card = cards.get(id);
            if (layers.containsKey(id)) continue;
            if (card == null && materializeQueue.isEmpty() && System.nanoTime() < layerDeadline && attachLayer(action)) continue;
            if (card == null && queuedIds.add(id)) materializeQueue.addLast(action);
            else if (card != null) updateCardPos(card);
        }
        previewDuringPan = !materializeQueue.isEmpty();
        logWindowIfReady();
        scheduleMaterializeFlush();
        android.util.Log.d("BlueprintPerf", "window keep=" + windowKeepIds.size()
                + " visible=" + windowVisibleActions.size() + " cards=" + cards.size() + " queue=" + materializeQueue.size());
    }

    // 估算矩形还未加上相机偏移，换算后再与屏幕比较。
    private float windowDistance() {
        return BlueprintWindow.distance(windowTmpRect.left + offsetX, windowTmpRect.top + offsetY,
                windowTmpRect.right + offsetX, windowTmpRect.bottom + offsetY, getWidth(), getHeight());
    }

    // ===== 卡片复用池 =====
    // 窗口回收的卡片不立即丢给 GC：同一批卡片来回平移时直接挂回原 View，省掉 MaterialCardView/针脚 View 的重建。
    // 池里保留的是「同一动作对象」的卡片，不做跨动作重绑（避免监听/撤销命令指向错的动作）。
    private static final int CARD_POOL_LIMIT = 12;
    private final java.util.LinkedHashMap<String, ActionCard> cardPool = new java.util.LinkedHashMap<>(16, 0.75f, true);

    private void poolCard(ActionCard card) {
        if (!virtualize || card == null) return;
        Action action = card.getAction();
        if (action == null || actionById.get(action.getId()) != action) return;   // 动作已删除：不复用
        card.setSelected(false);
        card.setAlpha(1f);
        cardPool.put(action.getId(), card);
        while (cardPool.size() > CARD_POOL_LIMIT) {
            java.util.Iterator<java.util.Map.Entry<String, ActionCard>> iterator = cardPool.entrySet().iterator();
            if (!iterator.hasNext()) break;
            iterator.next();
            iterator.remove();
        }
    }

    // 取复用卡片：动作对象必须还是同一个（改动后整卡重建的路径不受影响）
    private ActionCard takePooledCard(Action action) {
        if (cardPool.isEmpty() || action == null) return null;
        ActionCard card = cardPool.remove(action.getId());
        if (card == null) return null;
        if (card.getAction() != action) return null;
        return card;
    }

    private void clearCardPool() {
        cardPool.clear();
    }

    // 物化一张卡：优先复用池里同一动作的旧卡（子 View 与值控件都已建好），否则新建
    private ActionCard obtainCard(Action action, boolean lazyWidgets) {
        ActionCard pooled = takePooledCard(action);
        if (pooled != null) return pooled;
        ActionCard card = factory.create(getContext(), task, action, lazyWidgets);
        // 已有同内容卡的完整测量结果时，先为值控件预留宽度，避免加载完成后整列变宽。
        if (virtualize && lazyWidgets && card instanceof NormalActionCard) {
            long size = ActionCard.cachedMeasureSize(action, getResources().getDisplayMetrics().scaledDensity);
            if (size != 0) card.setMinimumWidth((int) (size >>> 32));
        }
        return card;
    }

    // 相机稳定后每帧挂一张骨架，或按两控件配额补一批值控件。两者不在同帧叠加。
    private void scheduleMaterializeFlush() {
        if (materializeScheduled || capturing || usesOverviewRenderer() || isPanCardWorkPaused()) return;
        if (materializeQueue.isEmpty() && widgetQueue.isEmpty() && prefetchQueue.isEmpty()) return;
        materializeScheduled = true;
        // 本帧先提交布局与绘制，空余时间再建卡。上批超支时留一帧给输入和渲染。
        postOnAnimation(() -> {
            if (yieldMaterializeFrame) {
                yieldMaterializeFrame = false;
                materializeScheduled = false;
                scheduleMaterializeFlush();
                return;
            }
            materializeFrameStart = System.nanoTime();
            post(this::flushMaterialize);
        });
    }

    // 帧尾有其它耗时回调时最多让出一轮，持续繁忙也要保证挂载有进展。
    private void flushMaterialize() {
        materializeScheduled = false;
        if (task == null || detached || capturing || usesOverviewRenderer() || isPanCardWorkPaused()) return;
        long start = System.nanoTime();
        if (!deferredMaterialize && start - materializeFrameStart > frameIntervalNs / 2) {
            deferredMaterialize = true;
            scheduleMaterializeFlush();
            return;
        }
        deferredMaterialize = false;
        if (!materializeQueue.isEmpty()) {
            do {
                Action action = materializeQueue.removeFirst();
                queuedIds.remove(action.getId());
                attachQueuedCard(action);
                // 每帧仍只允许一张原生卡；共享模板的轻量层共用同一时间预算。
                if (!layers.containsKey(action.getId())) break;
            } while (!materializeQueue.isEmpty() && System.nanoTime() - start < WIDGET_BUDGET_NS);
            if (materializeQueue.isEmpty()) previewDuringPan = false;
        } else if (!widgetQueue.isEmpty()) {
            // 单控件卡可以共用一帧的剩余时间，两张卡合计仍不超过两个控件。
            long deadline = start + WIDGET_BUDGET_NS;
            int remaining = 2;
            for (int i = 0; i < 2 && !widgetQueue.isEmpty(); i++) {
                ActionCard card = widgetQueue.iterator().next();
                boolean simple = card instanceof NormalActionCard
                        && CardLayoutEngine.GEOMETRY_ENGINE && CardLayoutEngine.supports(card.getAction().getType());
                if (i != 0 && (!simple || remaining == 0 || System.nanoTime() >= deadline)) break;
                String id = card.getAction().getId();
                if (cards.get(id) == card && !card.isCompact()
                        && (card.isNeedDraw() || warmWidgetIds.contains(id))) {
                    remaining -= card.loadWidgetBatch(deadline, remaining);
                    scheduleReposition(card);
                    if (!card.isWidgetsEnsured()) break;
                    if (card instanceof NormalActionCard) card.setMinimumWidth(0);
                }
                widgetQueue.remove(card);
                if (!simple) break;
            }
        } else if (!prefetchQueue.isEmpty()) {
            attachQueuedCard(prefetchQueue.removeFirst());
        }
        yieldMaterializeFrame = System.nanoTime() - start > frameIntervalNs / 2;
        logWindowIfReady();
        scheduleMaterializeFlush();
        invalidate();
    }

    // 在最后一次补位之后记录首屏耗时，离屏预取与后续平移不算在内。
    private void logWindowIfReady() {
        if (!virtualize || windowFillLogged || task == null || (cards.isEmpty() && layers.isEmpty()) || lastRefreshVp.isEmpty()
                || !materializeQueue.isEmpty() || !widgetQueue.isEmpty() || !pendingReposition.isEmpty()) return;
        windowFillLogged = true;
        long ms = (System.nanoTime() - loadStartNanos) / 1_000_000;
        android.util.Log.d("BlueprintPerf", "window " + task.getTitle()
                + ": " + ms + " ms, cards=" + (cards.size() + layers.size()));
    }

    // 切任务、撤销、删除或点预览都可能令队列中的动作失效。
    private void attachQueuedCard(Action action) {
        String id = action.getId();
        if (actionById.get(id) != action) return;
        if (attachLayer(action)) return;
        ActionCard card = cards.get(id);
        if (card == null) {
            if (action instanceof SyncAction syncAction) syncAction.sync(task);
            card = obtainCard(action, true);
            attachBatch(List.of(card));
        } else {
            updateCardPos(card);
        }
        if (warmWidgetIds.contains(id)) queueWidgets(card);
    }

    // 离屏骨架不创建编辑器，进入视口或最近一圈才允许升级。
    private void queueWidgets(ActionCard card) {
        if (capturing || card.isCompact() || card.isWidgetsEnsured()) return;
        if (widgetQueue.add(card)) scheduleMaterializeFlush();
    }

    private void clearMaterializeQueue() {
        materializeQueue.clear();
        yieldMaterializeFrame = false;
        deferredMaterialize = false;
        queuedIds.clear();
        widgetQueue.clear();
        prefetchQueue.clear();
        warmWidgetIds.clear();
    }

    // 队列里可能有已删除的动作：按 id 摘掉（队列很短，线性扫描足够）
    private void removeQueuedAction(String actionId) {
        prefetchQueue.removeIf(action -> actionId.equals(action.getId()));
        warmWidgetIds.remove(actionId);
        if (!queuedIds.remove(actionId)) return;
        java.util.Iterator<Action> iterator = materializeQueue.iterator();
        while (iterator.hasNext()) {
            Action action = iterator.next();
            if (action != null && actionId.equals(action.getId())) iterator.remove();
        }
    }

    // 虚拟化下需要整图操作（截图/导出）时，先把全部卡片物化（导出要完整卡片，不懒建 widget）
    private void materializeAll() {
        if (task == null) return;
        List<ActionCard> batch = null;
        for (int i = 0, size = allActions.size(); i < size; i++) {
            Action action = allActions.get(i);
            if (action == null) continue;
            if (cards.containsKey(action.getId()) || layers.containsKey(action.getId()) || attachLayer(action)) continue;
            if (batch == null) batch = new ArrayList<>();
            batch.add(obtainCard(action, false));
        }
        if (batch != null) attachBatch(batch);
        // 离屏普通卡复用矢量命令；只为未适配的特殊控件补建原生卡片。
        for (var layer : layers.values()) {
            if (!layer.isLayoutRequested() && layer.getWidth() != 0) continue;
            layer.measure(0, 0);
            layer.layout(0, 0, layer.getMeasuredWidth(), layer.getMeasuredHeight());
        }
        for (ActionCard card : cards.values()) {
            card.ensureWidgets();
            // 导出会紧接着读取实际边界，不能等下一帧的布局遍历。
            if (card.isLayoutRequested() || card.getWidth() == 0) {
                card.measure(0, 0);
                card.layout(0, 0, card.getMeasuredWidth(), card.getMeasuredHeight());
            }
        }
        clearMaterializeQueue();
        updateCardsPosForce();
        linkScene.markDirty();
        linkScene.rebuild(cards);           // 导出在后台线程绘制，连线列表必须在这里定稿
    }

    // 把当前已物化卡片暂存到会话缓存；大任务不缓存，其余按卡片总数封顶淘汰最旧
    private void stashScene(String taskId) {
        if (cards.isEmpty()) return;
        // 虚拟化任务的窗口一次就有几十张卡，缓存它们等于把堆推向 OOM；返回该任务时重建窗口即可
        if (virtualize) return;
        CardScene scene = new CardScene();
        for (Map.Entry<String, ActionCard> entry : cards.entrySet()) {
            scene.getCards().put(entry.getKey(), entry.getValue());
        }
        sceneCache.remove(taskId);
        sceneCache.put(taskId, scene);
        int total = 0;
        for (CardScene cached : sceneCache.values()) total += cached.getCards().size();
        while (total > MAX_SCENE_CARDS && !sceneCache.isEmpty()) {
            String oldest = sceneCache.keySet().iterator().next();
            CardScene removed = sceneCache.remove(oldest);
            if (removed != null) total -= removed.getCards().size();
        }
    }

    /** 任务内容被整体替换（任务代码 apply 等）后作废该任务的缓存场景 */
    public void invalidateScene(String taskId) {
        sceneCache.remove(taskId);
    }

    public ActionCard newCard(Action action) {              // 兼容旧调用点，内部转 factory
        return factory.create(getContext(), task, action);
    }

    // 添加卡片
    public ActionCard addCard(Action action) {
        if (isOverview()) setScaleValue(0.65f);
        ActionCard card = addCardInternal(action);
        if (card != null && undoManager != null) {
            undoManager.record(new AddCardsCommand(this, task, List.of(card.getAction())));
        }
        return card;
    }

    // 单入口：命令重做也走这里（记录由 BlueprintUndoManager 在执行期间抑制）
    private ActionCard addCardInternal(Action action) {
        if (action == null || task == null) return null;

        // 单个任务内只能有一个
        if (action.hasFlag(Action.SINGLE_IN_TASK)) {
            List<Action> actions = task.getActions(action.getClass());
            if (!actions.isEmpty()) {
                Toast.makeText(getContext(), R.string.custom_action_single_error, Toast.LENGTH_SHORT).show();
                return null;
            }
        }

        if (action instanceof SyncAction syncAction) {
            // 任务中这个动作互相同步数据
            if (action.hasFlag(Action.SYNC_IN_TASK)) {
                List<Action> actions = task.getActions(action.getClass());
                if (!actions.isEmpty()) {
                    Action first = actions.get(0);
                    Action newCopy = first.newCopy();
                    newCopy.setPos(action.getPos());
                    syncAction = (SyncAction) newCopy;
                    action = newCopy;
                }
            }
            syncAction.sync(task);
        }

        task.addAction(action);
        if (!allActions.contains(action)) allActions.add(action);
        actionById.put(action.getId(), action);
        updateSpatialBounds(action);
        overview.invalidate();
        ActionCard card = newCard(action);
        cards.put(action.getId(), card);
        addView(card);
        updateCardPos(card);

        // 新卡片淡入并轻微放大，避免凭空出现
        card.setAlpha(0f);
        card.setScaleX(scale * 0.92f);
        card.setScaleY(scale * 0.92f);
        card.animate()
                .alpha(1f)
                .scaleX(scale)
                .scaleY(scale)
                .setDuration(180)
                .setInterpolator(new DecelerateInterpolator())
                .start();
        return card;
    }

    public void removeCard(ActionCard card) {
        if (card == null) return;
        removeCards(List.of(card));
    }

    // 多选删除合成一条命令：先抓快照，再逐张移除
    public void removeCards(Collection<ActionCard> cardsToRemove) {
        if (task == null || cardsToRemove == null || cardsToRemove.isEmpty()) return;
        List<ActionCard> valid = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (ActionCard card : cardsToRemove) {
            if (card == null || card.getAction() == null) continue;
            String id = card.getAction().getId();
            if (!ids.add(id)) continue;
            if (cards.get(id) != card) continue;
            valid.add(card);
        }
        if (valid.isEmpty()) return;

        if (undoManager != null) {
            List<Action> actions = new ArrayList<>();
            for (ActionCard card : valid) actions.add(card.getAction());
            undoManager.record(new RemoveCardsCommand(this, task, actions));
        }
        for (ActionCard card : valid) removeCardInternal(card, true);
    }

    private void removeCardInternal(ActionCard card, boolean animate) {
        if (card == null) return;
        Action action = card.getAction();
        if (action == null) return;
        String id = action.getId();
        action.getPins().forEach(pin -> pin.clearLinks(task));
        task.removeAction(id);
        allActions.removeIf(a -> a != null && id.equals(a.getId()));
        removeLayer(id);
        Action removed = actionById.remove(id);
        if (removed != null && cardIndex != null) cardIndex.remove(removed);
        if (removed != null && offscreenLinks != null) offscreenLinks.remove(removed);
        previewCoverage.setEmpty();
        overview.invalidate();
        removeQueuedAction(id);
        cardPool.remove(id);                                // 动作删了，复用池里的旧卡也不能再用
        cards.remove(id);

        pruneSavedGroupsOnCardRemoved(id);

        if (selectedCards.remove(card)) refreshEditView();

        if (!animate) {
            removeView(card);
            card.setAlpha(1f);
            return;
        }
        // 淡出画面只用于反馈，模型已经删除，不能再接受触摸。
        card.setEnabled(false);
        fadingCards.put(id, card);
        // 淡出后再移除视图，避免卡片直接消失
        card.animate()
                .alpha(0f)
                .scaleX(scale * 0.92f)
                .scaleY(scale * 0.92f)
                .setDuration(120)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    if (!fadingCards.remove(id, card)) return;
                    removeView(card);
                    card.setAlpha(1f);
                })
                .start();
    }

    public void initCardPos(ActionCard card) {
        card.measure(0, 0);
        float width = card.getMeasuredWidth() * scale;
        float height = card.getMeasuredHeight() * scale;
        float x, y;
        if (lastX <= 0 && lastY <= 0) {
            x = (getWidth() - width) / 2f;
            y = (getHeight() - height) / 5f;
        } else {
            x = lastX - width / 2f;
            y = lastY - height / 2f;
        }
        card.getAction().setPos((int) ((x - offsetX) / getScaleGridSize()), (int) ((y - offsetY) / getScaleGridSize()));
        updateCardPos(card);
        // 首帧加卡时卡片尚未布局，setNeedDraw 可能基于零尺寸误判；布局完成后再用真实几何重算一次可见性
        scheduleReposition(card);
    }

    // 卡片拖动中不足一格的视觉余量（屏幕像素）：数据坐标是整格，这里补上贴手的连续位移
    private float dragRestX, dragRestY;

    public void updateCardPos(ActionCard card) {
        // 拖动中的卡片还带着不足一格的余量：整体刷新位置（边缘滚动/收尾前置）时不要把它抹回格心
        if ((dragRestX != 0f || dragRestY != 0f) && touchState == TouchState.TOUCH_DRAG_CARD
                && selectedCards.contains(card)) {
            updateCardPos(card, dragRestX, dragRestY);
            return;
        }
        updateCardPos(card, 0f, 0f);
    }

    /**
     * @param restX 拖动中不足一格的视觉余量（屏幕像素），叠在整格位置上；收尾传 0
     */
    private void updateCardPos(ActionCard card, float restX, float restY) {
        Action action = card.getAction();
        Point pos = action.getPos();
        float g = getScaleGridSize();
        int cardW = card.getWidth();
        int cardH = card.getHeight();

        // 余量同时记到卡片上（换算成内容坐标）：连线端点与选中虚框按数据位置换算，
        // 不带上这段余量就会「卡片在走、连线和虚框还钉在格上」
        if (scale > 0f) card.setDragRest(restX / scale, restY / scale);
        else card.clearDragRest();
        updateSpatialBounds(action);

        card.setCompact(keepCompact(card));
        boolean visible;
        boolean wasVisible = card.isNeedDraw();
        if (cardW <= 0 || cardH <= 0) {
            // 未布局（宽高为 0）时可见性判定会退化成点比较，一律先按可见处理；
            // 但必须等布局完成后再重算一次，否则窗口里视口外的卡会一直按可见渲染（还留着阴影）
            visible = true;
            scheduleReposition(card);
        } else {
            hotCardArea.set(pos.x * g, pos.y * g, pos.x * g + cardW * scale, pos.y * g + cardH * scale);
            hotCardArea.offset(offsetX + restX, offsetY + restY);
            hotWindowArea.set(0, 0, getWidth(), getHeight());
            visible = RectF.intersects(hotWindowArea, hotCardArea) || hotWindowArea.contains(hotCardArea);
        }

        // 本来就在视口外、平移后仍在视口外：位置不用刷新，省掉 250 张卡每帧的 setX/setY 与 invalidate
        if (!visible && !card.isNeedDraw()) return;

        // 缩放只在缩放操作时变，平移里重复 set 会触发无谓 invalidate
        if (card.getScaleX() != scale) card.setScaleX(scale);
        if (card.getScaleY() != scale) card.setScaleY(scale);
        // 临时态里子 View 停在临时态起点，平移量由 dispatchDraw 的 translate 统一叠加；
        // 这里必须写起点坐标，写当前 offset 会让这张卡比别的卡多走一段（画布平移被叠两次）
        float writeOffsetX = cameraTransient ? cameraBaseOffsetX : offsetX;
        float writeOffsetY = cameraTransient ? cameraBaseOffsetY : offsetY;
        card.updateCardPos(pos.x * g + writeOffsetX + restX, pos.y * g + writeOffsetY + restY);
        card.setNeedDraw(visible);
        // 首次布局后才按真实尺寸判定，避免把离屏预取卡误当成屏内卡升级。
        if (visible && cardW > 0 && cardH > 0) queueWidgets(card);
        if (visible && !wasVisible) scheduleCheckCard(card);
    }

    // 未布局卡片的补位统一合并到下一帧：逐卡 post 会让一窗卡片排几十个 Runnable
    private final List<ActionCard> pendingReposition = new ArrayList<>();
    private boolean repositionScheduled = false;

    private void scheduleReposition(ActionCard card) {
        if (!pendingReposition.contains(card)) pendingReposition.add(card);
        if (repositionScheduled) return;
        repositionScheduled = true;
        // 建卡发生在帧尾，等下一次布局完成再读取尺寸。
        postOnAnimation(() -> post(() -> {
            repositionScheduled = false;
            for (int i = 0, size = pendingReposition.size(); i < size; i++) {
                ActionCard c = pendingReposition.get(i);
                if (c.getParent() == this) {
                    updateCardPos(c);
                    if (virtualize) overview.rememberLayout(c);
                }
            }
            pendingReposition.clear();
            logWindowIfReady();
        }));
    }

    // 批量挂载：一次布局代替逐张 addView 触发的 N 次全量 measure/layout（加载 O(N²) 的主因）。
    // 卡片先全部进树，再统一按视口摆放；suppressLayout 让中间过程不请求布局
    private void attachBatch(List<ActionCard> batch) {
        if (batch == null || batch.isEmpty()) return;
        suppressLayout(true);
        try {
            for (int i = 0, size = batch.size(); i < size; i++) {
                ActionCard card = batch.get(i);
                cards.put(card.getAction().getId(), card);
                addView(card);
            }
        } finally {
            suppressLayout(false);          // 只在这里 requestLayout 一次
        }
        if (cameraTransient) {
            // 临时态期间子 View 停在基准位置，平移量由 dispatchDraw 统一叠加
            for (int i = 0, size = batch.size(); i < size; i++) placeCardAtBase(batch.get(i));
        } else {
            for (ActionCard card : batch) positionLaidOutCard(card);
        }
        // onViewAdded 已合并本批新增端点。
    }

    // 临时态期间新加的卡：按临时态起点摆放（当前偏移里含临时平移量，直接写会叠两次）
    private void placeCardAtBase(ActionCard card) {
        Action action = card.getAction();
        Point pos = action.getPos();
        if (pos == null) return;
        float g = getScaleGridSize();
        if (card.getScaleX() != scale) card.setScaleX(scale);
        if (card.getScaleY() != scale) card.setScaleY(scale);
        card.updateCardPos(pos.x * g + cameraBaseOffsetX, pos.y * g + cameraBaseOffsetY);
        card.setCompact(keepCompact(card));
        card.setNeedDraw(true);
        scheduleReposition(card);
    }

    public void updateCardsPos() {
        for (var layer : layers.values()) positionLayer(layer);
        updateCardsPos(cards);
    }

    // 临时态（平移手势/平移动画）里子 View 不重排，可见性只在收尾时统一重算；
    // 于是「被平移带进可见区」的卡会一直是隐藏状态，画面只剩连线。这里按当前画布平移量
    // 把进入可见区的隐藏卡重新点亮：卡片坐标不用改，它的显示位置由 dispatchDraw 的 translate 决定。
    // 反向（离开可见区）不在这里做——出界卡被父容器裁掉，收尾时按新偏移统一重算。
    private void revealCardsInViewport(float panDx, float panDy) {
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;
        float left = -panDx;
        float top = -panDy;
        float right = left + width;
        float bottom = top + height;
        float g = getScaleGridSize();
        // 子 View 停在临时态起点，点亮后它会被落在「数据位置 + 本次基准」，判可见也得按这个位置算
        float baseX = cameraTransient ? cameraBaseOffsetX : offsetX;
        float baseY = cameraTransient ? cameraBaseOffsetY : offsetY;
        for (ActionCard card : cards.values()) {
            if (card == null || card.isNeedDraw()) continue;
            float cardWidth = card.getWidth() * scale;
            float cardHeight = card.getHeight() * scale;
            if (cardWidth <= 0f || cardHeight <= 0f) continue;
            // 隐藏卡的 getX/getY 可能停在更早一次的偏移上（窗外卡不刷新位置），
            // 拿陈旧坐标判可见性就是「该亮的不亮」；按数据位置 + 本次基准算它真正会落在哪里
            Point pos = card.getAction().getPos();
            if (pos == null) continue;
            float cardLeft = pos.x * g + baseX;
            float cardTop = pos.y * g + baseY;
            if (cardLeft < right && cardLeft + cardWidth > left
                    && cardTop < bottom && cardTop + cardHeight > top) {
                updateCardPos(card);
            }
        }
    }

    // ===== 相机事务 =====
    // 相机的三件套（offset/scale）只允许经这一对方法进出临时态；平移动画、手势拖动、缩放条
    // 都先 begin/commit 再改，这样「谁在临时态」「何时把偏移落到卡片」只有一个答案。

    // 进入临时态：只累加 offset，不动子 View，由 dispatchDraw 整体 translate
    private void beginCameraTransient() {
        if (cameraTransient) return;
        removeCallbacks(settlePan);
        cameraTransient = true;
        invalidateLayerCoverage();
        previewDuringPan = virtualize;
        previewCoverage.setEmpty();
        cameraBaseOffsetX = offsetX;
        cameraBaseOffsetY = offsetY;
        // 临时态期间关阴影：投影合成是 RenderThread 的固定成本。SHADOW_OFF_DURING_PAN 置 false
        // 可整体对比「阴影常驻」时的表现（阴影切换本身是一次整屏变化，也会被看成闪）
        if (SHADOW_OFF_DURING_PAN) setCardsShadowEnabled(false);
    }

    // 退出临时态：把临时平移量一次性落到卡片上（视觉上连续，不跳）。
    // 连线用内容坐标构建，相机怎么动都不影响路径，所以这里不需要清任何连线缓存
    private void commitCameraTransient() {
        if (!cameraTransient) return;
        cameraTransient = false;
        if (virtualize) {
            panSettling = true;
            lastRefreshVp.setEmpty();
            postDelayed(settlePan, PAN_SETTLE_MS);
        } else {
            loader.reorderRemaining();
            loader.resume();
            restoreShadowsAfterSettle();
        }
        updateCardsPos();
        invalidate();
    }

    // 捏合跨过编辑阈值时，已显示的值保持原样，已隐藏的等松手后再恢复。
    // 编辑倍率下自绘和原生使用相同信息量。预取仍从 35% 开始，屏外不抢建编辑器。
    private float compactThreshold() {
        return BlueprintRenderer.enabled() ? BlueprintCamera.MIN_SCALE : BlueprintWindow.WIDGET_SCALE;
    }

    private boolean keepCompact(ActionCard card) {
        return scale < compactThreshold() || (touchState == TouchState.TOUCH_SCALE && card.isCompact());
    }

    private boolean isPanCardWorkPaused() {
        return touchState == TouchState.TOUCH_SCALE || (virtualize && (cameraTransient || panSettling));
    }

    // 手势和缩放条共用延后刷新，只为最后一个视口加载完整卡片。
    private void scheduleZoomWindow() {
        if (!virtualize) return;
        removeCallbacks(settlePan);
        panSettling = true;
        previewDuringPan = !isOverview();
        lastRefreshVp.setEmpty();
        postDelayed(settlePan, ZOOM_SETTLE_MS);
    }

    // 退出或切任务时撤销延后的挂载，清掉旧任务的预览引用。
    private void cancelPanWindow() {
        removeCallbacks(settlePan);
        panSettling = false;
        previewDuringPan = false;
        previewCoverage.setEmpty();
        previewCandidates.clear();
        previewCandidateIds.clear();
    }

    private void settlePanWindow() {
        panSettling = false;
        if (detached || task == null || isPanCardWorkPaused()) return;
        loader.reorderRemaining();
        loader.resume();
        refreshMaterializedWindow();
        scheduleMaterializeFlush();
        if (materializeQueue.isEmpty()) previewDuringPan = false;
        restoreShadowsAfterSettle();
        invalidate();
    }

    // 阴影恢复排到下一帧：本帧已经做了全量重排 + 窗口刷新，再叠 N 张卡的投影重建必然掉帧
    private void restoreShadowsAfterSettle() {
        if (shadowRestoreScheduled) return;
        shadowRestoreScheduled = true;
        postOnAnimation(() -> {
            shadowRestoreScheduled = false;
            // 期间又进了临时态（新手势/动画接力），保持关闭，等那一次收尾再恢复
            if (cameraTransient) return;
            setCardsShadowEnabled(true);
        });
    }

    // 用屏幕像素计算速度。低速微调原地停下，快速甩动沿用 Android 的减速曲线。
    private boolean startFling() {
        if (panVelocity == null || !cameraTransient || capturing || detached) return false;
        ViewConfiguration config = ViewConfiguration.get(getContext());
        panVelocity.computeCurrentVelocity(1000, config.getScaledMaximumFlingVelocity());
        float vx = panVelocity.getXVelocity(), vy = panVelocity.getYVelocity();
        float speed = (float) Math.hypot(vx, vy);
        if (speed < Math.max(config.getScaledMinimumFlingVelocity(), gridSize * 15f)) return false;
        float factor = Math.min(1f, Math.max(getWidth(), getHeight()) * 4f / speed);
        flingStartX = offsetX;
        flingStartY = offsetY;
        // 从相对原点滚动，保留相机的小数偏移，不卡在负坐标或大坐标边界。
        panScroller.fling(0, 0, Math.round(vx * factor), Math.round(vy * factor),
                Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE);
        postOnAnimation(flingTick);
        return true;
    }

    // 手指离开后继续同一次画布平移，只在停稳时结算一次卡片位置。
    private void advanceFling() {
        if (!cameraTransient || detached) return;
        if (panScroller.computeScrollOffset()) {
            offsetX = flingStartX + panScroller.getCurrX();
            offsetY = flingStartY + panScroller.getCurrY();
            invalidate();
        }
        if (panScroller.isFinished()) commitCameraTransient();
        else postOnAnimation(flingTick);
    }

    // 手势结束、多指接管或退出页面时丢弃旧速度。
    private void recycleVelocity() {
        if (panVelocity == null) return;
        panVelocity.recycle();
        panVelocity = null;
    }

    // 相机只允许一个写者：新手势/缩放/缩放条开始时先停掉在途平移动画（收尾交给调用方决定）
    private void stopOffsetAnimation() {
        removeCallbacks(flingTick);
        panScroller.forceFinished(true);
        if (offsetAnimator == null) return;
        offsetAnimator.removeAllListeners();
        offsetAnimator.removeAllUpdateListeners();
        offsetAnimator.cancel();
        offsetAnimator = null;
    }

    // 边缘自动滚动的卡片更新合并到下一帧：高刷屏一次手势能产生上百个 MOVE 事件，
    // 每个事件都 O(N) 重排全部卡片是滑动卡顿的主因。偏移已在事件里累加，这里只按最新偏移刷一次。
    // 注意：缩放不能走这里（连线用新 scale 算、卡片还是旧坐标会闪），它必须当帧 updateCardsPos。
    private void scheduleCameraUpdate() {
        if (panUpdateScheduled) return;
        panUpdateScheduled = true;
        postOnAnimation(() -> {
            panUpdateScheduled = false;
            updateCardsPos();
            invalidate();
        });
    }

    public void updateCardsPos(Map<String, ActionCard> cards) {
        // 临时态期间卡片坐标就是「提交时的基准」，任何一处改动都会和 dispatchDraw 的平移叠两次
        if (cameraTransient) return;
        cards.values().forEach(this::positionLaidOutCard);
    }

    // 显示文字卡是画布背景，只有层级变了才重新插入。
    private void positionLaidOutCard(ActionCard card) {
        updateCardPos(card);
        if (card instanceof ShowTextActionCard && !isBehindOtherCards(card)) card.bringToFront();
    }

    // 显示卡是否已经排在所有普通卡之后（即已经处于最底层，不需要再重排）
    private boolean isBehindOtherCards(ActionCard card) {
        int index = indexOfChild(card);
        if (index <= 0) return true;
        for (int i = 0; i < index; i++) {
            View child = getChildAt(i);
            if (child instanceof BlueprintRenderer.Layer
                    || (child instanceof ActionCard && !(child instanceof ShowTextActionCard))) return false;
        }
        return true;
    }

    // 整图操作（截图/导出/全量物化）前强制刷新所有卡片坐标：
    // 平时离屏卡会跳过位置更新以省开销，这些卡片的位置是旧的，整图绘制前必须补齐
    private void updateCardsPosForce() {
        for (var layer : layers.values()) positionLayer(layer);
        float g = getScaleGridSize();
        for (ActionCard card : cards.values()) {
            Action action = card.getAction();
            Point pos = action.getPos();
            if (card.getScaleX() != scale) card.setScaleX(scale);
            if (card.getScaleY() != scale) card.setScaleY(scale);
            card.updateCardPos(pos.x * g + offsetX, pos.y * g + offsetY);
            card.setNeedDraw(true);
        }
    }

    // 排列只读已挂载节点尺寸，不为读取边界创建原生控件。
    View mountedView(Action action) {
        var layer = layers.get(action.getId());
        return layer == null ? cards.get(action.getId()) : layer;
    }

    public ActionCard getActionCard(Action action) {
        var layer = layers.get(action.getId());
        return layer == null ? cards.get(action.getId()) : editLayer(layer);
    }

    private ActionCard getActionCard(float x, float y, boolean checkLock) {
        if (!layers.isEmpty()) {
            var hit = hitAt(x, y);
            if (hit == null || (checkLock && hit.action().isLocked())) return null;
            return hit.child() instanceof BlueprintRenderer.Layer layer ? editLayer(layer) : (ActionCard) hit.child();
        }
        // 点击只关心已挂载卡片。窗口内只有几张卡时反向检查比收集全任务候选更便宜。
        if (BlueprintSpatialIndex.SPATIAL_INDEX && cards.size() >= 32 && allActions.size() >= 32) {
            ActionCard hit = null;
            for (Action action : candidates(x, y, x, y)) {
                ActionCard card = cards.get(action.getId());
                if (card == null || card.getParent() != this || !getCardArea(card, hitCardArea).contains(x, y)) continue;
                if (hit == null || childRank(card) > childRank(hit)) hit = card;
            }
            return hit != null && checkLock && hit.getAction().isLocked() ? null : hit;
        }
        // 子 View 顺序就是绘制顺序（末尾在最上层），从后往前找即「最上面的卡优先」。
        // 不要每次事件都新建成表再按 indexOfChild 排序——卡片多时那是每事件的 O(N²logN) 开销，
        // 而 onInterceptTouchEvent 在「按下针脚拽线」这类手势里每个事件都会走到这里
        for (int i = getChildCount() - 1; i >= 0; i--) {
            View child = getChildAt(i);
            if (!(child instanceof ActionCard card) || !card.isEnabled()) continue;
            Action action = card.getAction();
            if (action == null || action.getPos() == null) continue;
            if (getCardArea(card, hitCardArea).contains(x, y)) {
                // 锁定的上层卡片也会遮挡下面的针脚。
                return checkLock && action.isLocked() ? null : card;
            }
        }
        return null;
    }

    // 搜索、日志、任务代码、方向跳转和保存分组按同一个动作 id 定位，只为目标建立原生编辑层。
    private ActionCard ensureFocusCard(String id) {
        Action action = actionById.get(id);
        if (action == null || action.getPos() == null || task == null) return cards.get(id);
        if (scale < BlueprintWindow.WIDGET_SCALE) setScaleValue(0.65f);
        ActionCard card = getActionCard(action);
        if (card == null) {
            removeQueuedAction(id);
            card = obtainCard(action, false);
            attachBatch(List.of(card));
            card.ensureWidgets();
        }
        if (card.getWidth() == 0) {
            card.measure(0, 0);
            card.layout(0, 0, card.getMeasuredWidth(), card.getMeasuredHeight());
            updateCardPos(card);
        }
        return card;
    }

    public void focusCard(String actionId) {
        focusCard(ensureFocusCard(actionId));
    }

    public void focusCard(ActionCard card) {
        if (card == null) return;
        if (scale < BlueprintWindow.WIDGET_SCALE) setScaleValue(0.65f);

        cleanSelectedCards();
        addSelectedCard(card);
        card.bringToFront();
        Action action = card.getAction();
        Point pos = action.getPos();
        float x = -pos.x * getScaleGridSize() + (getWidth() - card.getWidth() * scale) / 2f;
        float y = -pos.y * getScaleGridSize() + (getHeight() - card.getHeight() * scale) / 3f;
        // 走相机事务：动画期间只平移画布、不逐帧搬全部卡片，结束后再让目标卡闪一下
        animateOffsetTo(x, y, card::startFocusAnim);
    }

    public void addSelectedCard(Action action) {
        ActionCard card = getActionCard(action);
        if (card != null) addSelectedCard(card);
    }

    private void addSelectedCard(ActionCard card) {
        selectedCards.add(card);
        card.setSelected(true);
        refreshEditView();
    }

    public boolean removeSelectedCard(Action action) {
        ActionCard card = getActionCard(action);
        if (card != null) return removeSelectedCard(card);
        return false;
    }

    private boolean removeSelectedCard(ActionCard card) {
        boolean removed = selectedCards.remove(card);
        card.setSelected(false);
        refreshEditView();
        return removed;
    }

    public void cleanSelectedCards() {
        selectedCards.forEach(card -> card.setSelected(false));
        selectedCards.clear();
        refreshEditView();
    }

    private void refreshEditView() {
        // 框选等批量改选中时先不刷新，等整批改完再统一刷新
        if (batchSelecting) return;
        // 预建和已退出的画布不应访问当前页面或已经脱离的导航宿主。
        if (isAttachedToWindow()) BlueprintView.tryShowFloatingToolBar(!selectedCards.isEmpty());
        refreshSavedGroupViews();
    }

    public void refreshPinView() {
        for (var layer : new ArrayList<>(layers.values())) {
            if (renderer.resolve(getContext(), task, layer.action) != layer.stamp) refreshLayer(layer);
        }
        cards.forEach((id, card) -> card.getPinViews().forEach((pinId, pinView) -> {
            pinView.refreshCopyButton();
            // 坐标控件按当前屏幕重新解析像素（旋转后不能继续显示旧屏幕的值）
            pinView.refreshWidgetValue();
        }));
    }

    private RectF getCardArea(ActionCard card) {
        return getCardArea(card, new RectF());
    }

    // 复用输出矩形的版本：框选每帧要遍历全部卡片，别再逐卡分配
    private RectF getCardArea(ActionCard card, RectF out) {
        float gridSize = getScaleGridSize();
        Point cardPos = card.getAction().getPos();
        if (cardPos == null) {          // 绘制路径也会用到，别让脏数据把整帧绘制打崩
            out.setEmpty();
            return out;
        }
        // 拖动中的卡还带着不足一格的余量：框选/选中虚框要按它的视觉位置算，否则虚框落后卡片半格
        float restX = card.getDragRestX() * scale;
        float restY = card.getDragRestY() * scale;
        float cardX = cardPos.x * gridSize + restX;
        float cardY = cardPos.y * gridSize + restY;
        float cardWidth = card.getWidth() * scale;
        float cardHeight = card.getHeight() * scale;
        out.set(cardX, cardY, cardX + cardWidth, cardY + cardHeight);
        return out;
    }

    private RectF calculateCardsArea(Collection<ActionCard> cards) {
        List<PointF> points = new ArrayList<>();
        cards.forEach(card -> {
            RectF cardArea = getCardArea(card);
            points.add(new PointF(cardArea.left, cardArea.top));
            points.add(new PointF(cardArea.right, cardArea.bottom));
        });
        return DisplayUtil.getPointFsArea(points);
    }

    public float getScaleGridSize() {
        return gridSize * scale;
    }

    public float getGridSize() {
        return gridSize;
    }

    // 拖动开始时记录选中卡片的网格坐标
    private Map<String, Point> captureSelectedPositions() {
        Map<String, Point> positions = new LinkedHashMap<>();
        for (ActionCard card : selectedCards) {
            if (card == null || card.getAction() == null || card.getAction().getPos() == null) continue;
            positions.put(card.getAction().getId(), new Point(card.getAction().getPos()));
        }
        return positions;
    }

    // 一次拖动手势结束时对比坐标，有变化才记一条
    private void finishCardMove() {
        settleCardDragOffset();                 // 先把不足一格的视觉余量归零，卡片落到整格上
        Map<String, Point> before = dragStartPositions;
        dragStartPositions = null;
        if (before == null || undoManager == null || task == null) return;
        Map<String, Point> after = new LinkedHashMap<>();
        for (String id : before.keySet()) {
            Action action = task.getAction(id);
            if (action == null || action.getPos() == null) continue;
            after.put(id, new Point(action.getPos()));
        }
        if (!before.equals(after)) {
            undoManager.record(new MoveCardsCommand(this, task, before, after));
        }
    }

    // 缩放接管前提交卡片位移，取消尚未落下的连线预览。
    private void settleTouchForScale() {
        if (touchState == TouchState.TOUCH_DRAG_CARD) {
            finishCardMove();                       // 位移已经写进动作坐标，补一条撤销记录
        }
        dragStartPositions = null;
        clearLinkGesture();
    }

    // 取消、切任务和缩放接管时，不能留下延迟的长按或旧落点。
    private void clearLinkGesture() {
        movingLinkPin = null;
        dragOnPin = null;
        touchedPin = null;
        lastTouchedPin = null;
        selectedLinks.clear();
        touchState = TouchState.TOUCH_NONE;
        longTouchHandler.removeCallbacksAndMessages(null);
        doubleTouchHandler.removeCallbacksAndMessages(null);
        invalidate();
    }

    private Map<String, Map<String, String>> captureLinks(Collection<Pin> pins) {
        return PinLinkSnapshot.capture(task, pins);
    }

    private Map<String, Map<String, String>> captureLinks(Pin... pins) {
        List<Pin> list = new ArrayList<>();
        for (Pin pin : pins) {
            if (pin != null) list.add(pin);
        }
        return captureLinks(list);
    }

    // 对比操作前后的连线快照，有变化才记一条（先清后加由 LinkCommand 负责）
    private void recordLinkChange(Map<String, Map<String, String>> before,
                                  Collection<Pin> pins, String label) {
        if (before == null || undoManager == null || task == null) return;
        Map<String, Map<String, String>> after = captureLinks(pins);
        if (!before.equals(after)) {
            undoManager.record(new LinkCommand(task, before, after, label));
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        if (event.getPointerCount() > 1) return true;
        float x = event.getX();
        float y = event.getY();
        // 命中检测只在 DOWN 做一次：MOVE 复用按下时的卡片，避免每个事件都遍历全部卡片
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            PinView.commitActiveValueEdit();
            interceptCard = getActionCard(x - offsetX, y - offsetY, false);
        }
        if (!editable || isOverview()) return true;

        ActionCard card = interceptCard;
        if (card != null && card.isEmptyPosition(x - card.getX(), y - card.getY())) {
            return true;
        }
        return super.onInterceptTouchEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_CANCEL && !editors.hasToggle())
            editors.cancelPendingValue();
        if (editors.hasToggle() && event.getActionMasked() != MotionEvent.ACTION_DOWN) {
            var hit = event.getActionMasked() == MotionEvent.ACTION_UP
                    ? hitAt(event.getX() - offsetX, event.getY() - offsetY) : null;
            if (editors.toggle(event, hit)) {
                detector.onTouchEvent(event);
                return true;
            }
        }
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            scaleAllowedForStream = false;
            recycleVelocity();
            panVelocity = VelocityTracker.obtain();
            stopOffsetAnimation();
            commitCameraTransient();
            var hit = hitAt(event.getX() - offsetX, event.getY() - offsetY);
            editors.beforeDown(hit);
            cancelEdgeScroll();
            if (editors.toggle(event, hit)) {
                detector.onTouchEvent(event);
                PinView.commitActiveValueEdit();
                recycleVelocity();
                return true;
            }
            if (hit != null && hit.child() instanceof BlueprintRenderer.Layer layer) editLayer(layer);
            if (touchState == TouchState.TOUCH_SCALE) touchState = TouchState.TOUCH_NONE;
        } else if (event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
            recycleVelocity();
            scaleAllowedForStream = true;
            // 第二指接管时结束单指编辑。即使第一指按在子控件上，缩放识别器也会收到完整事件流。
            if (touchState != TouchState.TOUCH_SCALE) {
                settleTouchForScale();
                commitCameraTransient();
                touchState = TouchState.TOUCH_NONE;
            }
            cancelEdgeScroll();
            clearPressedState();
            requestDisallowInterceptTouchEvent(false);
        }
        if (panVelocity != null) panVelocity.addMovement(event);
        detector.onTouchEvent(event);
        boolean handled = super.dispatchTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL
                || !handled) recycleVelocity();
        return handled;
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (touchState == TouchState.TOUCH_SCALE) {
            longTouchHandler.removeCallbacksAndMessages(null);
            doubleTouchHandler.removeCallbacksAndMessages(null);
            return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN
                || (event.getActionMasked() == MotionEvent.ACTION_MOVE && event.getPointerCount() > 1)) return true;

        float gridSize = getScaleGridSize();
        float x = event.getX();
        float y = event.getY();
        float realX = x - offsetX;
        float realY = y - offsetY;

        // 被系统取消（来电/手势冲突）时画布还停在半路，必须把平移量归零并落到卡片上
        if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            cancelEdgeScroll();
            clearPressedState();
            commitCameraTransient();
            settleTouchForScale();
            return true;
        }

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                scaleAllowedForStream = true;
                // 点画布任意位置收起暂存面板
                if (savedGroupPanelOpen) {
                    savedGroupPanelOpen = false;
                    refreshSavedGroupViews();
                }
                if (onCanvasTouchListener != null) onCanvasTouchListener.run();
                startX = x;
                startY = y;
                realStartX = realX;
                realStartY = realY;

                lastX = x;
                lastY = y;
                dragTracker.start(realX, realY);
                touchX = x;
                touchY = y;

                touchState = TouchState.TOUCH_BACKGROUND;
                touchedCard = null;
                touchedPin = null;
                selectedLinks.clear();
                movingTouch = false;
                dragStartPositions = null;
                movingLinkPin = null;
                dragOnPin = null;

                longTouchHandler.removeCallbacksAndMessages(null);

                if (editable && !isOverview()) {
                    CachedPin cachedPin = findCachedPin(x, y);
                    if (cachedPin != null) {
                        if (cachedPin.isDragPin()) {
                            touchState = TouchState.TOUCH_PIN;
                            touchedPin = cachedPin.getTouchedPin();
                        } else {
                            touchState = TouchState.TOUCH_DRAG_LINK;
                            touchedPin = cachedPin.getTouchedPin();
                            selectedLinks.putAll(cachedPin.getSelectedLinks());
                        }
                        removeCachePin(cachedPin);
                    } else {
                        ActionCard card = getActionCard(realX, realY, true);
                        if (card != null) {
                            touchState = TouchState.TOUCH_CARD;
                            touchedCard = card;

                            card.bringToFront();
                            PinView pinView = card.getLinkAblePinView(x - card.getX(), y - card.getY());
                            if (pinView != null) {
                                touchState = TouchState.TOUCH_PIN;
                                touchedPin = pinView;
                            }
                        }
                    }
                }

                // 按下态高亮：按住卡片/针脚时先给一层视觉反馈，开始拖动或抬手立即撤掉
                pressedCard = touchedCard;
                pressedPin = touchState == TouchState.TOUCH_PIN ? touchedPin : null;

                switch (touchState) {
                    case TOUCH_BACKGROUND -> {
                        if (!editable || isOverview()) break;
                        longTouchHandler.postDelayed(() -> {
                            touchState = TouchState.TOUCH_SELECT_AREA;
                            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        }, LONG_TOUCH_TIME);
                    }

                    case TOUCH_PIN -> longTouchHandler.postDelayed(() -> {
                        clearPressedState();
                        Pin pin = touchedPin.getPin();
                        if (pin.isLinked()) {
                            touchState = TouchState.TOUCH_DRAG_LINK;
                            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                            selectedLinks.putAll(pin.getLinks());
                            movingLinkPin = pin;
                            invalidate();
                        }
                    }, LONG_TOUCH_TIME);
                }
            }
            case MotionEvent.ACTION_MOVE -> {
                touchX = x;
                touchY = y;
                // 起拖门槛用系统的触摸 slop（约 8dp），不要拿一整格当门槛：
                // 格子在高密度屏上是一整段（12dp≈42px），拿它当门槛会让卡片先「按住不动」再跳一格
                int touchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
                if (Math.abs(x - startX) > touchSlop || Math.abs(y - startY) > touchSlop) movingTouch = true;

                if (movingTouch) {
                    longTouchHandler.removeCallbacksAndMessages(null);
                    clearPressedState();        // 开始拖动后不再保留按下态

                    switch (touchState) {
                        case TOUCH_BACKGROUND -> touchState = TouchState.TOUCH_DRAG_BACKGROUND;
                        case TOUCH_CARD -> {
                            touchState = TouchState.TOUCH_DRAG_CARD;
                            if (!selectedCards.contains(touchedCard)) {
                                cleanSelectedCards();
                                addSelectedCard(touchedCard);
                            }
                            // 一次手势记一条：起点在真正开始拖动时取
                            if (dragStartPositions == null) dragStartPositions = captureSelectedPositions();
                            // 起步前已经走掉的那段 slop 不再补给卡片：拖动基准从这里重新算，卡片不跳
                            dragTracker.start(realX, realY);
                        }
                        case TOUCH_PIN -> {
                            touchState = TouchState.TOUCH_DRAG_PIN;
                            cleanSelectedCards();
                        }
                    }
                }

                // 边缘自动滚动只在真正拖动的状态里做：缩放/空态下会把画布无谓地滚走。
                // 指针停在边缘带里时按帧推进（见 edgeScrollTick），不再按 MOVE 事件固定位移
                updateEdgeScroll();

                switch (touchState) {
                    case TOUCH_DRAG_BACKGROUND -> {
                        // 拖拽期间不搬任何子 View：只累加偏移，dispatchDraw 里整体 translate 画布，
                        // 抬手指时再一次性把偏移落到卡片上。子卡 display list 全程命中缓存。
                        beginCameraTransient();
                        offsetX += x - lastX;
                        offsetY += y - lastY;
                        lastX = x;
                        lastY = y;
                        invalidate();
                    }

                    case TOUCH_SELECT_AREA -> updateSelectArea(x, y);

                    case TOUCH_DRAG_CARD -> moveSelectedCardsByPointer(x, y);

                    case TOUCH_DRAG_PIN, TOUCH_DRAG_LINK -> updateDragOnPin(x, y);
                }
            }

            case MotionEvent.ACTION_POINTER_UP -> {
                // 两指缩放到一指：把平移基准交还给剩下的那根手指，否则它会按缩放前的坐标算出一大段位移；
                // 缩放结束后剩余手指继续平移画布，手感与地图一致
                int remainIndex = -1;
                for (int i = 0; i < event.getPointerCount(); i++) {
                    if (i != event.getActionIndex()) {
                        remainIndex = i;
                        break;
                    }
                }
                if (event.getPointerCount() == 2 && remainIndex >= 0 && touchState == TouchState.TOUCH_NONE) {
                    startX = lastX = event.getX(remainIndex);
                    startY = lastY = event.getY(remainIndex);
                    touchX = lastX;
                    touchY = lastY;
                    realStartX = lastX - offsetX;
                    realStartY = lastY - offsetY;
                    dragTracker.start(realStartX, realStartY);
                    movingTouch = false;
                    touchState = TouchState.TOUCH_DRAG_BACKGROUND;
                }
            }

            case MotionEvent.ACTION_UP -> {
                cancelEdgeScroll();
                clearPressedState();
                longTouchHandler.removeCallbacksAndMessages(null);

                switch (touchState) {
                    case TOUCH_BACKGROUND -> {
                        cleanSelectedCards();
                        if (isOverview()) {
                            Action target;
                            if (usesOverviewRenderer()) {
                                target = overview.find(task, allActions, realX / scale, realY / scale);
                            } else {
                                ActionCard card = getActionCard(realX, realY, false);
                                target = card == null ? null : card.getAction();
                            }
                            if (target != null) focusCard(target.getId());
                        } else if (!focusCanvasLink(realX, realY)) openPreviewCard(x, y);
                    }

                    case TOUCH_DRAG_BACKGROUND -> {
                        if (!startFling()) commitCameraTransient();
                    }

                    case TOUCH_CARD -> {
                        if (!removeSelectedCard(touchedCard)) {
                            if (selectedCards.size() == 1) {
                                cleanSelectedCards();
                            }
                            addSelectedCard(touchedCard);
                        }
                    }

                    case TOUCH_PIN -> {
                        doubleTouchHandler.removeCallbacksAndMessages(null);
                        if (lastTouchedPin == touchedPin) {
                            Pin pin = touchedPin.getPin();
                            if (pin.isLinked()) {
                                Map<String, Map<String, String>> before = captureLinks(pin);
                                pin.clearLinks(task);
                                recordLinkChange(before, List.of(pin), "断开连线");
                            }
                            lastTouchedPin = null;
                        } else {
                            lastTouchedPin = touchedPin;
                            doubleTouchHandler.postDelayed(() -> {
                                if (lastTouchedPin != null) focusPinLink(lastTouchedPin);
                                lastTouchedPin = null;
                            }, LONG_TOUCH_TIME);
                        }
                    }

                    case TOUCH_DRAG_CARD -> finishCardMove();

                    case TOUCH_DRAG_PIN, TOUCH_DRAG_LINK -> {
                        boolean movingLink = touchState == TouchState.TOUCH_DRAG_LINK;
                        Pin sourcePin = touchedPin == null ? null : touchedPin.getPin();
                        List<Pin> involved = new ArrayList<>();
                        if (sourcePin != null) involved.add(sourcePin);

                        ActionCard card = cacheBoxArea.contains(x, y) ? null : getActionCard(realX, realY, false);
                        if (card != null) involved.addAll(card.getAction().getPins());

                        Map<String, Map<String, String>> before = captureLinks(involved);

                        if (cacheBoxArea.contains(x, y)) {
                            // 拖动到缓存面板上
                            addCachePin();
                        } else if (card != null) {
                            // 已有卡片只接到高亮的可见插槽，不回退到动作的第一根兼容针脚。
                            PinView target = linkTargetAt(card, x, y);
                            if (target != null) connectTo(target.getPin(), movingLinkPin);
                        } else {
                            showActionSelector();
                        }

                        recordLinkChange(before, involved, movingLink ? "移动连线" : "连线");
                        movingLinkPin = null;
                        dragOnPin = null;
                    }
                }
                // 惯性滑动沿用拖动的基准坐标，其他手势在这里统一收尾。
                if (panScroller.isFinished()) commitCameraTransient();
                touchState = TouchState.TOUCH_NONE;
                lastX = 0;
                lastY = 0;
            }
        }
        invalidate();
        return true;
    }

    // ===== 拖动中的边缘自动滚动 =====

    // 拖动状态下指针停在边缘带里：按帧推画布（越靠边越快），不依赖 MOVE 事件频率
    private void updateEdgeScroll() {
        if (!isEdgeScrollState(touchState) || (edgeScrollStepX() == 0 && edgeScrollStepY() == 0)) {
            cancelEdgeScroll();
            return;
        }
        if (edgeScrollScheduled) return;
        edgeScrollScheduled = true;
        postDelayed(edgeScrollRunnable, BlueprintEdgeScroll.INTERVAL_MS);
    }

    private void cancelEdgeScroll() {
        if (!edgeScrollScheduled) return;
        edgeScrollScheduled = false;
        removeCallbacks(edgeScrollRunnable);
    }

    private boolean isEdgeScrollState(TouchState state) {
        return state == TouchState.TOUCH_DRAG_CARD || state == TouchState.TOUCH_DRAG_PIN
                || state == TouchState.TOUCH_DRAG_LINK || state == TouchState.TOUCH_SELECT_AREA;
    }

    private float edgeScrollStepX() {
        return BlueprintEdgeScroll.step(touchX, getWidth(), DisplayUtil.dp2px(getContext(), BlueprintEdgeScroll.ZONE_DP),
                DisplayUtil.dp2px(getContext(), BlueprintEdgeScroll.MIN_STEP_DP), DisplayUtil.dp2px(getContext(), BlueprintEdgeScroll.MAX_STEP_DP));
    }

    private float edgeScrollStepY() {
        return BlueprintEdgeScroll.step(touchY, getHeight(), DisplayUtil.dp2px(getContext(), BlueprintEdgeScroll.ZONE_DP),
                DisplayUtil.dp2px(getContext(), BlueprintEdgeScroll.MIN_STEP_DP), DisplayUtil.dp2px(getContext(), BlueprintEdgeScroll.MAX_STEP_DP));
    }

    // 每帧推进一次：先推画布，再按当前拖动状态把结果落到卡片/框选上，下一帧到来前重新排队
    private void edgeScrollTick() {
        edgeScrollScheduled = false;
        if (!isEdgeScrollState(touchState)) return;

        float stepX = edgeScrollStepX();
        float stepY = edgeScrollStepY();
        if (stepX == 0 && stepY == 0) return;

        // 这里不走相机临时态：拖动中的命中检测与卡片坐标都要按新偏移立即生效，
        // 子 View 的批量重排交给下一帧的 scheduleCameraUpdate
        offsetX += stepX;
        offsetY += stepY;
        switch (touchState) {
            case TOUCH_DRAG_CARD -> moveSelectedCardsByPointer(touchX, touchY);
            case TOUCH_DRAG_PIN, TOUCH_DRAG_LINK -> updateDragOnPin(touchX, touchY);
            case TOUCH_SELECT_AREA -> updateSelectArea(touchX, touchY);
            default -> {
            }
        }
        scheduleCameraUpdate();

        edgeScrollScheduled = true;
        postDelayed(edgeScrollRunnable, BlueprintEdgeScroll.INTERVAL_MS);
    }

    // 框选：起点固定在按下位置，终点跟随指针（内容坐标）；批量改选中只刷新一次工具栏
    private void updateSelectArea(float x, float y) {
        batchSelecting = true;
        cleanSelectedCards();
        selectArea.set(realStartX, realStartY, x - offsetX, y - offsetY);
        selectArea.sort();
        boxHits.clear();
        for (Action action : candidates(selectArea.left, selectArea.top, selectArea.right, selectArea.bottom)) {
            if (action == null) continue;
            ActionCard card = cards.get(action.getId());
            var layer = layers.get(action.getId());
            if (layer != null) {
                Point pos = action.getPos();
                float l = pos.x * getScaleGridSize(), t = pos.y * getScaleGridSize();
                hotCardArea.set(l, t, l + layer.stamp.width() * scale, t + layer.stamp.height() * scale);
                if (RectF.intersects(selectArea, hotCardArea)) card = editLayer(layer);
            }
            if (card != null && getCardArea(card, hotCardArea).intersect(selectArea)) boxHits.add(card);
        }
        boxHits.sort(java.util.Comparator.comparingInt(this::childRank));
        for (ActionCard card : boxHits) addSelectedCard(card);
        boxHits.clear();
        batchSelecting = false;
        refreshEditView();
    }

    // 选中卡片按网格跟随指针：位移取整写进动作坐标，普通拖动与边缘滚动共用
    private void moveSelectedCardsByPointer(float x, float y) {
        // 指尖在屏幕坐标里的位置：内容坐标 × 缩放 + 偏移，与卡片位置的坐标系一致。
        // 换算交给 CardDragMath.Tracker：它按「屏幕格距 = 内容网格 × 缩放」折算整格与余量，
        // 拿未缩放的内容网格折算会让卡片以 scale 倍速跟手（默认 0.75 → 慢四分之一，越拖越落后）
        float targetX = x - offsetX;
        float targetY = y - offsetY;
        dragTracker.update(targetX, targetY, gridSize, scale);
        int dx = dragTracker.getDx();
        int dy = dragTracker.getDy();
        if (dx != 0 || dy != 0) {
            selectedCards.forEach(card -> {
                Action action = card.getAction();
                if (action.isLocked()) return;
                Point pos = action.getPos();
                if (dx != 0) pos.x += dx;
                if (dy != 0) pos.y += dy;
            });
        }

        // 视觉位置 = 整格位置 + 不足一格的余量（屏幕像素）：卡片贴着指尖连续走，
        // 不再「等满一格才跳一次」；数据坐标仍是整格，撤销/落盘只看整格
        dragRestX = dragTracker.getRestX();
        dragRestY = dragTracker.getRestY();
        // 锁定的卡不参与位移：余量也不能叠上去，否则它会在格上左右微晃
        selectedCards.forEach(card -> {
            if (card == null || card.getAction() == null || card.getAction().isLocked()) return;
            updateCardPos(card, dragRestX, dragRestY);
        });
    }

    // 拖动结束时把不足一格的视觉余量归零：数据位置已经是整格，卡片落回格心
    private void settleCardDragOffset() {
        if (dragRestX == 0f && dragRestY == 0f) return;
        dragRestX = 0f;
        dragRestY = 0f;
        for (ActionCard card : selectedCards) {
            if (card == null || card.getAction() == null || card.getAction().getPos() == null) continue;
            updateCardPos(card);
        }
    }

    // 拖动针脚时刷新落点针脚：命中可连线的针脚才高亮，换目标时给一次触感
    private void updateDragOnPin(float x, float y) {
        lastX = x;
        lastY = y;
        PinView tmpDragOnPin = dragOnPin;
        ActionCard card;
        if (layers.isEmpty() || !BlueprintEditorOverlay.CANVAS_INTERACTION) {
            card = getActionCard(x - offsetX, y - offsetY, false);
        } else {
            // 路过卡片主体不需要编辑器，只有兼容槽位才交给原生连线反馈与落点判断。
            var hit = hitAt(x - offsetX, y - offsetY);
            if (hit == null || hit.action().isLocked()) card = null;
            else if (hit.child() instanceof ActionCard current) card = current;
            else if (hit.part() == BlueprintHitTester.Part.SLOT && isTouchLinkablePin(touchState, hit.pin()))
                card = editLayer((BlueprintRenderer.Layer) hit.child());
            else card = null;
        }
        dragOnPin = card == null ? null : linkTargetAt(card, x, y);
        if (tmpDragOnPin != null && tmpDragOnPin.getCard() != card && touchedPin != null
                && tmpDragOnPin.getCard() != touchedPin.getCard() && editors.contains(tmpDragOnPin.getCard()))
            retireEditor(tmpDragOnPin.getCard());
        if (dragOnPin != null && dragOnPin != tmpDragOnPin) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        }
    }

    // 高亮与松手使用同一张最上层卡片、同一热区和同一兼容性判断。
    private PinView linkTargetAt(ActionCard card, float x, float y) {
        if (card.getAction().isLocked() || !card.isNeedDraw()) return null;
        PinView target = card.getLinkAblePinView(x - card.getX(), y - card.getY());
        if (target == null || target.getPin() == movingLinkPin) return null;
        return isTouchLinkablePin(touchState, target.getPin()) ? target : null;
    }

    public boolean isTouchLinkablePin(TouchState touchState, Pin pin) {
        if (!pin.linkAble(task)) return false;

        if (touchState == TouchState.TOUCH_DRAG_PIN) {
            if (touchedPin == null) return false;
            Pin touchPin = touchedPin.getPin();
            return pin.linkAble(touchPin);
        } else if (touchState == TouchState.TOUCH_DRAG_LINK) {
            if (selectedLinks.isEmpty()) return false;
            // 对端可能已离开视口，按任务数据逐个核对，避免只挪走部分分支。
            for (Map.Entry<String, String> entry : selectedLinks.entrySet()) {
                Action action = task.getAction(entry.getValue());
                if (action == null || !pin.linkAble(action.getPinById(entry.getKey()))) return false;
            }
            return true;
        }
        return false;
    }

    public Pin getTouchLinkblePin(TouchState touchState, Action action) {
        for (Pin pin : action.getPins()) {
            if (isTouchLinkablePin(touchState, pin)) {
                return pin;
            }
        }
        return null;
    }

    // 目标确定后在一次操作内换线，拖动期间保留两端的折叠行。
    private void connectTo(Pin target, Pin original) {
        if (selectedLinks.isEmpty()) {
            target.mutualAddLink(task, touchedPin.getPin());
        } else {
            if (original != null) original.clearLinks(task);
            target.addLinks(task, selectedLinks);
        }
        onPinsChanged(task.getAction(target.getOwnerId()));
        if (touchedPin != null) onPinsChanged(task.getAction(touchedPin.getPin().getOwnerId()));
        if (original != null) onPinsChanged(task.getAction(original.getOwnerId()));
    }

    private void showActionSelector() {
        TouchState touchState = this.touchState;
        Pin original = movingLinkPin;
        float lastX = this.lastX;
        float lastY = this.lastY;

        Pin pin = touchedPin.getPin();
        if (touchState == TouchState.TOUCH_DRAG_PIN) {
            pin = new Pin(pin.getValue(), 0, pin.isOut());
        } else {
            pin = new Pin(pin.getValue(), 0, !pin.isOut());
        }

        actionDialog = new SelectActionByPinDialog(getContext(), task, pin, action -> {
            ActionCard card = addCard(action);
            if (card != null) {
                // 同步类动作 addCard 可能换成副本，后续连线/定位必须用真正入卡的对象
                Action added = card.getAction();
                // 新卡与连线是两步：先记加卡，再单独记连线
                List<Pin> involved = new ArrayList<>(added.getPins());
                if (touchedPin != null) involved.add(touchedPin.getPin());
                Map<String, Map<String, String>> before = captureLinks(involved);
                // 仅从空白处选择新卡时，才按该动作的声明顺序自动接线。
                Pin target = getTouchLinkblePin(touchState, added);
                if (target != null) connectTo(target, original);
                recordLinkChange(before, involved, "连线");
                added.setPos((int) ((lastX - offsetX) / getScaleGridSize()), (int) ((lastY - offsetY) / getScaleGridSize()));
                updateCardPos(card);
            }
            if (actionDialog != null) actionDialog.dismiss();
        });
        actionDialog.show();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        loader.onLayoutReady();                 // 首次拿到尺寸后启动
        if (changed) {
            updateCardsPos();
        }
        // 注意：不要在这里调 refreshMaterializedWindow()。它内部 addView/removeView 会触发
        // requestLayout，从 onLayout 里调会形成「布局→物化/回收→再布局」死循环。
        // 视口窗口只在「加载就绪」与「平移/缩放结束」时刷新。
    }

    // 导出区域与还原用的现场
    private float captureScale, captureOffsetX, captureOffsetY;

    public static class CaptureContext {
        public float left, top;
        public int width, height;
    }

    /**
     * 准备导出：切到原始比例并算出整张图的区域。
     * 会改动卡片位置，必须在 UI 线程调用；之后用 {@link #drawCaptureBand} 在后台逐带绘制。
     */
    public CaptureContext prepareTaskCapture() {
        stopOffsetAnimation();
        commitCameraTransient();
        cleanSelectedCards();
        materializeAll();                      // 虚拟化：截图/导出需整张图，先把全部卡片物化
        // 导出在后台线程逐带绘制，连线列表必须在这里（UI 线程）定稿
        linkScene.rebuild(cards);
        capturing = true;                      // 整张图导出：连线不做视口裁剪

        captureScale = scale;
        captureOffsetX = offsetX;
        captureOffsetY = offsetY;

        // 还原为未缩放大小，按真实尺寸导出
        scale = 1;
        offsetX = 0;
        offsetY = 0;
        updateCardsPosForce();

        // 计算所有卡片的绘制区域，并并上连线的真实包围盒：
        // 连线是贝塞尔曲线，会弯出卡片范围，只按卡片包围盒留边仍会被裁
        RectF area = cards.isEmpty() ? new RectF() : calculateCardsArea(cards.values());
        for (var layer : layers.values()) {
            area.union(layer.getX(), layer.getY(), layer.getX() + layer.getWidth(), layer.getY() + layer.getHeight());
        }
        linkScene.includeBounds(area, gridSize);
        float padding = gridSize * 2;
        area.inset(-padding, -padding);

        // 这里不能把区域左上角再写进 offset：卡片坐标本身就在内容坐标系里，
        // 对齐交给 drawCaptureBand 的 translate，否则内容会整体偏一段、边缘被裁
        offsetX = 0;
        offsetY = 0;
        updateCardsPosForce();

        CaptureContext context = new CaptureContext();
        context.left = area.left;
        context.top = area.top;
        context.width = Math.max(1, (int) Math.ceil(area.width()));
        context.height = Math.max(1, (int) Math.ceil(area.height()));
        return context;
    }

    // 导出结束后恢复原来的缩放与偏移，必须在 UI 线程调用
    public void restoreTaskCapture() {
        capturing = false;
        scale = captureScale;
        offsetX = captureOffsetX;
        offsetY = captureOffsetY;
        updateCardsPos();
        if (usesOverviewRenderer()) releaseOverviewCards();
        // 导出期间为了整张图把全部卡片都物化了：收尾按视口窗口收回，避免截图后一窗上千张卡留在树上
        lastRefreshVp.setEmpty();
        refreshMaterializedWindow();
    }

    // 绘制其中一条横带
    public void drawCaptureBand(Canvas canvas, CaptureContext context, int bandTop) {
        canvas.drawColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorSurface));
        canvas.translate(-context.left, -(context.top + bandTop));
        dispatchDraw(canvas);
    }

    /**
     * 绘制背景网格：按 10 格一组分「细线 / 粗线 / 中心线」三档批量绘制，
     * 缩得过小时步长按 10 倍降级（LOD），避免每帧成千上万次 drawLine。
     *
     * @param canvas   画布
     * @param startX   内容原点在屏幕上的 X（相机 offset，含临时态平移）
     * @param startY   内容原点在屏幕上的 Y
     * @param gridSize 缩放后的网格步长
     */
    private void drawBackground(Canvas canvas, float startX, float startY, float gridSize) {
        int width = canvas.getWidth();
        int height = canvas.getHeight();
        if (gridSize <= 0 || width <= 0 || height <= 0) return;

        float minStep = DisplayUtil.dp2px(getContext(), BlueprintGrid.MIN_STEP_DP);
        int lod = BlueprintGrid.lodLevel(gridSize, minStep);
        float step = BlueprintGrid.step(gridSize, minStep);

        // 竖线数 + 横线数，各留一格余量；三档共用容量上限，不够时扩容复用
        int columns = (int) Math.ceil(width / step) + 3;
        int rows = (int) Math.ceil(height / step) + 3;
        int capacity = (columns + rows + 8) * 4;    // 上下各多留一格，避免边界多出一两条线时越界
        gridThinLines = ensureLines(gridThinLines, capacity);
        gridBigLines = ensureLines(gridBigLines, capacity);
        gridCenterLines = ensureLines(gridCenterLines, 16);

        int thinCount = 0, bigCount = 0, centerCount = 0;
        // 网格线锚定内容原点：屏幕位置 = 原点 + n * 步长，n == 0 是中心线，n % 10 == 0 是粗线
        int colMin = (int) Math.floor((0f - startX) / step) - 1;
        int colMax = (int) Math.ceil((width - startX) / step) + 1;
        for (int n = colMin; n <= colMax; n++) {
            float x = startX + n * step;
            if (n == 0) {
                gridCenterLines[centerCount++] = x;
                gridCenterLines[centerCount++] = 0;
                gridCenterLines[centerCount++] = x;
                gridCenterLines[centerCount++] = height;
            } else if (n % BlueprintGrid.BIG_EVERY == 0) {
                gridBigLines[bigCount++] = x;
                gridBigLines[bigCount++] = 0;
                gridBigLines[bigCount++] = x;
                gridBigLines[bigCount++] = height;
            } else {
                gridThinLines[thinCount++] = x;
                gridThinLines[thinCount++] = 0;
                gridThinLines[thinCount++] = x;
                gridThinLines[thinCount++] = height;
            }
        }

        int rowMin = (int) Math.floor((0f - startY) / step) - 1;
        int rowMax = (int) Math.ceil((height - startY) / step) + 1;
        for (int n = rowMin; n <= rowMax; n++) {
            float y = startY + n * step;
            if (n == 0) {
                gridCenterLines[centerCount++] = 0;
                gridCenterLines[centerCount++] = y;
                gridCenterLines[centerCount++] = width;
                gridCenterLines[centerCount++] = y;
            } else if (n % BlueprintGrid.BIG_EVERY == 0) {
                gridBigLines[bigCount++] = 0;
                gridBigLines[bigCount++] = y;
                gridBigLines[bigCount++] = width;
                gridBigLines[bigCount++] = y;
            } else {
                gridThinLines[thinCount++] = 0;
                gridThinLines[thinCount++] = y;
                gridThinLines[thinCount++] = width;
                gridThinLines[thinCount++] = y;
            }
        }

        // 三档各一次 drawLines：细线随 LOD 级数渐隐，粗线与中心线保持原样
        gridPaint.setStrokeWidth(BlueprintGrid.THIN_STROKE);
        gridPaint.setAlpha(BlueprintGrid.thinAlpha(lod));
        canvas.drawLines(gridThinLines, 0, thinCount, gridPaint);

        gridPaint.setStrokeWidth(BlueprintGrid.BIG_STROKE);
        gridPaint.setAlpha(BlueprintGrid.BASE_ALPHA);
        canvas.drawLines(gridBigLines, 0, bigCount, gridPaint);

        gridPaint.setStrokeWidth(BlueprintGrid.CENTER_STROKE);
        canvas.drawLines(gridCenterLines, 0, centerCount, gridPaint);

        // 还原默认状态，别给后面的绘制留脏状态
        gridPaint.setStrokeWidth(1);
    }

    // 网格缓冲区按需扩容：容量翻倍增长，避免每帧重新分配
    private static float[] ensureLines(float[] lines, int required) {
        if (lines.length >= required) return lines;
        int size = Math.max(required, lines.length * 2);
        return new float[size];
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        Trace.beginSection("scene.draw");                   // Step 0 打点：画布绘制
        // 两个网格步长：屏幕单位（背景/框选虚线用）与内容单位（连线路径与线宽用，不乘缩放）
        float scaledGrid = getScaleGridSize();
        float contentGrid = gridSize;
        drawBackground(canvas, offsetX, offsetY, scaledGrid);

        if (usesOverviewRenderer() && !capturing && task != null) {
            overview.draw(canvas, task, allActions, offsetX, offsetY, scale, getWidth(), getHeight());
            Trace.endSection();
            return;
        }

        // 画布的临时平移量：子 View 停在基准坐标，手势/动画期间只让这个量在变
        float panDx = cameraTransient ? offsetX - cameraBaseOffsetX : 0;
        float panDy = cameraTransient ? offsetY - cameraBaseOffsetY : 0;

        // 连线用内容坐标：content → screen = content × scale + offset（临时平移已经在 offset 里）
        if (capturing) {
            linkViewport.set(-CAPTURE_VIEWPORT, -CAPTURE_VIEWPORT, CAPTURE_VIEWPORT, CAPTURE_VIEWPORT);
        } else {
            float left = LinkGeometry.toContent(0, offsetX, 0, scale);
            float top = LinkGeometry.toContent(0, offsetY, 0, scale);
            float right = LinkGeometry.toContent(getWidth(), offsetX, 0, scale);
            float bottom = LinkGeometry.toContent(getHeight(), offsetY, 0, scale);
            linkViewport.set(left, top, right, bottom);
            // 线宽/圆角会溢出路径包围盒，留一格（内容单位）余量
            linkViewport.inset(-contentGrid, -contentGrid);
        }
        // 临时态只平移画布、不重排子 View：平移后进入可见区的卡必须在这里重新点亮，
        // 否则它还是 needDraw=false（空显示列表），滑到哪里都只剩连线
        if (!capturing) revealCardsInViewport(panDx, panDy);

        // 背景按屏幕坐标画完；连线按「当前 offset」的内容坐标画，子 View 按「临时态起点 + 画布平移量」画。
        // 注意：连线不能画在临时态平移里——那层平移是给停在起点的子 View 补的，
        // 连线自己已经用当前 offset 摆位，叠加两次会让滑动期间连线相对卡片多走一段（松手才对齐）。
        // 连线圆角用内容单位（= 网格），缩放只改画布矩阵，建一次就够
        if (linkCornerEffect == null) {
            linkCornerEffect = new CornerPathEffect(contentGrid * CardLayoutHelper.CORNER_GRID_COUNT / 2f);
        }
        // 连线场景：内容坐标 + 索引 + 同色合并；成员一变就重建（每帧不再遍历卡片/针脚/连线）
        ensureLinkScene();
        canvas.save();
        canvas.translate(offsetX, offsetY);
        canvas.scale(scale, scale);
        if (virtualize && !capturing && isLoaded()) {
            if (offscreenLinks == null) {
                offscreenLinks = new OffscreenLinks(gridSize, actionById, allActions, cards);
                for (var layer : layers.values()) offscreenLinks.mount(layer.action, true);
            }
            previewInk.setPathEffect(linkCornerEffect);
            offscreenLinks.draw(canvas, previewInk, linkViewport, task, overview, movingLinkPin);
        }
        linkScene.draw(canvas, linkPaint, contentGrid, linkViewport, selectedCards,
                linkCornerEffect, selectedLinkFilter, capturing, movingLinkPin);
        canvas.restore();
        if (!capturing && showPanPreviews()) drawPanPreviews(canvas, scaledGrid);

        // 临时态期间子 View 一个都不动，只有这个 translate 在变，父层不需要重录子卡 display list
        canvas.save();
        if (panDx != 0 || panDy != 0) canvas.translate(panDx, panDy);

        // 拖动针脚，要么连线，要么挪线（端点来自屏幕坐标，单独在屏幕坐标下画）
        if (touchedPin != null && (touchState == TouchState.TOUCH_DRAG_PIN || touchState == TouchState.TOUCH_DRAG_LINK)) {
            if (dragCornerGridSize != scaledGrid) {
                dragCornerGridSize = scaledGrid;
                dragCornerEffect = new CornerPathEffect(scaledGrid * CardLayoutHelper.CORNER_GRID_COUNT / 2f);
            }
            linkPaint.setPathEffect(dragCornerEffect);
            linkPaint.setColor(touchedPin == null ? colorCanvasForeground : touchedPin.getPinColor());
            // 临时线画在屏幕坐标里，线宽也得显式给：linkPaint 是共用的，没现成连线时
            // LinkScene 会提前返回、把线宽留在默认的 0（发丝线），拖出来的线会细得看不见
            linkPaint.setStrokeWidth(scaledGrid / 4f);

            if (dragOnPin != null) {
                Pin pin = dragOnPin.getPin();
                if (touchedPin.getPin().isSameClass(pin)) {
                    linkPaint.setShader(null);
                    linkPaint.setColor(touchedPin.getPinColor());
                } else {
                    // 拖拽中的临时线每帧端点都在变，不走缓存
                    PointF startPoint = touchedPin.getSlotPosInLayout(scale, linkStartTmp);
                    PointF endPoint = dragOnPin.getSlotPosInLayout(scale, linkEndTmp);
                    int c1 = touchedPin.getPinColor(), c2 = dragOnPin.getPinColor();
                    linkPaint.setShader(new LinearGradient(startPoint.x, startPoint.y, endPoint.x, endPoint.y, c1, c2, Shader.TileMode.CLAMP));
                    linkPaint.setColor(Color.WHITE);
                }
            }

            if (touchState == TouchState.TOUCH_DRAG_PIN) {
                canvas.drawPath(calculateLinkPath(touchedPin), linkPaint);
            } else {
                for (Map.Entry<String, String> entry : selectedLinks.entrySet()) {
                    String key = entry.getKey();
                    String value = entry.getValue();
                    ActionCard actionCard = cards.get(value);
                    if (actionCard != null) {
                        PinView pinView = actionCard.getPinView(key);
                        if (pinView != null) canvas.drawPath(calculateLinkPath(pinView), linkPaint);
                        continue;
                    }
                    // 分支另一端可能仍在自绘层。临时线位于子树平移之内，使用起点相机坐标。
                    var layer = layers.get(value);
                    LinkEndpoint endpoint = layer == null ? null : layer.slot(key);
                    if (endpoint == null) continue;
                    PointF point = endpoint.getSlotPosInContent(gridSize, linkEndTmp);
                    point.set(point.x * scale + (cameraTransient ? cameraBaseOffsetX : offsetX),
                            point.y * scale + (cameraTransient ? cameraBaseOffsetY : offsetY));
                    PointF tip = new PointF(lastX, lastY);
                    boolean out = endpoint.getPin().isOut();
                    canvas.drawPath(CardLayoutHelper.calculateLinkPath(getScaleGridSize(), out ? point : tip,
                            out ? tip : point, endpoint.getPin().isVertical()), linkPaint);
                }
            }
            linkPaint.setShader(null);
            linkPaint.setColorFilter(null);
        }

        if (!capturing && !layers.isEmpty() && (!cameraTransient || !panCoverageReady)) {
            BlueprintRenderer.prepareCoverage(this);
            panCoverageReady = cameraTransient;
        }
        super.dispatchDraw(canvas);
        canvas.restore();

        // 按下态高亮：画在卡片之上、框选虚框之下
        drawPressedState(canvas);

        // 框选
        if (touchState == TouchState.TOUCH_SELECT_AREA || !selectedCards.isEmpty()) {
            // 虚线 PathEffect 只随缩放（网格步长）变化，绘制路径里不再每帧 new
            if (selectEffectGridSize != scaledGrid) {
                selectEffectGridSize = scaledGrid;
                selectDashEffect = new DashPathEffect(new float[]{scaledGrid, scaledGrid}, 0);
                selectCornerEffect = new CornerPathEffect(scaledGrid * CardLayoutHelper.CORNER_GRID_COUNT / 2f);
                selectPathEffect = new ComposePathEffect(selectCornerEffect, selectDashEffect);
            }
            linkPaint.setPathEffect(selectPathEffect);
            linkPaint.setColor(colorSelection);
            // 虚框画在屏幕坐标里，线宽必须显式给：linkPaint 是共用的，画完连线时它停在「内容网格/4」，
            // 而任务里一条连线都没有时 LinkScene 会提前返回、线宽留在默认的 0，
            // 结果同一份代码在不同任务里画出来的虚框一会儿粗一会儿是发丝线
            linkPaint.setStrokeWidth(scaledGrid / 4f);
            if (touchState == TouchState.TOUCH_SELECT_AREA) {
                selectLinkArea.set(selectArea);
            } else {
                selectLinkArea.set(calculateCardsArea(selectedCards));
                selectLinkArea.left -= scaledGrid;
                selectLinkArea.top -= scaledGrid;
                selectLinkArea.right += scaledGrid;
                selectLinkArea.bottom += scaledGrid;
            }
            // 框选线的区域来自内容坐标（action.pos * 网格），offset 本身就是内容原点在屏幕上的位置；
            // 临时态期间卡片由 dispatchDraw 的 translate 平移，这段平移已经包含在 offset 里，
            // 再叠 panDx/panDy 会让虚框比卡片多走一段（滑动时虚框与卡片逐渐分离）
            selectLinkArea.offset(offsetX, offsetY);
            canvas.drawRect(selectLinkArea, linkPaint);
        }
        Trace.endSection();
    }

    private Path calculateLinkPath(PinView start, PinView end) {
        PointF startPoint = start.getSlotPosInLayout(scale);
        PointF endPoint = end.getSlotPosInLayout(scale);
        return CardLayoutHelper.calculateLinkPath(getScaleGridSize(), startPoint, endPoint, start.getPin().isVertical());
    }

    // 连线场景按需重建：卡片增删或连线变化才会标脏，纯平移/缩放不动它
    private void ensureLinkScene() {
        if (capturing) return;              // 导出在后台线程绘制，重建必须留在 UI 线程
        if (linkScene.isDirty()) linkScene.rebuild(cards);
    }

    /** 连线关系变了（连上/断开）：标脏，下一帧重建成新列表 */
    public void markLinkSceneDirty() {
        offscreenLinks = null;
        overview.invalidate();
        linkScene.markDirty();
        previewCoverage.setEmpty();
        invalidate();
    }

    // 按下态高亮：只覆盖当前按住的卡片与针脚热区，抬手/开始拖动立即清除
    private void drawPressedState(Canvas canvas) {
        if (pressedCard == null || pressedCard.getParent() != this) return;
        Action action = pressedCard.getAction();
        Point pos = action == null ? null : action.getPos();
        if (pos == null) return;

        float g = getScaleGridSize();
        float left = pos.x * g + offsetX;
        float top = pos.y * g + offsetY;
        pressedCardArea.set(left, top, left + pressedCard.getWidth() * scale, top + pressedCard.getHeight() * scale);
        float radius = pressedCard.getRadius() * scale;
        canvas.drawRoundRect(pressedCardArea, radius, radius, pressedCardPaint);

        if (pressedPin == null || pressedPin.getCard() != pressedCard) return;
        pressedCard.getPinHitArea(pressedPin, pressedPinArea);
        pressedPinArea.offset(left, top);
        canvas.drawRoundRect(pressedPinArea, radius, radius, pressedPinPaint);
    }

    // 清除按下态；状态没变就不重绘
    private void clearPressedState() {
        if (pressedCard == null && pressedPin == null) return;
        pressedCard = null;
        pressedPin = null;
        invalidate();
    }

    // 平移期间关阴影是性能取舍（投影合成是 RenderThread 的固定成本），但这个开关本身会让
    // 整屏在抬手那一帧发生一次「阴影集体出现」的变化，被看成闪。置 false 即阴影常驻，便于对比
    private static final boolean SHADOW_OFF_DURING_PAN = true;

    // 平移期间关闭可见卡片的硬件阴影，松手恢复；离屏卡本来就是透明且不绘制，直接跳过
    private void setCardsShadowEnabled(boolean enabled) {
        invalidateLayerCoverage();
        for (var layer : layers.values()) layer.setElevation(enabled ? 8f : 0f);
        for (ActionCard card : cards.values()) {
            if (card == null || !card.isNeedDraw()) continue;
            card.setShadowEnabled(enabled);
        }
    }

    private Path calculateLinkPath(PinView pinView) {
        PointF pos = pinView.getSlotPosInLayout(scale);
        if (pinView.getPin().isOut()) {
            return CardLayoutHelper.calculateLinkPath(getScaleGridSize(), pos, new PointF(lastX, lastY), pinView.getPin().isVertical());
        } else {
            return CardLayoutHelper.calculateLinkPath(getScaleGridSize(), new PointF(lastX, lastY), pos, pinView.getPin().isVertical());
        }
    }

    public void checkCards() {
        if (!Looper.getMainLooper().isCurrentThread()) return;
        if (checkCardsPending) return;                 // 合并连续请求，错误 Toast 只弹一次
        checkCardsPending = true;
        post(() -> {
            checkCardsPending = false;
            runCheckCards();
        });
    }

    // 只校验可见卡片：离屏卡要么还没物化，要么马上要被回收，校验它们纯属白花时间
    private void runCheckCards() {
        Trace.beginSection("scene.check");
        for (var layer : new ArrayList<>(layers.values())) {
            if (BlueprintRenderer.needsNotice(task, layer.action)) editLayer(layer);
        }
        int count = 0;
        for (ActionCard card : cards.values()) {
            if (card == null || !card.isNeedDraw()) continue;
            if (!card.check()) count++;
        }
        Trace.endSection();
        showCheckErrorTips(count);
    }

    // 卡片进入视口后补一次校验：按批合并到下一帧之后，避免快速平移时逐卡校验
    private void scheduleCheckCard(ActionCard card) {
        checkPendingCards.add(card);
        if (checkPendingScheduled) return;
        checkPendingScheduled = true;
        postDelayed(() -> {
            checkPendingScheduled = false;
            int count = 0;
            for (ActionCard pending : checkPendingCards) {
                if (pending == null || pending.getParent() != this || !pending.isNeedDraw()) continue;
                if (!pending.check()) count++;
            }
            checkPendingCards.clear();
            showCheckErrorTips(count);
        }, 300);
    }

    private void showCheckErrorTips(int errorCount) {
        if (errorCount <= 0) return;
        Toast.makeText(getContext(), getContext().getString(R.string.card_check_error_tips, errorCount), Toast.LENGTH_SHORT).show();
    }

    public void syncCards() {
        if (!Looper.getMainLooper().isCurrentThread()) return;
        if (syncCardsPending) return;                  // 连续 save 只跑一次
        syncCardsPending = true;
        post(() -> {
            syncCardsPending = false;
            runSyncCards();
        });
    }

    private void runSyncCards() {
        for (ActionCard card : cards.values()) {
            Action action = card.getAction();
            if (action instanceof SyncAction syncAction) {
                syncAction.sync(task);
                card.refreshCardInfo();
            }
        }
    }

    public void initCacheBoxArea(View areaView, ViewGroup cacheBox) {
        this.cacheBox = cacheBox;

        int[] viewLocation = new int[2];
        int[] layoutLocation = new int[2];

        areaView.getLocationInWindow(viewLocation);
        getLocationInWindow(layoutLocation);

        int x = viewLocation[0] - layoutLocation[0];
        int y = viewLocation[1] - layoutLocation[1];
        cacheBoxArea = new RectF(x, y, x + areaView.getWidth(), y + areaView.getHeight());
    }

    private CachedPin findCachedPin(float x, float y) {
        for (CachedPin cachedPin : cachedPins) {
            View slotDragBox = cachedPin.getPinView().getSlotDragBox();
            int[] pinLocation = new int[2];
            slotDragBox.getLocationInWindow(pinLocation);
            if (new RectF(pinLocation[0], pinLocation[1], pinLocation[0] + slotDragBox.getWidth(), pinLocation[1] + slotDragBox.getHeight()).contains(x, y)) {
                return cachedPin;
            }
        }
        return null;
    }

    private void addCachePin() {
        if (cachedPins.size() >= 4) return;
        if (movingLinkPin != null) movingLinkPin.clearLinks(task);

        PinCachedView pinView = new PinCachedView(getContext(), touchedPin.getPin());
        DisplayUtil.setViewHeight(pinView, (int) DisplayUtil.dp2px(getContext(), 102));
        CachedPin cachedPin = new CachedPin(pinView, touchedPin, selectedLinks);
        cachedPins.add(cachedPin);

        cacheBox.addView(pinView);
    }

    private void removeCachePin(CachedPin cachedPin) {
        cachedPins.remove(cachedPin);
        cacheBox.removeView(cachedPin.getPinView());
    }

    private void clearCachePins() {
        for (CachedPin cachedPin : cachedPins) {
            cacheBox.removeView(cachedPin.getPinView());
        }
        cachedPins.clear();
    }

    public Task getTask() {
        return task;
    }

    public float getScale() {
        return scale;
    }

    @Override protected void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (layers.isEmpty() && editors.count() == 0) return;
        Task current = task;
        // 避开配置分发中的子树遍历。只回收本次配置变化前的编辑器，切任务后丢弃回调。
        post(() -> {
            if (detached || current != task || capturing) return;
            editors.beforeDown(null);
            renderer.clear();
            refreshPinView();
            lastRefreshVp.setEmpty();
            refreshMaterializedWindow();
        });
    }

    public void setEditable(boolean editable) {
        if (!editable) editors.beforeDown(null);
        this.editable = editable;
    }

    public boolean isEditable() {
        return editable;
    }

    public void setUndoManager(BlueprintUndoManager undoManager) {
        this.undoManager = undoManager;
    }

    // 撤销/重做后统一刷新：模型已改，视图走现有 TaskSaver 监听链，再主动落盘
    public boolean undo() {
        if (!editable || undoManager == null) return false;
        PinView.commitActiveValueEdit();   // 先把手上的值编辑落成命令，避免撤销后 task.save 又记一条
        boolean done = undoManager.undo();
        if (done) afterHistoryChange();
        return done;
    }

    public boolean redo() {
        if (!editable || undoManager == null) return false;
        PinView.commitActiveValueEdit();
        boolean done = undoManager.redo();
        if (done) afterHistoryChange();
        return done;
    }

    private void afterHistoryChange() {
        if (task == null) return;
        // 离屏针脚没有控件监听，历史命令可能恢复两端都已回收的连接。
        offscreenLinks = null;
        overview.invalidate();
        updateCardsPos();
        invalidate();
        checkCards();
        task.save();
    }

    // ===== 撤销记录点 =====

    public void recordPinValue(Pin pin, PinBase before, PinBase after) {
        if (undoManager == null || task == null) return;
        undoManager.record(new PinValueCommand(task, pin, before, after));
    }

    public void recordPinAdded(Action action, int index, Pin pin) {
        if (undoManager == null || task == null) return;
        undoManager.record(PinAddRemoveCommand.added(task, action, index, pin));
    }

    public void recordPinsAdded(Action action, int startIndex, List<Pin> pins) {
        if (undoManager == null || task == null || pins.isEmpty()) return;
        undoManager.record(PinAddRemoveCommand.addedBatch(task, action, startIndex, pins));
    }

    // 删除可能连带移除成对/相邻针脚：按删除前顺序找出所有被移除的针脚一起记录
    public void recordPinsRemoved(Action action, List<Pin> beforePins, Map<String, Map<String, String>> links) {
        if (undoManager == null || task == null) return;
        Set<String> remain = new HashSet<>();
        for (Pin pin : action.getPins()) remain.add(pin.getId());
        List<PinAddRemoveCommand.RemovedPin> removed = new ArrayList<>();
        for (int i = 0; i < beforePins.size(); i++) {
            Pin pin = beforePins.get(i);
            if (pin == null || remain.contains(pin.getId())) continue;
            removed.add(new PinAddRemoveCommand.RemovedPin(i, pin, links.get(pin.getId())));
        }
        if (removed.isEmpty()) return;
        undoManager.record(PinAddRemoveCommand.removed(task, action, removed));
    }

    public void recordPinReorder(Action action, List<Pin> before, List<Pin> after) {
        if (undoManager == null || task == null) return;
        undoManager.record(new PinReorderCommand(this, task, action, before, after));
    }

    public void recordActionLock(List<Action> actions, List<Boolean> beforeValues) {
        if (undoManager == null || task == null || actions == null || actions.isEmpty()) return;
        List<Action> valid = new ArrayList<>();
        List<Object> before = new ArrayList<>();
        List<Object> after = new ArrayList<>();
        for (int i = 0; i < actions.size(); i++) {
            Action action = actions.get(i);
            if (action == null) continue;
            boolean beforeValue = i < beforeValues.size() && Boolean.TRUE.equals(beforeValues.get(i));
            if (beforeValue == action.isLocked()) continue;
            valid.add(action);
            before.add(beforeValue);
            after.add(action.isLocked());
        }
        if (valid.isEmpty()) return;
        undoManager.record(new PropertyCommand(this, task, PropertyCommand.Field.LOCKED, valid, before, after));
    }

    public void recordActionExpand(Action action, Action.ExpandType before) {
        if (undoManager == null || task == null || action == null || before == action.getExpandType()) return;
        undoManager.record(new PropertyCommand(this, task, PropertyCommand.Field.EXPAND_TYPE,
                List.of(action), List.of(before), List.of(action.getExpandType())));
    }

    public void recordActionDescription(Action action, String before) {
        if (undoManager == null || task == null || action == null) return;
        if (Objects.equals(before, action.getDescription())) return;
        undoManager.record(new PropertyCommand(this, task, PropertyCommand.Field.DESCRIPTION,
                List.of(action), java.util.Collections.singletonList(before),
                java.util.Collections.singletonList(action.getDescription())));
    }

    public void recordShowTextSize(ShowTextAction action, Point before) {
        if (undoManager == null || task == null || action == null || before == null) return;
        Point after = action.getSize();
        if (after == null || before.equals(after)) return;
        undoManager.record(new PropertyCommand(this, task, PropertyCommand.Field.SHOW_TEXT_SIZE,
                List.of(action), List.of(new Point(before)), List.of(new Point(after))));
    }

    // 全部动作坐标快照（自动排列用）
    public Map<String, Point> capturePositions() {
        Map<String, Point> positions = new LinkedHashMap<>();
        if (task == null) return positions;
        for (Action action : task.getActions()) {
            if (action == null || action.getPos() == null) continue;
            positions.put(action.getId(), new Point(action.getPos()));
        }
        return positions;
    }

    public void recordArrange(Map<String, Point> before) {
        if (undoManager == null || task == null || before == null) return;
        Map<String, Point> after = capturePositions();
        if (before.equals(after)) return;
        undoManager.record(new ArrangeCommand(this, task, before, after));
    }

    // 整体排列改变了离屏卡片的位置，需要按当前视口重新选择要物化的卡片。
    public void refreshArrangedCards() {
        if (cardIndex != null) {
            for (Action action : allActions) updateSpatialBounds(action);
        }
        overview.invalidate();
        lastRefreshVp.setEmpty();
        previewCoverage.setEmpty();
        updateCardsPos();
        if (!cameraTransient) refreshMaterializedWindow();
        invalidate();
    }

    // 撤销加卡：模型与视图一起移除；命令内部复用，不重建对象
    public void removeActionForUndo(Action action) {
        if (action == null || task == null) return;
        String id = action.getId();
        if (task.getAction(id) == action) {
            action.getPins().forEach(pin -> pin.clearLinks(task));
            task.removeAction(id);
        }
        allActions.removeIf(a -> a != null && id.equals(a.getId()));
        removeLayer(id);
        Action removed = actionById.remove(id);
        if (removed != null && cardIndex != null) cardIndex.remove(removed);
        if (removed != null && offscreenLinks != null) offscreenLinks.remove(removed);
        previewCoverage.setEmpty();
        overview.invalidate();
        removeQueuedAction(id);
        cardPool.remove(id);
        ActionCard card = cards.remove(id);
        if (card != null) {
            selectedCards.remove(card);
            removeView(card);
            card.setAlpha(1f);
        }

        pruneSavedGroupsOnCardRemoved(id);
        if (card != null) refreshEditView();
    }

    // 重做加卡：必须加回命令记录的原对象（后续连线/属性命令都按这个对象的 id 引用），
    // 同时保留唯一卡与同步检查
    public ActionCard redoAddAction(Action action) {
        if (action == null || task == null) return null;
        if (task.getAction(action.getId()) != null) return null;
        if (action.hasFlag(Action.SINGLE_IN_TASK) && !task.getActions(action.getClass()).isEmpty()) {
            Toast.makeText(getContext(), R.string.blueprint_undo_single_conflict, Toast.LENGTH_SHORT).show();
            return null;
        }
        if (action instanceof SyncAction syncAction) syncAction.sync(task);
        task.addAction(action);
        if (!allActions.contains(action)) allActions.add(action);
        actionById.put(action.getId(), action);
        updateSpatialBounds(action);
        overview.invalidate();
        if (virtualize && !isActionInViewport(action)) return null;
        ActionCard card = newCard(action);
        cards.put(action.getId(), card);
        addView(card);
        updateCardPos(card);
        return card;
    }

    // 撤销删卡：先按原对象加回任务，视口内再建视图；唯一卡冲突时跳过
    public boolean restoreAction(Action action) {
        if (action == null || task == null) return false;
        finishRemoval(action.getId());
        if (task.getAction(action.getId()) != null) return false;
        if (action.hasFlag(Action.SINGLE_IN_TASK) && !task.getActions(action.getClass()).isEmpty()) {
            Toast.makeText(getContext(), R.string.blueprint_undo_single_conflict, Toast.LENGTH_SHORT).show();
            return false;
        }
        task.addAction(action);
        if (!allActions.contains(action)) allActions.add(action);
        actionById.put(action.getId(), action);
        updateSpatialBounds(action);
        overview.invalidate();
        if (!virtualize || isActionInViewport(action)) {
            ActionCard card = factory.create(getContext(), task, action);
            cards.put(action.getId(), card);
            addView(card);
            updateCardPos(card);
            // 撤销恢复不走淡入：动画与后续 updateCardsPos 的 alpha 管理竞争会出现长时间透明的卡
            card.setAlpha(1f);
        }
        return true;
    }

    // 针脚顺序变化后整卡重建视图：各动态针脚卡片的适配器顺序由 action.pins 驱动
    public void rebuildCardView(Action action) {
        if (action == null || task == null) return;
        String id = action.getId();
        ActionCard old = cards.remove(id);
        boolean selected = old != null && selectedCards.remove(old);
        if (old != null) {
            old.animate().cancel();
            removeView(old);
        }
        // 虚拟化下未物化的卡片不用处理，进入视口时会按新顺序重建
        if (old == null && virtualize) return;
        ActionCard card = factory.create(getContext(), task, action);
        cards.put(id, card);
        addView(card);
        updateCardPos(card);

        if (selected) {
            card.setSelected(true);
            selectedCards.add(card);
        }
        if (card instanceof ShowTextActionCard && indexOfChild(card) != getChildCount() - 1) {
            card.bringToFront();
        }
        if (selected) refreshEditView();
        invalidate();
    }

    private boolean isActionInViewport(Action action) {
        if (getWidth() <= 0 || getHeight() <= 0) return true;
        Point pos = action.getPos();
        if (pos == null) return true;
        float g = getScaleGridSize();
        RectF area = new RectF(pos.x * g, pos.y * g, pos.x * g + 3 * g, pos.y * g + 2 * g);
        RectF viewport = new RectF(-offsetX, -offsetY, getWidth() - offsetX, getHeight() - offsetY);
        return RectF.intersects(viewport, area);
    }

    public boolean isLoaded() {
        return loader.isReady() || restored;
    }

    public void whenLoaded(Runnable r) {
        if (restored) r.run();
        else loader.whenLoaded(r);
    }

    public void focusCardWhenReady(String actionId) {
        if (restored) {
            focusCard(actionId);
            return;
        }
        loader.prioritize(actionId);                        // 目标卡插队
        loader.whenLoaded(() -> focusCard(actionId));       // 就绪后定位，取代 postDelayed(100)
    }

    public List<Action> getSelectedActions() {
        List<Action> actions = new ArrayList<>();
        for (ActionCard card : selectedCards) {
            actions.add(card.getAction());
        }
        return actions;
    }

    public List<Action> getSelectedActionsCopy() {
        Map<String, Action> actionMap = new HashMap<>();
        Map<String, Action> copiedActionMap = new LinkedHashMap<>();
        List<ActionCard> selection = new ArrayList<>(selectedCards);
        selection.sort(java.util.Comparator.comparingInt(this::childRank));

        for (ActionCard card : selection) {
            Action action = card.getAction();
            actionMap.put(action.getId(), action);
            Action copiedAction = action.newCopy();
            copiedActionMap.put(copiedAction.getUid(), copiedAction);
        }

        for (ActionCard card : selection) {
            Action action = card.getAction();
            Action copiedAction = copiedActionMap.get(action.getUid());
            if (copiedAction == null) continue;
            for (Pin pin : action.getPins()) {
                if (!pin.isLinked()) continue;
                Pin copiedPin = copiedAction.getPinByUid(pin.getUid());
                if (copiedPin == null) continue;
                for (Map.Entry<String, String> entry : pin.getLinks().entrySet()) {
                    String pinId = entry.getKey();
                    String actionId = entry.getValue();
                    Action linkedAction = actionMap.get(actionId);
                    if (linkedAction == null) continue;
                    Pin linkedPin = linkedAction.getPinById(pinId);
                    if (linkedPin == null) continue;
                    Action linkedCopiedAction = copiedActionMap.get(linkedAction.getUid());
                    if (linkedCopiedAction == null) continue;
                    Pin linkedCopiedPin = linkedCopiedAction.getPinByUid(linkedPin.getUid());
                    if (linkedCopiedPin == null) continue;
                    copiedPin.directAddLink(linkedCopiedPin);
                    linkedCopiedPin.directAddLink(copiedPin);
                }
            }
        }

        List<Action> actions = new ArrayList<>();
        for (Action action : copiedActionMap.values()) {
            action.setUid(UUID.randomUUID().toString());
            actions.add(action);
        }
        return actions;
    }

    @Override
    public void onCreate(Task task) {

    }

    @Override
    public void onUpdate(Task task) {
        syncCards();
        checkCards();
    }

    @Override
    public void onRemove(Task task) {
        checkCards();
    }

    @Override
    public void onCreate(Variable var) {

    }

    @Override
    public void onUpdate(Variable var) {
        syncCards();
    }

    @Override
    public void onRemove(Variable var) {
        checkCards();
    }

    private static class TaskEditLayoutInfo {
        private static final float DEFAULT_OFFSET = DisplayUtil.dp2px(MainApplication.getInstance(), 5 * GRID_DP_SIZE);
        private float scale = 0.75f;
        private float offsetX = DEFAULT_OFFSET;
        private float offsetY = DEFAULT_OFFSET;

        public float getScale() {
            return scale;
        }

        public void setScale(float scale) {
            this.scale = scale;
        }

        public float getOffsetX() {
            return offsetX;
        }

        public void setOffsetX(float offsetX) {
            this.offsetX = offsetX;
        }

        public float getOffsetY() {
            return offsetY;
        }

        public void setOffsetY(float offsetY) {
            this.offsetY = offsetY;
        }
    }

    private static class CachedPin {
        private final PinCachedView pinView;
        private final PinView touchedPin;
        private final Map<String, String> selectedLinks = new HashMap<>();

        public CachedPin(PinCachedView pinView, PinView touchedPin, Map<String, String> selectedLinks) {
            this.pinView = pinView;
            this.touchedPin = touchedPin;
            if (selectedLinks != null) this.selectedLinks.putAll(selectedLinks);
        }

        public PinCachedView getPinView() {
            return pinView;
        }

        public PinView getTouchedPin() {
            return touchedPin;
        }

        public Map<String, String> getSelectedLinks() {
            return selectedLinks;
        }

        public boolean isDragPin() {
            return selectedLinks.isEmpty();
        }
    }
}
