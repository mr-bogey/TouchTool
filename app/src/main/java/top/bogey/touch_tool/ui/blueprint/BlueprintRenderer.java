package top.bogey.touch_tool.ui.blueprint;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Picture;
import android.graphics.PointF;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.TextPaint;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.accessibility.AccessibilityManager;
import android.widget.ImageButton;

import androidx.core.view.ViewCompat;

import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.ActionListener;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.AlwaysShowPin;
import top.bogey.touch_tool.bean.pin.special_pin.NotShowPin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.CardNormalBinding;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.geometry.CardGeometry;
import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutEngine;
import top.bogey.touch_tool.ui.blueprint.geometry.PinGeometry;
import top.bogey.touch_tool.ui.blueprint.pin.PinBottomView;
import top.bogey.touch_tool.ui.blueprint.pin.PinLeftView;
import top.bogey.touch_tool.ui.blueprint.pin.PinRightView;
import top.bogey.touch_tool.ui.blueprint.pin.PinTopView;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.pin_slot.PinSlotView;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.thread.BranchMonitor;

/** 共享普通卡片的矢量绘制命令。只保留文字、图标、几何和 Canvas 指令，编辑器不挂在浏览树里。 */
final class BlueprintRenderer {
    static volatile boolean CANVAS_RENDERER = true;
    // 特殊开始卡和时间读取卡可逐项回退，动态针脚等专用编辑器始终由原生卡片承载。
    static final Set<ActionType> CANVAS_SPECIAL_CARD =
            Collections.synchronizedSet(EnumSet.of(
                    ActionType.BATTERY_START,
                    ActionType.SCREEN_START,
                    ActionType.GET_CURRENT_TIME));
    static volatile boolean CLIP_OVERLAP = true;
    private static final int MAX_STAMPS = 64;
    private final BlueprintTexture.Pool textures = new BlueprintTexture.Pool();
    private Configuration configuration;
    private Resources.Theme theme;
    private final Map<String, Stamp> cache = new LinkedHashMap<>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Stamp> eldest) {
            return size() > MAX_STAMPS;
        }
    };

    // 坐标文字随拖动变化，不能写进共享指令。按实际可用宽度自适应字号。
    // 执行槽连接时只改变填色。将这两组绘制命令分开录制，首尾卡与中间卡共享完整模板。
    record ExecutionSlot(int index, float x, float y, Picture empty, Picture linked) {
        private static Picture capture(ViewGroup group, PinSlotView slot, boolean linked) {
            slot.setLinked(linked);
            group.jumpDrawablesToCurrentState();
            return captureView(group);
        }

        static ExecutionSlot record(int index, ViewGroup group, PinGeometry geometry) {
            if (!(group.getChildAt(0) instanceof PinSlotView slot)) return null;
            var area = geometry.spec().slot();
            Picture empty = capture(group, slot, false);
            Picture linked = capture(group, slot, true);
            group.setVisibility(View.INVISIBLE);
            return new ExecutionSlot(index, area.left(), area.top(), empty, linked);
        }

        void draw(Canvas canvas, List<Pin> pins) {
            int save = canvas.save();
            canvas.translate(x, y);
            canvas.drawPicture(pins.get(index).isLinked() ? linked : empty);
            canvas.restoreToCount(save);
        }
    }

    // 单行居中的标题和输入框会在预绘制时计算水平滚动位置。模板不会经历窗口帧，需逐项完成。
    private static void prepareText(View child) {
        if (child.getVisibility() != View.VISIBLE) return;
        if (child instanceof android.widget.TextView label) label.onPreDraw();
        if (child instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) prepareText(group.getChildAt(i));
        }
    }

    private static Picture captureView(View view) {
        Picture picture = new Picture();
        Canvas target = picture.beginRecording(view.getWidth(), view.getHeight());
        try {
            view.draw(target);
        } finally {
            picture.endRecording();
        }
        return picture;
    }

    // VectorDrawable 按目标画布倍率选择栅格尺寸。提取按钮的原始图标，在最终倍率绘制，
    // 避免 Picture 中已栅格化的按钮在低倍率下出现锯齿；背景、描边和选中填充仍按模板录制。
    private record Icon(Drawable drawable, Matrix matrix, float x, float y) {
        private static void extract(View root, View child, List<Icon> icons) {
            if (child.getVisibility() != View.VISIBLE) return;
            if (child instanceof ImageButton button && button.getDrawable() != null) {
                Drawable drawable = button.getDrawable();
                PointF origin = DisplayUtil.getLocationRelativeToView(button, root);
                icons.add(new Icon(drawable, new Matrix(button.getImageMatrix()),
                        origin.x + button.getPaddingLeft(), origin.y + button.getPaddingTop()));
                button.setImageDrawable(null);
                drawable.setVisible(true, false);
            } else if (child instanceof ViewGroup group) {
                for (int i = 0; i < group.getChildCount(); i++) extract(root, group.getChildAt(i), icons);
            }
        }

        void draw(Canvas canvas) {
            int save = canvas.save();
            canvas.translate(x, y);
            canvas.concat(matrix);
            drawable.draw(canvas);
            canvas.restoreToCount(save);
        }
    }

    record Stamp(Picture commands, List<Icon> icons, CardGeometry geometry, List<PinGeometry> slots, List<ExecutionSlot> execution,
                 TextPaint position, float rightInset, int width, int height, boolean opaque, BlueprintTexture texture) {
        void drawContent(Canvas canvas) {
            canvas.drawPicture(commands);
            for (Icon icon : icons) icon.draw(canvas);
        }
    }

    static boolean enabled() {
        return CANVAS_RENDERER && CardLayoutEngine.GEOMETRY_ENGINE && Build.VERSION.SDK_INT >= 28;
    }

    static boolean handles(Action action) {
        if (!enabled() || action == null || action.getPos() == null || !CardLayoutEngine.supports(action.getType()))
            return false;
        switch (action.getType()) {
            case BATTERY_START, SCREEN_START, GET_CURRENT_TIME -> {
                if (!CANVAS_SPECIAL_CARD.contains(action.getType())) return false;
            }
        }
        return switch (action.getType()) {
            case DELAY, NUMBER_SUB, NUMBER_DIV, NUMBER_MOD, NUMBER_ABS, NUMBER_GREATER, NUMBER_TO_INT,
                    BOOLEAN_NOT, STRING_EQUAL, STRING_SUBSTRING, STRING_REPLACE, GET_CURRENT_TIME,
                    BATTERY_START, SCREEN_START -> true;
            default -> false;
        };
    }

    // 不复用等长字符串的排版，模板也不会跨任务或配置使用。
    private static String key(Action action, Task task) {
        StringBuilder key = new StringBuilder(128);
        var clipboard = PinView.peekCopyValue();
        key.append(action.getType()).append('/').append(action.getExpandType()).append(action.isLocked());
        add(key, action.getTitle());
        add(key, action.getDescription());
        for (Pin pin : action.getPins()) {
            if (pin.isDynamic()) return null;
            PinBase value = pin.getValue();
            if (!(value instanceof PinExecute || value instanceof PinValueArea || value instanceof PinNumber
                    || value instanceof PinBoolean || value instanceof PinSingleSelect
                    || (value != null && value.getClass() == PinString.class))) return null;
            key.append('/').append(value.getClass().getName()).append(!(value instanceof PinExecute) && pin.isLinked()).append(clipboard != null && pin.isSameClass(clipboard))
                    .append(visible(pin, action, task)).append(pin.isOut()).append(pin.isVertical());
            add(key, pin.getTitle());
            if (!(value instanceof PinExecute) && !pin.isOut() && !pin.isLinked()) add(key, value.toString());
            if (key.length() > 2048) return null;
        }
        return key.toString();
    }

    private static void add(StringBuilder key, String text) {
        if (text == null) key.append("-1:");
        else key.append(text.length()).append(':').append(text);
    }

    private static Action.ExpandType expand(Action action) {
        if (action.getExpandType() == Action.ExpandType.HALF && !action.canExpand()) return Action.ExpandType.FULL;
        return action.getExpandType();
    }

    private static boolean visible(Pin pin, Action action, Task task) {
        return pin instanceof AlwaysShowPin || (!(pin instanceof NotShowPin) && pin.showAble(task)
                && (expand(action) == Action.ExpandType.FULL || pin.isLinked()
                || (action.getExpandType() == Action.ExpandType.HALF && !pin.isHide())));
    }

    // 校验条由原卡片绘制，避免隐藏不可继续执行的错误。
    static boolean needsNotice(Task task, Action action) {
        ActionCheckResult result = new ActionCheckResult();
        action.check(result, task);
        return result.getImportantResult() != null;
    }

    Stamp resolve(Context c, Task task, Action action) {
        Configuration config = c.getResources().getConfiguration();
        if (!config.equals(configuration) || c.getTheme() != theme) {
            clear();
            theme = c.getTheme();
            configuration = new Configuration(config);
        }
        if (!handles(action)) return null;
        String key = key(action, task);
        if (key == null) return null;
        Stamp stamp = cache.get(key);
        if (stamp == null) {
            try {
                stamp = record(c, task, action);
            } catch (RuntimeException unsupported) {
                // 厂商布局或控件不允许录制时，保留完整的原生卡片。
                top.bogey.touch_tool.utils.AppLog.e(unsupported);
                return null;
            }
            if (stamp != null) cache.put(key, stamp);
        }
        return stamp;
    }

    void clear() {
        textures.clear();
        cache.clear();
        theme = null;
        configuration = null;
    }

    // 初次遇到某一精确内容时用原 XML 与系统字体排版。每颗针脚只临时存在一次，立刻解除监听。
    private Stamp record(Context c, Task task, Action action) {
        MaterialCardView frame = new MaterialCardView(c);
        BlueprintCardColors colors = BlueprintCardColors.resolve(c);
        frame.setCardBackgroundColor(colors.surface());
        frame.setStrokeColor(colors.stroke());
        frame.setStrokeWidth((int) DisplayUtil.dp2px(c, 1));
        frame.setRadius(DisplayUtil.dp2px(c, 16));
        frame.setElevation(8f);
        CardNormalBinding b = CardNormalBinding.inflate(LayoutInflater.from(c), frame, true);
        b.icon.setImageResource(ActionInfo.getActionInfo(action.getType()).getIcon());
        b.title.setText(action.getTitle());
        b.title.setTextColor(colors.primary());
        b.des.setText(action.getDescription());
        b.des.setVisibility(b.des.length() == 0 ? View.GONE : View.VISIBLE);
        b.lockButton.setChecked(action.isLocked());
        b.lockButton.setIconResource(action.isLocked() ? R.drawable.icon_lock : R.drawable.icon_lock_open);
        b.expandButton.setIconResource(switch (expand(action)) {
            case NONE -> R.drawable.icon_visibility_off;
            case HALF -> R.drawable.icon_symptoms;
            case FULL -> R.drawable.icon_visibility;
        });
        b.position.setText("0,0");
        Map<String, PinView> rows = new LinkedHashMap<>();
        for (Pin pin : action.getPins()) {
            if (!visible(pin, action, task)) continue;
            PinView row;
            if (pin.isVertical()) {
                row = pin.isOut() ? new PinBottomView(c, null, pin) : new PinTopView(c, null, pin);
                (pin.isOut() ? b.bottomBox : b.topBox).addView(row);
            } else {
                row = pin.isOut() ? new PinRightView(c, null, pin) : new PinLeftView(c, null, pin);
                (pin.isOut() ? b.outBox : b.inBox).addView(row);
            }
            pin.removeListener(row);
            rows.put(pin.getId(), row);
        }
        frame.measure(0, 0);
        float grid = DisplayUtil.dp2px(c, CardLayoutView.GRID_DP_SIZE);
        int width = (int) (Math.ceil(frame.getMeasuredWidth() / grid) * grid);
        frame.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), 0);
        int height = frame.getMeasuredHeight();
        if (width <= 0 || height <= 0 || width > 4096 || height > 8192) return null;
        frame.layout(0, 0, width, height);
        prepareText(frame);
        CardGeometry geometry = CardLayoutEngine.layout(frame, b, action, rows);
        if (geometry == null) return null;
        List<PinGeometry> pins = new ArrayList<>();
        List<ExecutionSlot> slots = new ArrayList<>();
        for (Pin pin : action.getPins()) {
            PinGeometry pinGeometry = geometry.pin(pin.getId());
            if (pinGeometry != null && pin.getValue() instanceof PinExecute) {
                var slot = ExecutionSlot.record(pins.size(), rows.get(pin.getId()).getSlotBox(), pinGeometry);
                if (slot == null) return null;
                slots.add(slot);
            }
            pins.add(pinGeometry);
        }
        TextPaint text = new TextPaint(b.position.getPaint());
        text.setTextAlign(Paint.Align.RIGHT);
        text.setColor(b.position.getCurrentTextColor());
        b.position.setVisibility(View.INVISIBLE);
        frame.jumpDrawablesToCurrentState();
        List<Icon> icons = new ArrayList<>();
        Icon.extract(frame, frame, icons);
        return new Stamp(captureView(frame), icons, geometry, pins, slots, text, b.position.getPaddingRight(),
                width, height, android.graphics.Color.alpha(colors.surface()) == 255, new BlueprintTexture(textures));
    }

    // 只裁同排、同模板且完全不透明的上层卡片覆盖的部分。每张最多检查邻近的 32 个更高图层。
    // 使用实际落位和当前层级，搜索、替换编辑器及拖移后，下一次绘制立即恢复露出的区域。
    static void prepareCoverage(ViewGroup host) {
        int count = host.getChildCount();
        for (int i = 0; i < count; i++) {
            if (!(host.getChildAt(i) instanceof Layer back)) continue;
            int left = 0, right = 0;
            float scale = back.getScaleX();
            int width = back.getWidth();
            if (CLIP_OVERLAP && count >= BlueprintTexture.MIN_LAYERS && back.stamp.opaque()
                    && scale >= .2f && back.getScaleY() == scale && width == back.stamp.width()) {
                int margin = (int) Math.ceil(back.radius + 2f / scale);
                for (int j = i + 1, end = Math.min(count, i + 33); j < end; j++) {
                    if (!(host.getChildAt(j) instanceof Layer front) || front.stamp != back.stamp
                            || front.getVisibility() != View.VISIBLE || front.getAlpha() != 1f
                            || front.getScaleX() != scale || front.getScaleY() != scale
                            || front.getY() != back.getY() || front.getWidth() != width
                            || front.getHeight() != back.getHeight() || front.getZ() < back.getZ()
                            || front.getAnimation() != null) continue;
                    float delta = (front.getX() - back.getX()) / scale;
                    // 圆角区域可能透出后排内容，裁切区两端均需保留足够边距。
                    if (Math.abs(delta) < margin) continue;
                    int hidden = width - (int) Math.ceil(Math.abs(delta)) - margin;
                    if (delta < 0) left = Math.max(left, hidden);
                    else right = Math.max(right, hidden);
                }
            }
            if (left + right >= width) {
                if (left > right) right = 0;
                else left = 0;
            }
            back.cover(left, right);
        }
    }

    // 一个轻量绘制节点维持系统的遮挡、阴影与局部脏区，不保留任何子控件。
    static final class Layer extends View implements ActionListener {
        final Action action;
        Stamp stamp;
        private final float radius;
        private String position;
        private float positionScale;
        private int lastX, lastY;
        private boolean refreshPending;
        private int coverLeft, coverRight;

        private void cover(int left, int right) {
            if (coverLeft == left && coverRight == right) return;
            coverLeft = left;
            coverRight = right;
            // 缓存本身已包含圆角且绘制命令的背景也是圆角。覆盖密集时只需要矩形裁剪。
            setClipToOutline(left == 0 && right == 0);
            invalidate();
        }

        boolean painted;
        private BlueprintAccessibility accessibility;
        private Paint badge;
        private int badgeColor, badgeTextColor;

        private record Slot(Layer layer, Pin pin, int index, int color) implements LinkEndpoint {
            @Override public Pin getPin() { return pin; }
            @Override public int getPinColor() { return color; }
            @Override public ActionCard getCard() { return null; }
            @Override public int getVisibility() { return layer.getVisibility(); }
            @Override public boolean isShown() { return layer.isShown(); }

            @Override public PointF getSlotPosInContent(float gridSize, PointF out) {
                PinGeometry local = layer.stamp.slots().get(index);
                out.set(layer.action.getPos().x * gridSize + local.slotX(),
                        layer.action.getPos().y * gridSize + local.slotY());
                return out;
            }
        }

        LinkEndpoint slot(String id) {
            List<Pin> pins = action.getPins();
            for (int i = 0; i < pins.size(); i++) {
                Pin pin = pins.get(i);
                if (pin.getId().equals(id) && stamp.slots().get(i) != null) {
                    return new Slot(this, pin, i, PinInfo.getPinInfo(pin.getValue()).getColor(getContext()));
                }
            }
            return null;
        }

        Layer(Context c, Action action, Stamp stamp) {
            super(c);
            this.action = action;
            this.stamp = stamp;
            radius = DisplayUtil.dp2px(c, 16);
            setPivotX(0);
            setPivotY(0);
            setElevation(8f);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, getWidth(), getHeight(), radius);
                }
            });
            setClipToOutline(true);
            setContentDescription(action.getTitle());
        }

        // 未启用辅助功能时保持普通节点成本，悬停进入后补充虚拟子节点。
        void enableAccessibility() {
            if (accessibility != null) return;
            accessibility = new BlueprintAccessibility(this);
            setContentDescription(null);
            ViewCompat.setAccessibilityDelegate(this, accessibility);
        }

        // 已经挂载的节点在辅助服务中途启动时也能提供完整树。
        @Override public android.view.accessibility.AccessibilityNodeProvider getAccessibilityNodeProvider() {
            if (action != null && accessibility == null && getContext().getSystemService(AccessibilityManager.class).isEnabled())
                enableAccessibility();
            return super.getAccessibilityNodeProvider();
        }

        @Override protected boolean dispatchHoverEvent(MotionEvent event) {
            enableAccessibility();
            return accessibility.dispatchHoverEvent(event) || super.dispatchHoverEvent(event);
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            stamp.texture().attach();
            if (getContext().getSystemService(AccessibilityManager.class).isTouchExplorationEnabled()) enableAccessibility();
            // Action 已转发它所有针脚的变化，整张卡只需要一个监听。
            action.addListener(this);
        }

        @Override protected void onDetachedFromWindow() {
            stamp.texture().detach();
            action.removeListener(this);
            super.onDetachedFromWindow();
        }

        // 当模型变更来自异步监听时，等待当前通知结束再替换绘制指令。
        private void refresh() {
            if (refreshPending) return;
            refreshPending = true;
            post(() -> {
                refreshPending = false;
                if (getParent() instanceof CardLayoutView layout) layout.refreshLayer(this);
            });
        }

        @Override public void onPinAdded(Pin pin, int index) { refresh(); }
        @Override public void onPinRemoved(Pin pin) { refresh(); }
        @Override public void onPinChanged(Pin pin) { refresh(); }
        private void invalidateCoverage() {
            if (getParent() instanceof CardLayoutView host) host.invalidateLayerCoverage();
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            super.onSizeChanged(width, height, oldWidth, oldHeight);
            invalidateCoverage();
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(stamp.width(), stamp.height());
        }

        // 配置、字体、备注变化后清掉坐标字号缓存。
        void replace(Stamp stamp) {
            invalidateCoverage();
            if (isAttachedToWindow()) {
                this.stamp.texture().detach();
                stamp.texture().attach();
            }
            this.stamp = stamp;
            position = null;
            badge = null;
            if (accessibility != null) accessibility.invalidateRoot();
            invalidate();
        }

        void position(float scale, float grid, float x, float y) {
            if (action.getPos() == null) return;
            if (getScaleX() != scale || lastX != action.getPos().x || lastY != action.getPos().y)
                invalidateCoverage();
            // 比例与缓存不一致时仅切换一次显示列表，连续变焦交由矢量命令处理。
            if (stamp.texture().matches(scale) != stamp.texture().matches(getScaleX())) invalidate();
            setScaleX(scale);
            setScaleY(scale);
            setX(x + action.getPos().x * grid);
            setY(y + action.getPos().y * grid);
            if (position == null || lastX != action.getPos().x || lastY != action.getPos().y) {
                lastX = action.getPos().x;
                lastY = action.getPos().y;
                position = lastX + "," + lastY;
                positionScale = Math.min(1f, (stamp.width() - 2 * stamp.rightInset())
                        / Math.max(1f, stamp.position().measureText(position)));
                invalidate();
            }
        }

        private void drawBadge(Canvas canvas, int count) {
            if (badge == null) {
                badge = new Paint(Paint.ANTI_ALIAS_FLAG);
                badge.setTextAlign(Paint.Align.CENTER);
                badge.setFakeBoldText(true);
                badgeColor = DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorTertiary);
                badgeTextColor = DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorOnTertiary);
            }
            float r = DisplayUtil.dp2px(getContext(), 8), center = r + DisplayUtil.dp2px(getContext(), 4);
            badge.setColor(badgeColor);
            canvas.drawCircle(getWidth() - center, center, r, badge);
            badge.setColor(badgeTextColor);
            badge.setTextSize(DisplayUtil.dp2px(getContext(), count > 9 ? 7 : 9));
            canvas.drawText(count > 99 ? "99+" : String.valueOf(count), getWidth() - center,
                    center - (badge.ascent() + badge.descent()) / 2, badge);
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int clipped = 0;
            if ((coverLeft != 0 || coverRight != 0) && canvas.isHardwareAccelerated()) {
                clipped = canvas.save();
                canvas.clipRect(coverLeft, 0, w - coverRight, getHeight());
            }
            if (!canvas.isHardwareAccelerated() || !stamp.texture().draw(canvas, stamp, getScaleX()))
                stamp.drawContent(canvas);
            for (ExecutionSlot slot : stamp.execution()) slot.draw(canvas, action.getPins());
            if (position != null) {
                TextPaint text = stamp.position();
                int save = canvas.save();
                float base = stamp.geometry().spec.position().baseline();
                canvas.translate(w - stamp.rightInset(), base);
                canvas.scale(positionScale, positionScale);
                canvas.drawText(position, 0f, 0f, text);
                canvas.restoreToCount(save);
            }
            int count = BranchMonitor.getRunning(action.getId());
            if (count != 0) drawBadge(canvas, count);
            if (clipped != 0) canvas.restoreToCount(clipped);
            painted = true;
        }
    }
}
