package top.bogey.touch_tool.ui.blueprint.pin;

import android.content.Context;
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.RectF;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;

import com.google.android.material.button.MaterialButton;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.HashMap;
import java.util.Map;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.PinListener;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.special_pin.AlwaysShowPin;
import top.bogey.touch_tool.bean.pin.special_pin.NotShowPin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.BlueprintView;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.card.IDynamicPinCard;
import top.bogey.touch_tool.ui.blueprint.card.NormalActionCard;
import top.bogey.touch_tool.ui.blueprint.pin_slot.PinSlotView;
import top.bogey.touch_tool.ui.blueprint.pin_widget.PinWidget;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.ui.blueprint.widget.BlueprintIconButton;

public abstract class PinView extends FrameLayout implements PinListener, top.bogey.touch_tool.ui.blueprint.LinkEndpoint {
    private static PinObject copyValue;

    // 槽位基准坐标缓存的开关：出问题时置 false 回到「每次沿父链求位置」的旧路径
    private static final boolean USE_SLOT_CACHE = true;

    // 反射构造器缓存：slot 按类、widget 按 PinInfo 缓存，避免每次 getConstructor 查找
    private static final Map<Class<? extends PinSlotView>, Constructor<? extends PinSlotView>> slotConstructorCache = new HashMap<>();
    private static final Map<PinInfo, Constructor<? extends PinWidget<? extends PinBase>>> widgetConstructorCache = new HashMap<>();

    protected final ActionCard card;
    protected final Pin pin;
    protected final boolean custom;

    protected PinSlotView slotView;

    // 槽位基准坐标：未乘缩放、相对卡片左上角。绘制时每条连线每帧都要取两端坐标，
    // 有它就只剩「乘缩放 + 加卡片位置」，不必沿父链逐层回溯
    private final PointF slotBase = new PointF();
    private final PointF slotBaseTmp = new PointF();
    private boolean slotBaseValid = false;

    // 针脚在卡片内的区域（未乘缩放）：命中检测每按下一次都要问一遍，沿父链回溯太贵，
    // 与槽位基准同一套失效点（自身/卡片排版、列表换行动作）
    private final RectF cardArea = new RectF();
    private boolean cardAreaValid = false;

    // 值控件懒建：视口外预取的卡片先不建（一张卡的 widget 往往占掉半张卡的子 View），
    // 画布按距离、缩放和帧预算调用 ensureWidget 补建。槽位、标题、按钮仍然在 init 里建好。
    private boolean widgetAllowed;

    // widget 实例缓存：值类型/值对象变化才重建，避免连线/改标题时反复 newInstance
    private PinWidget<? extends PinBase> widget;
    private PinInfo widgetInfo;
    private PinBase widgetValue;

    // 一次用户编辑的值快照：触摸按下时抓旧值，失焦/换针脚/值替换时提交成一条撤销命令
    private PinBase editBeforeValue;
    private boolean editingValue = false;
    private static PinView editingPinView;

    // 把值写入针脚剪贴板，其他同类针脚即可粘贴
    public static void copyPinValue(PinObject pinObject) {
        if (pinObject == null) return;
        PinBase copy = pinObject.copy();
        if (copy instanceof PinObject object) {
            copyValue = object;
            BlueprintView.tryRefreshPinView();
        }
    }

    // 查看当前剪贴板针脚值（不消费）
    public static PinObject peekCopyValue() {
        return copyValue;
    }

    // 取出剪贴板针脚值并清空
    public static PinObject consumeCopyValue() {
        PinObject object = copyValue;
        copyValue = null;
        return object;
    }

    public PinView(@NonNull Context context, ActionCard card, Pin pin, boolean custom) {
        super(context);
        this.card = card;
        this.pin = pin;
        this.custom = custom;

        pin.addListener(this);
    }

