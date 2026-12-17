package top.bogey.touch_tool.ui.blueprint.card;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.RectF;
import android.view.ViewGroup;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;

import androidx.annotation.NonNull;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.textview.MaterialTextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.ActionListener;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.BlueprintCardColors;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;
import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutEngine;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.thread.BranchMonitor;
import android.view.View;
import top.bogey.touch_tool.ui.blueprint.widget.BlueprintIconButton;

public abstract class ActionCard extends MaterialCardView implements ActionListener {
    protected final Task task;
    protected final Action action;

    protected final Map<String, PinView> pinViews = new HashMap<>();
    private boolean needDelete = false;
    private boolean needDraw = true;
    // 懒建值控件：由 CardFactory 建卡前设置一次，构造期间读进本卡字段；
    // 卡片挂载与值控件加载分别由画布按帧调度
    private static boolean nextLazyWidgets = false;
    private final boolean lazyWidgets;
    private boolean compact;
    private boolean widgetsEnsured;        // 值控件已补齐，之后新增的针脚直接建
    // 一次针脚拖动排序的手势起点：拖动开始时抓整份针脚顺序
    private List<Pin> pinReorderBefore;
    private boolean shadowEnabled = true;   // 平移期由外层统一关闭

    private boolean savedGroupHighlight = false;
    private final Paint savedGroupBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    // 针脚热区复用的临时矩形，避免每次命中检测都 new RectF
    private final RectF pinHitArea = new RectF();
    private final RectF emptyCheckArea = new RectF();

    // 「运行中 N」角标：按动作 id 订阅运行态，右上角画一个小圆标
    private final Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int runningCount = 0;
    private BranchMonitor.Listener branchListener;

    private MaterialTextView posView;
    private String lastPosText;             // 坐标文本缓存：平移时内容不变，避免每帧 setText 分配
    private static final float SHADOW_ELEVATION = 8f;   // 默认阴影高度，平移期临时置 0

    // 拖动中不足一格的视觉余量（内容坐标，未乘缩放）：数据位置只写整格，卡片视图位置额外叠这段余量。
    // 连线端点与选中虚框按「数据位置」换算，必须把这段余量一起算进去，否则拖动时它们会落在格上、
    // 和卡片分离。非拖动状态恒为 0。
    private float dragRestX, dragRestY;

    // 表面/描边/选中色只解析一次缓存字段，选中/取消选中复用，避免反复走 getAttrColor
    private final BlueprintCardColors colors;