    protected void init() {
        // 普通卡片先确定针脚是否展开，再决定何时建值控件；已经建过的控件继续复用。
        if (card == null || !card.isLazyWidgets()
                || (card.isWidgetsEnsured() && !(card instanceof NormalActionCard))) widgetAllowed = true;
        ViewGroup slotBox = getSlotBox();
        if (slotBox != null) {
            slotBox.removeAllViews();
            PinInfo info = PinInfo.getPinInfo(pin.getValue());
            try {
                Constructor<? extends PinSlotView> constructor = slotConstructorCache.get(info.getSlot());
                if (constructor == null) {
                    constructor = info.getSlot().getConstructor(Context.class, Pin.class);
                    slotConstructorCache.put(info.getSlot(), constructor);
                }
                slotView = constructor.newInstance(getContext(), pin);
                slotBox.addView(slotView);
            } catch (IllegalAccessException | InstantiationException | NoSuchMethodException | InvocationTargetException e) {
                AppLog.e(e);
            }
        }

        View removeButton = getRemoveButton();
        if (removeButton != null) {
            removeButton.setVisibility(pin.isDynamic() ? VISIBLE : GONE);
            removeButton.setOnClickListener(v -> card.removePin(pin));
        }

        // 拖动柄只出现在可拖动排序的卡片里，且只给动态添加的针脚做提示
        View dragButton = getDragButton();
        if (dragButton != null) {
            boolean dragAble = card instanceof IDynamicPinCard && pin.isDynamic();
            dragButton.setVisibility(dragAble ? VISIBLE : GONE);
        }

        BlueprintIconButton copyButton = getCopyAndPasteButton();
        if (copyButton != null) {
            copyButton.setOnClickListener(v -> {
                if (copyValue == null || !pin.isSameClass(copyValue)) {
                    copyValue = (PinObject) pin.getValue().copy();
                    BlueprintView.tryRefreshPinView();
                } else {
                    beginValueEdit();
                    pin.getValue().sync(copyValue);
                    copyValue = null;
                    // 同步是就地改值、不换值对象，控件缓存不会重建，必须强制重建才能显示新值
                    rebuildWidget();
                    commitValueEdit();
                    BlueprintView.tryRefreshPinView();
                }
            });
        }

        refreshPin();
    }

    // ===== 一次值编辑的边界 =====

    // 开始一次值编辑：换到另一个针脚时先把上一个提交掉
    public void beginValueEdit() {
        if (editingPinView != null && editingPinView != this) {
            editingPinView.commitValueEdit();
        }
        if (editingValue) return;
        PinBase value = pin.getValue();
        editBeforeValue = value == null ? null : value.copy();
        editingValue = true;
        editingPinView = this;
    }

    // 提交本次值编辑；值没变化不记命令
    public void commitValueEdit() {
        if (!editingValue) return;
        PinBase value = pin.getValue();
        PinBase after = value == null ? null : value.copy();
        if (!sameValue(editBeforeValue, after)) {
            recordValueChange(editBeforeValue, after);
        }
        editingValue = false;
        editBeforeValue = null;
        if (editingPinView == this) editingPinView = null;
    }

    // 画布/其它卡片点下时提交残留的值编辑
    public static void commitActiveValueEdit() {
        if (editingPinView != null) editingPinView.commitValueEdit();
    }

    // 取消当前自绘卡片的临时编辑，不触碰其它画布的输入法会话。
    public static void cancelActiveValueEdit(ActionCard owner) {
        PinView active = editingPinView;
        if (active == null || active.card != owner || !active.editingValue) return;
        editingPinView = null;
        active.editingValue = false;
        PinBase original = active.editBeforeValue;
        active.editBeforeValue = null;
        if (!active.sameValue(original, active.pin.getValue())) active.pin.setValue(owner.getTask(), original);
    }

    private void recordValueChange(PinBase before, PinBase after) {
        if (card != null) card.recordPinValue(pin, before, after);
    }

    private boolean sameValue(PinBase left, PinBase right) {
        if (left == right) return true;
        if (left == null || right == null) return false;
        try {
            return GsonUtil.toJson(left).equals(GsonUtil.toJson(right));
        } catch (Exception e) {
            return false;
        }
    }

    // 文本框失焦/回车时提交；开关、选择等一步式控件由 onValueUpdated 提交
    private void attachValueCommitListeners(View view) {
        if (view instanceof EditText editText) {
            editText.setOnFocusChangeListener((v, hasFocus) -> {
                if (!hasFocus) commitValueEdit();
            });
            editText.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId != EditorInfo.IME_NULL
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    commitValueEdit();
                }
                return false;
            });
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                attachValueCommitListeners(group.getChildAt(i));
            }
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        // 只在点中值区域时抓旧值：点针脚槽是拖连线，别为此深拷贝图片/长列表
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN && isTouchInWidgetBox(event)) {
            beginValueEdit();
        }
        return super.onInterceptTouchEvent(event);
    }

    private boolean isTouchInWidgetBox(MotionEvent event) {
        if (widget == null || widget.getVisibility() != VISIBLE) return false;
        ViewGroup box = getWidgetBox();
        if (box == null || box.getVisibility() != VISIBLE || box.getWidth() <= 0 || box.getHeight() <= 0) {
            return false;
        }
        PointF pos = DisplayUtil.getLocationRelativeToView(box, this);
        RectF area = new RectF(pos.x, pos.y, pos.x + box.getWidth(), pos.y + box.getHeight());
        return area.contains(event.getX(), event.getY());
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // 抑制一下recycleView的滚动，让针脚连线能够生效
        if (card instanceof IDynamicPinCard dynamicPinCard) {
            float x = event.getX();
            float y = event.getY();
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                PointF pointF = DisplayUtil.getLocationRelativeToView(this, card);
                if (card.getLinkAblePinView((x + pointF.x) * card.getScaleX(), (y + pointF.y) * card.getScaleY()) == this) {
                    dynamicPinCard.suppressLayout();
                }
            }
        }
        return super.onTouchEvent(event);
    }

    public abstract View getRemoveButton();

    // 可拖动排序的针脚布局提供拖动柄，其余返回 null
    public View getDragButton() {
        return null;
    }

    public abstract ViewGroup getSlotBox();

    public abstract TextView getTitleView();

    public abstract ViewGroup getWidgetBox();

    public abstract BlueprintIconButton getCopyAndPasteButton();

    public void refreshPin() {
        if (card instanceof NormalActionCard normal) normal.invalidateGeometry();
        if (slotView != null) slotView.setLinked(pin.isLinked());

        refreshTitle();

        refreshCopyButton();
        refreshWidget();
    }

    // 懒建值控件时沿用已初始化的标题、槽位和复制按钮。
    private void refreshWidget() {
        ViewGroup widgetBox = getWidgetBox();
        if (widgetBox != null && widgetAllowed) {
            PinInfo info = PinInfo.getPinInfo(pin.getValue());
            if (info == null || info.getWidget() == null) {
                widgetBox.removeAllViews();
                widget = null;
                widgetInfo = null;
                widgetValue = null;
            } else if (widgetInfo != info || widget == null || widgetValue != pin.getValue()) {
                // 仅当 PinInfo（值类型）或值对象变化、或首次才重建
                widgetBox.removeAllViews();
                try {
                    Constructor<? extends PinWidget<? extends PinBase>> constructor = widgetConstructorCache.get(info);
                    if (constructor == null) {
                        constructor = info.getWidget().getConstructor(Context.class, ActionCard.class, PinView.class, info.getClazz(), boolean.class);
                        widgetConstructorCache.put(info, constructor);
                    }
                    widget = constructor.newInstance(getContext(), card, this, pin.getValue(), custom);
                    widgetInfo = info;
                    widgetValue = pin.getValue();
                    widgetBox.addView(widget);
                    if (card != null && card.isCompact()) setWidgetVisible(false);
                    attachValueCommitListeners(widget);
                } catch (Exception e) {
                    AppLog.e(e);
                }
            }
            // 否则复用 widget，不重建；slot 的 setLinked 已在上面单独处理
        }
    }

    // 只控制控件本身，保留针脚行因连线、展开状态设置的显隐。
    public void setWidgetVisible(boolean visible) {
        if (widget != null) widget.setVisibility(visible ? VISIBLE : INVISIBLE);
    }

    // 普通卡片隐藏的针脚首次展开时再创建值控件。
    public boolean needsWidget() {
        return !widgetAllowed && (!(card instanceof NormalActionCard) || getVisibility() == VISIBLE);
    }

    // 保留各类针脚自己的初始化逻辑。
    public void ensureWidget() {
        if (widgetAllowed) return;
        if (card instanceof NormalActionCard && card.isLazyWidgets() && getVisibility() != VISIBLE) return;
        widgetAllowed = true;
        if (slotView == null) init();
        else if (card instanceof NormalActionCard && !custom) refreshWidget();
        else refreshPin();
    }

    public boolean isWidgetReady() {
        return widgetAllowed;
    }

    // 就地改值（如粘贴）后强制重建值控件：控件缓存按值对象身份复用，不换对象就不会重建
    private void rebuildWidget() {
        widgetAllowed = true;
        widget = null;
        widgetInfo = null;
        widgetValue = null;
        refreshPin();
    }

    public void refreshCopyButton() {
        BlueprintIconButton button = getCopyAndPasteButton();
        if (button == null) return;

        boolean visible = (pin.getValue() instanceof PinObject) && (!pin.isLinked());
        button.setVisibility(visible ? View.VISIBLE : View.GONE);

        if (copyValue == null || !pin.isSameClass(copyValue)) {
            button.setIconResource(R.drawable.icon_copy);
            button.setContentDescription(getContext().getString(R.string.control_pin_copy));
        } else {
            button.setIconResource(R.drawable.icon_content_paste);
            button.setContentDescription(getContext().getString(R.string.control_pin_paste));
        }
    }

    // 旋转/屏幕尺寸变化后刷新值控件：坐标针脚要按新屏幕重新解析像素
    public void refreshWidgetValue() {
        if (widget != null) widget.refreshValue();
    }

    // 针脚标题可能随值变化（如传感器阈值按类型显示默认值与生效下限），所以 expand 也要走一遍
    private void refreshTitle() {
        TextView textView = getTitleView();
        if (textView == null) return;

        textView.setVisibility(VISIBLE);
        textView.setText(pin.getTitle());
        if (pin.getTitle() == null || pin.getTitle().isEmpty()) {
            if (pin.isVertical()) {
                textView.setText(R.string.pin_execute);
            } else {
                textView.setVisibility(GONE);
            }
        }
    }

    public void expand(Action.ExpandType expandType) {
        refreshTitle();
        if (!(pin instanceof AlwaysShowPin)) {
            boolean visible = !(pin instanceof NotShowPin) && pin.showAble(card.getTask())
                    && (expandType == Action.ExpandType.FULL || pin.isLinked()
                    || (expandType == Action.ExpandType.HALF && !pin.isHide()));
            setVisibility(visible ? VISIBLE : GONE);
        }
        if (card instanceof NormalActionCard && !card.isCompact() && card.isWidgetsEnsured() && getVisibility() == VISIBLE) ensureWidget();
    }

    public PointF getSlotPosInLayout(float scale) {
        return getSlotPosInLayout(scale, new PointF());
    }

    // 复用输出对象的版本：绘制的每条连线每帧都要取两端槽位坐标，避免频繁分配
    public PointF getSlotPosInLayout(float scale, PointF out) {
        // 缓存针脚没有所属卡片，坐标恒为原点
        if (card == null) {
            out.set(0, 0);
            return out;
        }
        if (!USE_SLOT_CACHE) {
            computeSlotPos(scale, out);
            return out;
        }
        // 布局没走完时尺寸还是 0，此时算出来的基准坐标不能用，也不缓存
        if (!slotBaseValid) computeSlotBase();
        out.set(PinSlotGeometry.layoutPos(slotBase.x, scale, card.getX()),
                PinSlotGeometry.layoutPos(slotBase.y, scale, card.getY()));
        return out;
    }

    // 槽位基准坐标作废：自身/卡片排版、列表换行、让位平移之后都要调
    public void invalidateSlotCache() {
        if (card instanceof NormalActionCard normal) normal.invalidateGeometry();
        if (card != null && card.getParent() instanceof CardLayoutView layout) layout.onSlotChanged(card.getAction());
        slotBaseValid = false;
        cardAreaValid = false;
    }

    // 针脚在卡片内的区域（未乘缩放）：命中检测复用，不沿父链逐层回溯
    public RectF getAreaInCard(RectF out) {
        if (card == null || getVisibility() != VISIBLE || getParent() == null) {
            out.setEmpty();
            return out;
        }
        if (!cardAreaValid) {
            // 隐藏容器、被列表回收的行会保留旧坐标，计算基准时一并排除。
            float x = 0, y = 0;
            View view = this;
            while (view != card) {
                if (view.getVisibility() != VISIBLE || view.getWidth() <= 0 || view.getHeight() <= 0
                        || !(view.getParent() instanceof View parent)) {
                    out.setEmpty();
                    return out;
                }
                x += view.getX();
                y += view.getY();
                view = parent;
            }
            cardArea.set(x, y, x + getWidth(), y + getHeight());
            cardAreaValid = true;
        }
        out.set(cardArea);
        return out;
    }

    // 槽位在内容坐标里的位置（未乘缩放）：数据位置 × 网格 + 槽位基准。
    // 连线路径用内容坐标构建，缩放只改画布矩阵，因此缩放不再重建任何 Path。
    // 卡片拖动中的视觉余量也要加上：卡片视图已经按「整格 + 余量」在走，端点不跟就会分离
    public PointF getSlotPosInContent(float gridSize, PointF out) {
        if (card == null) {
            out.set(0, 0);
            return out;
        }
        if (!slotBaseValid) computeSlotBase();
        Point pos = card.getAction().getPos();
        float gridX = pos == null ? 0 : pos.x;
        float gridY = pos == null ? 0 : pos.y;
        out.set(PinSlotGeometry.contentPos(gridX, gridSize, slotBase.x) + card.getDragRestX(),
                PinSlotGeometry.contentPos(gridY, gridSize, slotBase.y) + card.getDragRestY());
        return out;
    }

    // 卡片内排版变了（针脚挪位、标题或值控件改了尺寸），槽位基准坐标必须重算
    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        invalidateSlotCache();
    }

    // 基准坐标 = 槽位盒子相对卡片的位置 + 槽在盒子里的偏移，未乘缩放
    private void computeSlotBase() {
        if (card instanceof NormalActionCard normal) {
            var geometry = normal.pinGeometry(pin);
            if (geometry != null) {
                slotBase.set(geometry.slotX(), geometry.slotY());
                // 几何对象自己管理失效，回退路径仍保留独立的槽位缓存。
                return;
            }
        }
        View view = getSlotBox();
        DisplayUtil.getLocationRelativeToView(view, card, slotBaseTmp);
        slotBase.set(PinSlotGeometry.slotBaseX(slotBaseTmp.x, view.getWidth(), pin.isOut(), pin.isVertical()),
                PinSlotGeometry.slotBaseY(slotBaseTmp.y, view.getHeight(), pin.isOut(), pin.isVertical()));
        // 尺寸为 0 说明还没布局，先算出来给这一帧用，但别缓存
        slotBaseValid = view.getWidth() > 0 || view.getHeight() > 0;
    }

    // 不走缓存的旧路径：每次沿父链回溯到卡片，再按缩放换算
    private void computeSlotPos(float scale, PointF out) {
        View view = getSlotBox();
        DisplayUtil.getLocationRelativeToView(view, card, out);
        out.x *= scale;
        out.y *= scale;
        if (pin.isVertical()) {
            out.x += view.getWidth() * scale / 2;
            if (pin.isOut()) {
                out.y += view.getHeight() * scale;
            }
        } else {
            out.y += view.getHeight() * scale / 2;
            if (pin.isOut()) {
                out.x += view.getWidth() * scale;
            }
        }
        out.offset(card.getX(), card.getY());
    }

    public ActionCard getCard() {
        return card;
    }

    public Pin getPin() {
        return pin;
    }

    @ColorInt
    public int getPinColor() {
        if (slotView != null) return slotView.getPinColor();
        return DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorOnSurfaceVariant);
    }

    @Override
    public void onLinkedTo(Task task, Pin origin, Pin to) {
        post(() -> {
            refreshPin();
            notifyLinkSceneChanged();
        });
    }

    @Override
    public void onUnLinkedFrom(Task task, Pin origin, Pin from) {
        post(() -> {
            refreshPin();
            notifyLinkSceneChanged();
        });
    }

    // 连线关系变了：让画布重建连线场景（列表只在成员变化时重建，平移缩放不动它）
    private void notifyLinkSceneChanged() {
        if (card == null) return;
        ViewParent parent = card.getParent();
        if (parent instanceof CardLayoutView layout) layout.onPinsChanged(card.getAction());
    }

    @Override
    public void onValueReplaced(Task task, Pin origin, PinBase value) {
        // 对话框/变量选择等整值替换：一次操作记一条
        if (editingValue) {
            PinBase after = value == null ? null : value.copy();
            if (!sameValue(editBeforeValue, after)) {
                recordValueChange(editBeforeValue, after);
            }
            editingValue = false;
            editBeforeValue = null;
            if (editingPinView == this) editingPinView = null;
        }
        post(() -> {
            init();
            // 整值替换会换掉值控件（如布尔↔倒立条件），尺寸与内容指纹都可能变；
            // 不清测量缓存的话卡片会沿用旧尺寸重绘，表现为值控件整块空白
            ActionCard.clearMeasureCache();
            if (card != null) card.requestLayout();
        });
    }

    @Override
    public void onValueUpdated(Task task, Pin origin, PinBase value) {
        // 原生临时编辑器在失焦或明确提交时一次写历史，取消时仅恢复这一颗针脚。
        if (card != null && card.getParent() instanceof CardLayoutView layout && layout.isTemporaryEditor(card)) return;
        // 内联控件逐字符改值：连续编辑由 BlueprintUndoManager 合并成一条
        if (!editingValue) return;
        PinBase after = pin.getValue() == null ? null : pin.getValue().copy();
        if (sameValue(editBeforeValue, after)) return;
        recordValueChange(editBeforeValue, after);
        editBeforeValue = after;
    }

    @Override
    public void onTitleChanged(Pin origin, String title) {
        if (card instanceof NormalActionCard normal) normal.invalidateGeometry();
        post(this::refreshPin);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // 针脚视图会被列表回收后重新挂回来，重新挂载时要把监听补上
        pin.addListener(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        commitValueEdit();
        pin.removeListener(this);
        super.onDetachedFromWindow();
    }
}