    public ActionCard(Context context, Task task, Action action) {
        super(context);
        this.task = task;
        this.action = action;
        // 建卡前由 CardFactory 设置：视口外预取的卡片先不建值控件
        lazyWidgets = nextLazyWidgets;
        widgetsEnsured = !lazyWidgets;

        colors = BlueprintCardColors.resolve(context);
        setCardBackgroundColor(colors.surface());
        setStrokeColor(colors.stroke());
        setStrokeWidth((int) DisplayUtil.dp2px(context, 1));
        setRadius(DisplayUtil.dp2px(context, 16));
        setElevation(SHADOW_ELEVATION);
        setPivotX(0);
        setPivotY(0);

        ViewGroup.LayoutParams params = getLayoutParams();
        if (params == null) params = new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        setLayoutParams(params);

        init();

        badgeBgPaint.setColor(DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorTertiary));
        badgeTextPaint.setColor(DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorOnTertiary));
        badgeTextPaint.setTextAlign(Paint.Align.CENTER);
        badgeTextPaint.setTextSize(DisplayUtil.dp2px(context, 9));
        badgeTextPaint.setFakeBoldText(true);

        action.getPins().forEach(this::addPinView);
        action.addListener(this);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // 会话缓存场景恢复时会重新挂载，需把 action 监听补上（Set 去重，重复添加无害）
        action.addListener(this);
        if (branchListener != null) return;
        branchListener = (actionId, count) -> {
            if (!action.getId().equals(actionId)) return;
            // 回调可能来自分支线程，切回 UI 线程再改状态；以回读到的计数为准，避免多次回调乱序
            post(() -> {
                int current = BranchMonitor.getRunning(action.getId());
                if (runningCount == current) return;
                runningCount = current;
                invalidate();
            });
        };
        BranchMonitor.addListener(branchListener);
        runningCount = BranchMonitor.getRunning(action.getId());
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        action.removeListener(this);
        if (branchListener != null) {
            BranchMonitor.removeListener(branchListener);
            branchListener = null;
        }
    }

    public abstract void init();

    public abstract void refreshCardInfo();

    public abstract void refreshCardLockState();

    protected void initCardInfo(ShapeableImageView icon, MaterialTextView title, MaterialTextView des) {
        if (icon != null) {
            ActionInfo info = ActionInfo.getActionInfo(action.getType());
            if (info != null) icon.setImageResource(info.getIcon());
        }

        if (title != null) {
            title.setText(action.getTitle());
            title.setTextColor(colors.primary());
        }

        if (des != null) {
            des.setText(action.getDescription());
            des.setVisibility((action.getDescription() == null || action.getDescription().isEmpty()) ? GONE : VISIBLE);
        }
    }

    protected void initEditDesc(BlueprintIconButton button, MaterialTextView des) {
        button.setOnClickListener(v -> {
            String before = action.getDescription();
            AppUtil.showEditDialog(getContext(), R.string.action_add_des, before, result -> {
                action.setDescription(result);
                des.setText(result);
                des.setVisibility((result == null || result.isEmpty()) ? GONE : VISIBLE);
                CardLayoutView layout = cardLayoutView();
                if (layout != null) layout.recordActionDescription(action, before);
            });
        });
    }

    protected void initDelete(BlueprintIconButton button) {
        button.setOnClickListener(v -> {
            if (needDelete) {
                ((CardLayoutView) getParent()).removeCard(this);
            } else {
                button.setChecked(true);
                button.setContentDescription(getContext().getString(R.string.control_confirm_delete));
                needDelete = true;
                postDelayed(() -> {
                    button.setChecked(false);
                    button.setContentDescription(getContext().getString(R.string.control_remove_card));
                    needDelete = false;
                }, 1500);
            }
        });
    }

    protected void initCopy(BlueprintIconButton button) {
        button.setOnClickListener(v -> {
            Action copy = action.newCopy();
            copy.setUid(UUID.randomUUID().toString());
            ((CardLayoutView) getParent()).addCard(copy);
        });
    }

    protected void initLock(BlueprintIconButton button) {
        button.setIconResource(action.isLocked() ? R.drawable.icon_lock : R.drawable.icon_lock_open);
        button.setChecked(action.isLocked());
        button.setContentDescription(getContext().getString(action.isLocked() ? R.string.control_unlock_card : R.string.control_lock_card));

        button.setOnClickListener(v -> {
            boolean before = action.isLocked();
            action.setLocked(!before);
            button.setIconResource(action.isLocked() ? R.drawable.icon_lock : R.drawable.icon_lock_open);
            button.setChecked(action.isLocked());
            button.setContentDescription(getContext().getString(action.isLocked() ? R.string.control_unlock_card : R.string.control_lock_card));
            CardLayoutView layout = cardLayoutView();
            if (layout != null) layout.recordActionLock(List.of(action), List.of(before));
        });
    }

    // 展开有三档，图标与读屏提示始终取同一档。
    private void updateExpandButton(BlueprintIconButton button) {
        button.setIconResource(switch (action.getExpandType()) {
            case NONE -> R.drawable.icon_visibility_off;
            case HALF -> R.drawable.icon_symptoms;
            case FULL -> R.drawable.icon_visibility;
        });
        button.setContentDescription(getContext().getString(switch (action.getExpandType()) {
            case NONE -> R.string.control_card_none;
            case HALF -> R.string.control_card_half;
            case FULL -> R.string.control_card_full;
        }));
    }

    protected void initExpand(BlueprintIconButton button) {
        setExpandType(action.getExpandType());
        updateExpandButton(button);
        button.setOnClickListener(v -> {
            Action.ExpandType before = action.getExpandType();
            expand();
            updateExpandButton(button);
            CardLayoutView layout = cardLayoutView();
            if (layout != null) layout.recordActionExpand(action, before);
        });
    }

    protected void initPosView(MaterialTextView posView) {
        this.posView = posView;
    }

    public abstract boolean check();

    // 卡片所在的画布；创建/回收期间可能为空
    protected CardLayoutView cardLayoutView() {
        return getParent() instanceof CardLayoutView layout ? layout : null;
    }

    public void addPin(Pin pin) {
        addPin(action.getPins().size(), pin);
    }

    public void addPin(Pin flag, Pin pin) {
        int index = action.getPins().indexOf(flag);
        if (index < 0) return;
        addPin(index, pin);
    }

    public void addPinView(Pin pin) {
        addPinView(pin, 0);
    }

    /**
     * @param offset 添加到列表中的位置
     */
    public void addPin(Pin pin, int offset) {
        addPin(action.getPins().size() - offset, pin);
    }

    // 动态针脚加卡：记录原对象与下标，撤销用 addPin(index, 原对象) 加回
    public void addPin(int index, Pin pin) {
        int beforeSize = action.getPins().size();
        action.addPin(index, pin);
        if (action.getPins().size() == beforeSize) return;
        int actualIndex = action.getPins().indexOf(pin);
        if (actualIndex < 0) return;
        CardLayoutView layout = cardLayoutView();
        if (layout != null) layout.recordPinAdded(action, actualIndex, pin);
    }

    // 一次添加多个针脚（如输入配置的输入+输出对）合并成一条命令
    public void addPins(List<Pin> pins) {
        addPins(null, pins);
    }

    // 一次添加的整行共用一个插入点和一次历史，键值对、位置与时长始终成组恢复。
    public void addPins(Pin before, List<Pin> pins) {
        if (pins == null || pins.isEmpty()) return;
        int startIndex = before == null ? action.getPins().size() : action.getPins().indexOf(before);
        if (startIndex < 0) return;
        List<Pin> added = new ArrayList<>();
        for (Pin pin : pins) {
            int beforeSize = action.getPins().size();
            action.addPin(startIndex + added.size(), pin);
            if (action.getPins().size() > beforeSize) added.add(pin);
        }
        if (added.isEmpty()) return;
        CardLayoutView layout = cardLayoutView();
        if (layout != null) layout.recordPinsAdded(action, startIndex, added);
    }

    /**
     * @param offset 添加到上下左右各区域得偏移，不是添加到列表中的位置
     */
    public abstract void addPinView(Pin pin, int offset);

    public void removePin(Pin pin) {
        int index = action.getPins().indexOf(pin);
        if (index < 0) return;
        // 删除前抓整份针脚顺序与连线：部分动作（输入配置、字典）会连带删除成对针脚
        List<Pin> beforePins = new ArrayList<>(action.getPins());
        Map<String, Map<String, String>> links = new HashMap<>();
        for (Pin beforePin : beforePins) {
            links.put(beforePin.getId(), new HashMap<>(beforePin.getLinks()));
        }
        action.removePin(task, pin);
        CardLayoutView layout = cardLayoutView();
        if (layout != null) layout.recordPinsRemoved(action, beforePins, links);
    }

    // ===== 针脚拖动排序的撤销边界 =====

    public void beginPinReorder() {
        if (pinReorderBefore == null) pinReorderBefore = new ArrayList<>(action.getPins());
    }

    public void commitPinReorder() {
        List<Pin> before = pinReorderBefore;
        pinReorderBefore = null;
        if (before == null) return;
        List<Pin> after = new ArrayList<>(action.getPins());
        if (before.equals(after)) return;
        CardLayoutView layout = cardLayoutView();
        if (layout != null) layout.recordPinReorder(action, before, after);
    }

    public void recordPinValue(Pin pin, PinBase before, PinBase after) {
        CardLayoutView layout = cardLayoutView();
        if (layout != null) layout.recordPinValue(pin, before, after);
    }

    public void removePinView(Pin pin) {
        PinView view = pinViews.remove(pin.getId());
        // 同一帧增删时列表尚未挂载新行，不能依赖 detach 释放监听。
        if (view != null) {
            pin.removeListener(view);
            if (view.getParent() instanceof ViewGroup group) group.removeView(view);
        }
        notifyLinkSceneChanged();
    }

    // 针脚视图增删会改变「可画连线」的集合：让画布重建成新连线列表
    private void notifyLinkSceneChanged() {
        CardLayoutView layout = cardLayoutView();
        if (layout != null) layout.onPinsChanged(action);
    }

    @SuppressLint("SetTextI18n")
    public void updateCardPos(float x, float y) {
        setX(x);
        setY(y);
        if (posView != null) {
            String text = action.getPos().x + "," + action.getPos().y;
            if (!text.equals(lastPosText)) {
                lastPosText = text;
                posView.setText(text);
            }
        }
    }

    // 拖动中的视觉余量（内容坐标）：卡片视图位置叠在整格上，连线/虚框换算时也要带上
    public void setDragRest(float x, float y) {
        dragRestX = x;
        dragRestY = y;
    }

    public void clearDragRest() {
        dragRestX = 0f;
        dragRestY = 0f;
    }

    public float getDragRestX() {
        return dragRestX;
    }

    public float getDragRestY() {
        return dragRestY;
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        // 视口外卡片整段跳过绘制（含子 View），RenderNode 里因此记成空显示列表；
        // 回到视口内必须由 setNeedDraw 主动 invalidate 重录，否则只剩 outline 阴影
        if (!needDraw) return;
        super.draw(canvas);
    }

    public void startFocusAnim() {
        AlphaAnimation animation = new AlphaAnimation(1f, 0.5f);
        animation.setDuration(200);
        animation.setRepeatCount(3);
        animation.setRepeatMode(Animation.REVERSE);
        startAnimation(animation);
    }

    public void setSelected(boolean selected) {
        if (selected) {
            setStrokeWidth((int) DisplayUtil.dp2px(getContext(), 1));
            setStrokeColor(colors.primary());
            setCardBackgroundColor(colors.selectedSurface());
        } else {
            setStrokeWidth((int) DisplayUtil.dp2px(getContext(), 1));
            setStrokeColor(colors.stroke());
            setCardBackgroundColor(colors.surface());
        }
    }

    // 卡片选中/激活只改自身描边与底色，不把 activated 传给工具按钮；
    // 按钮的填充只由各自的 setChecked 控制，否则整排按钮会同时变成实心圆点。
    @Override
    public void dispatchSetActivated(boolean activated) {
    }

    public void setDescription(String description) {
        action.setDescription(description);
    }

    public void setExpandType(Action.ExpandType expandType) {
        if (expandType == Action.ExpandType.HALF && !action.canExpand()) {
            expandType = Action.ExpandType.FULL;
        }
        action.setExpandType(expandType);
        pinViews.forEach((id, pinView) -> pinView.expand(action.getExpandType()));
    }

    public void expand() {
        Action.ExpandType expandType = action.getExpandType();
        switch (expandType) {
            case NONE -> {
                if (action.canExpand()) {
                    action.setExpandType(Action.ExpandType.HALF);
                } else {
                    action.setExpandType(Action.ExpandType.FULL);
                }
            }
            case HALF -> action.setExpandType(Action.ExpandType.FULL);
            case FULL -> action.setExpandType(Action.ExpandType.NONE);
        }
        pinViews.forEach((id, pinView) -> pinView.expand(action.getExpandType()));
    }

    public PinView getPinView(String pinId) {
        return pinViews.get(pinId);
    }

    public PinView getLinkAblePinView(float x, float y) {
        for (Map.Entry<String, PinView> entry : pinViews.entrySet()) {
            PinView pinView = entry.getValue();
            if (!pinView.getPin().linkAble(task)) continue;
            getPinHitArea(pinView, pinHitArea);
            if (pinHitArea.contains(x, y)) return pinView;
        }
        return null;
    }

    // 针脚的可连线热区（相对卡片、已乘缩放）：上下针脚取 24dp 高，左右针脚取 32dp 宽。
    // 针脚在卡片内的矩形由 PinView 缓存（与槽位基准同一套失效点），这里只做缩放与裁剪，
    // 命中检测因此从「每次沿父链回溯」降到几次矩形运算
    public void getPinHitArea(PinView pinView, RectF out) {
        float scale = getScaleX();
        if (this instanceof NormalActionCard normal) {
            var geometry = normal.pinGeometry(pinView.getPin());
            if (geometry != null) {
                var hit = geometry.hit();
                out.set(hit.left() * scale, hit.top() * scale, hit.right() * scale, hit.bottom() * scale);
                return;
            }
        }
        pinView.getAreaInCard(out);
        if (out.isEmpty()) return;
        out.set(out.left * scale, out.top * scale, out.right * scale, out.bottom * scale);

        if (pinView.getPin().isVertical()) {
            float offset = DisplayUtil.dp2px(getContext(), 24 * scale);
            if (pinView.getPin().isOut()) out.top = out.bottom - offset;
            out.bottom = out.top + offset;
        } else {
            float offset = DisplayUtil.dp2px(getContext(), 32 * scale);
            if (pinView.getPin().isOut()) out.left = out.right - offset;
            out.right = out.left + offset;
        }
    }

    // 复用成员矩形，避免每次按下都 new RectF
    public boolean isEmptyPosition(float x, float y) {
        float scale = getScaleX();

        for (Map.Entry<String, PinView> entry : pinViews.entrySet()) {
            PinView pinView = entry.getValue();
            pinView.getAreaInCard(emptyCheckArea);
            if (emptyCheckArea.isEmpty()) continue;
            float px = emptyCheckArea.left * scale;
            float py = emptyCheckArea.top * scale;
            float width = (emptyCheckArea.right - emptyCheckArea.left) * scale;
            float height = (emptyCheckArea.bottom - emptyCheckArea.top) * scale;
            emptyCheckArea.set(px, py, px + width, py + height);
            if (emptyCheckArea.contains(x, y)) return false;
        }
        return true;
    }

    // 卡片内部排版一变，针脚的槽位就挪了，缓存的基准坐标必须全部作废
    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        pinViews.values().forEach(PinView::invalidateSlotCache);
        if (getParent() instanceof CardLayoutView layout) layout.updateSpatialBounds(action);
    }

    // 针脚显隐可能只改变行序而不改变卡片外框，子树请求重排时不能跳过测量。
    private boolean hasPendingChildLayout() {
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildAt(i).isLayoutRequested()) return true;
        }
        return false;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        CardMeasureCache.ensureConfiguration(getContext());
        boolean layoutPending = hasPendingChildLayout();
        // 视口外卡片已量过一次：直接沿用上次尺寸，跳过子 View 测量。
        // 否则每次 addView 触发的全窗口测量都会把全部卡片（含其 TextView）再量一遍，
        // 形成 O(N²) 全量测量，并让 TextView 的预绘制监听堆积，最终在几百张卡时 OOM/ANR。
        if (!needDraw && !layoutPending && getMeasuredWidth() > 0 && getMeasuredHeight() > 0) {
            setMeasuredDimension(getMeasuredWidth(), getMeasuredHeight());
            return;
        }
        // 内容指纹命中缓存：
        // 1) 已按这个尺寸量过（复用池回来的卡）——子 View 的测量结果还在，直接沿用，整棵树不用再量；
        // 2) 新建的同类卡——按缓存尺寸一次 EXACTLY 测量，省掉「自然测量」那一趟
        // 骨架和分批挂载中的中间尺寸不能覆盖完整卡片的测量缓存。
        String signature = widgetsEnsured ? measureSignature(action, getResources().getDisplayMetrics().scaledDensity) : null;
        Long cached = CardMeasureCache.get(signature);
        if (cached != null) {
            int width = CardMeasureCache.getWidth(cached);
            int height = CardMeasureCache.getHeight(cached);
            if (action != null) CardMeasureCache.putForAction(action.getId(), width, height);
            // 坐标变长时，TextView 需要按已缓存的卡宽重新选择能放下整行的字号。
            if (!layoutPending && getMeasuredWidth() == width && getMeasuredHeight() == height
                    && getWidth() == width && getHeight() == height
                    && (posView == null || !posView.isLayoutRequested())) {
                setMeasuredDimension(width, height);
                return;
            }
            super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
            setMeasuredDimension(width, height);
            return;
        }
        // 测量最大值
        int widthSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        int heightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        super.onMeasure(widthSpec, heightSpec);

        // 对齐网格宽度，高度不用
        float gridSize = DisplayUtil.dp2px(getContext(), CardLayoutView.GRID_DP_SIZE);
        int measureWidth = getMeasuredWidth();
        int measureHeight = getMeasuredHeight();
        int gridWidth = (int) (Math.ceil(measureWidth / gridSize) * gridSize);
        // 宽度对齐后标题与自动字号可能重新换行，必须按最终宽度重新取得自然高度。
        if (gridWidth != measureWidth) {
            widthSpec = MeasureSpec.makeMeasureSpec(gridWidth, MeasureSpec.EXACTLY);
            if (!(this instanceof NormalActionCard) || !CardLayoutEngine.GEOMETRY_ENGINE
                    || !CardLayoutEngine.supports(action.getType())) {
                heightSpec = MeasureSpec.makeMeasureSpec(measureHeight, MeasureSpec.EXACTLY);
            }
            super.onMeasure(widthSpec, heightSpec);
            measureHeight = getMeasuredHeight();
        }
        CardMeasureCache.put(signature, gridWidth, measureHeight);
        if (action != null) CardMeasureCache.putForAction(action.getId(), gridWidth, measureHeight);
    }

    // 同一内容坐标系下，空间索引和预览复用自绘模板实测的外框。
    public static void recordCanvasSize(Context context, String id, int width, int height) {
        CardMeasureCache.ensureConfiguration(context);
        CardMeasureCache.putForAction(id, width, height);
    }

    // 内存紧张时由卡片容器统一清空尺寸缓存
    public static void clearMeasureCache() {
        CardMeasureCache.clear();
    }

    /**
     * 取「同内容卡片」上次测出的尺寸（打包：高 32 位宽、低 32 位高），没有缓存返回 0。
     * 蓝图 LOD 代理要按真实卡片大小画轮廓，先来这里取，取不到再用网格估算。
     */
    public static long cachedMeasureSize(Action action, float scaledDensity) {
        Long packed = CardMeasureCache.get(measureSignature(action, scaledDensity));
        return packed == null ? 0L : packed;
    }

    /**
     * 按动作 id 取实测尺寸（打包同上）：LOD 每帧要按卡片大小判断可见性，
     * 现算内容指纹太贵，用卡片自己测出来的结果。
     */
    public static long measuredSizeOf(String actionId) {
        return CardMeasureCache.getForAction(actionId);
    }

    /**
     * 卡片内容指纹：只包含会改变排版的因素。返回 null 表示这张卡尺寸另有来源
     * （特殊卡片）或某颗针脚的值类型尺寸不确定（图片/节点/列表/字典/手势等），此时不进尺寸缓存。
     */
    public static String measureSignature(Action action, float scaledDensity) {
        if (action == null) return null;
        ActionInfo info = ActionInfo.getActionInfo(action.getType());
        // 特殊卡片（动态参数/输入配置/显示文字等）尺寸不只看针脚，仍走完整测量
        if (info == null || info.getCardClass() != NormalActionCard.class) return null;
        StringBuilder builder = new StringBuilder(96);
        builder.append(action.getType()).append('|').append(scaledDensity).append('|')
                .append(action.getExpandType()).append('|')
                .append(textKey(action.getTitle())).append('|')
                .append(textKey(action.getDescription())).append('|');
        List<Pin> pins = action.getPins();
        for (int i = 0; i < pins.size(); i++) {
            Pin pin = pins.get(i);
            if (pin == null) {
                builder.append("null;");
                continue;
            }
            builder.append(pin.getClass().getSimpleName()).append(',')
                    .append(textKey(pin.getTitle())).append(',')
                    .append(pin.isHide() ? 1 : 0).append(',')
                    .append(pin.isLinked() ? 1 : 0).append(',');
            builder.append(pin.isVertical() ? 1 : 0).append(pin.isOut() ? 1 : 0)
                    .append(pin.isDynamic() ? 1 : 0).append(',');
            String hint = valueHint(pin.getValue());
            if (hint == null) return null;
            builder.append(hint).append(';');
            if (builder.length() > 2048) return null;
        }
        return builder.length() <= 2048 ? builder.toString() : null;
    }

    // 针脚值对宽度的影响：文本类取显示文本长度，固定控件取常量；不认识的类型返回 null
    private static String valueHint(PinBase value) {
        if (value == null) return "null";
        if (value.getClass() == PinString.class || value instanceof PinNumber
                || value instanceof PinValueArea || value instanceof PinExecute) {
            return value.getClass().getSimpleName() + ':' + textKey(value.toString());
        }
        if (value instanceof PinBoolean) return "bool";
        return null;
    }

    // 同长度的文字宽度可能完全不同，带长度前缀保留内容边界。
    private static String textKey(String text) {
        return text == null ? "-1:" : text.length() + ":" + text;
    }

    @SuppressLint("WrongCall")
    protected void originOnMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    @Override
    public void onPinAdded(Pin pin, int index) {
        List<Pin> pins = new ArrayList<>();
        // 找到pin方向方位一致的所有pin
        for (Pin currPin : action.getPins()) {
            // 方向一致 且 方位一致
            if (pin.isOut() == currPin.isOut() && pin.isVertical() == currPin.isVertical()) {
                pins.add(currPin);
            }
        }
        int idx = pins.indexOf(pin);
        addPinView(pin, pins.size() - 1 - idx);
        notifyLinkSceneChanged();
    }

    @Override
    public void onPinRemoved(Pin pin) {
        removePinView(pin);
    }

    @Override
    public void onPinChanged(Pin pin) {
        // 连线也能使折叠行重新出现，同步唤醒高度已为零的动态针脚列表。
        setExpandType(action.getExpandType());
        // 针脚显隐（showAble）会改变卡片高度，而测量缓存的内容指纹里不含显隐状态：
        // 不清缓存就会沿用旧尺寸重绘，把刚显示出来的针脚整行裁掉
        clearMeasureCache();
        requestLayout();
        check();
    }

    public void setNeedDraw(boolean needDraw) {
        if (this.needDraw != needDraw) {
            this.needDraw = needDraw;
            applyAlphaAndElevation();
            // 回视口内必须主动重录显示列表：离屏期间 draw() 整段短路，RenderNode 存的是空列表，
            // 而 alpha/elevation 只是 RenderNode 属性、不会触发重录——少了这句 invalidate，
            // 卡片就只剩一圈轮廓阴影、内容永远不出现，即「透明卡」
            if (needDraw) invalidate();
        }
    }

    // 缩小时保留已建控件的占位，跨过阈值不会改变已有连线端点。
    public void setCompact(boolean compact) {
        if (this.compact == compact) return;
        this.compact = compact;
        for (PinView view : pinViews.values()) {
            view.setWidgetVisible(!compact);
            if (!compact && view.needsWidget()) widgetsEnsured = false;
        }
    }

    public boolean isCompact() {
        return compact;
    }

    // 每批按当前针脚集合补建，跨帧不持有迭代器，允许中途增删或展开针脚。
    public void loadWidgetBatch(long deadlineNanos) {
        loadWidgetBatch(deadlineNanos, 2);
    }

    // 多张普通卡共享同一帧的控件配额，返回本张卡实际创建的控件数。
    public int loadWidgetBatch(long deadlineNanos, int limit) {
        if (compact || widgetsEnsured) return 0;
        int created = 0;
        for (PinView view : pinViews.values()) {
            if (!view.needsWidget()) continue;
            if (created >= limit || (created > 0 && System.nanoTime() >= deadlineNanos)) return created;
            view.ensureWidget();
            created++;
        }
        widgetsEnsured = true;
        return created;
    }

    // 导出需要在测量前同步补全控件。
    public void ensureWidgets() {
        setCompact(false);
        if (widgetsEnsured) return;
        for (PinView view : pinViews.values()) view.ensureWidget();
        widgetsEnsured = true;
    }

    public boolean isWidgetsEnsured() {
        return widgetsEnsured;
    }

    public boolean isLazyWidgets() {
        return lazyWidgets;
    }

    // CardFactory 建卡前调用：true 表示本次建卡先不建针脚的值控件
    public static void setNextLazyWidgets(boolean lazy) {
        nextLazyWidgets = lazy;
    }

    // 当前建卡策略（CardFactory 用来保存/恢复，避免嵌套建卡时串味）
    public static boolean isNextLazyWidgets() {
        return nextLazyWidgets;
    }

    // 平移期间临时关阴影：250+ 张卡的阴影合成是 RenderThread 的固定成本，松手立即恢复
    public void setShadowEnabled(boolean enabled) {
        if (this.shadowEnabled == enabled) return;
        this.shadowEnabled = enabled;
        applyAlphaAndElevation();
    }

    // 视口外卡片必须 alpha=0 且 elevation=0 双管齐下：阴影由 RenderNode 的 outline+elevation 合成，
    // 不受 draw(Canvas) 短路控制，只压 alpha 在 MIUI/HWUI 上仍会留下一圈淡阴影
    private void applyAlphaAndElevation() {
        setAlpha(needDraw ? 1f : 0f);
        setElevation(needDraw && shadowEnabled ? SHADOW_ELEVATION : 0f);
    }

    public boolean isNeedDraw() {
        return needDraw;
    }

    public Task getTask() {
        return task;
    }

    public Action getAction() {
        return action;
    }

    public Map<String, PinView> getPinViews() {
        return pinViews;
    }

    // 卡片组暂存时的临时高亮：只叠加一圈实线描边，不改卡片本身的底色和描边，
    // 避免和选中态互相覆盖
    public void setSavedGroupHighlight(boolean highlight) {
        if (savedGroupHighlight == highlight) return;
        savedGroupHighlight = highlight;
        invalidate();
    }

    // 分支卡片右上角的「运行中 N」角标
    private void drawRunningBadge(Canvas canvas) {
        if (runningCount <= 0 || getWidth() <= 0) return;
        Context context = getContext();
        float margin = DisplayUtil.dp2px(context, 4);
        float radius = DisplayUtil.dp2px(context, 8);
        float cx = getWidth() - radius - margin;
        float cy = radius + margin;
        canvas.drawCircle(cx, cy, radius, badgeBgPaint);

        String text = runningCount > 99 ? "99+" : String.valueOf(runningCount);
        badgeTextPaint.setTextSize(DisplayUtil.dp2px(context, text.length() > 1 ? 7 : 9));
        float baseline = cy - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f;
        canvas.drawText(text, cx, baseline, badgeTextPaint);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        drawRunningBadge(canvas);
        if (!savedGroupHighlight) return;

        // 组高亮用「实线 + tertiary 色」，与选中态的「虚线 + primary 色」区分开
        float inset = DisplayUtil.dp2px(getContext(), 3);
        savedGroupBorderPaint.setStyle(Paint.Style.STROKE);
        savedGroupBorderPaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorTertiary));
        savedGroupBorderPaint.setStrokeWidth(DisplayUtil.dp2px(getContext(), 2));
        savedGroupBorderPaint.setPathEffect(null);
        float radius = Math.max(0, getRadius() - inset);
        canvas.drawRoundRect(new RectF(inset, inset, getWidth() - inset, getHeight() - inset), radius, radius, savedGroupBorderPaint);
    }
}
