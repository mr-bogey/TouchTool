package top.bogey.touch_tool.ui.blueprint.geometry;

import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.FrameLayout;
import java.util.Map;
import top.bogey.touch_tool.bean.action.Action;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.databinding.CardNormalBinding;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.card.NormalActionCard;
import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutSpec.Box;
import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutSpec.Label;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;

/** 普通卡片用 Android 测量值排版，特殊卡片和动态列表由原控件定位。仅在 UI 线程使用。 */
public final class CardLayoutEngine {
    public static volatile boolean GEOMETRY_ENGINE = true;
    private static final EnumSet<ActionType> fallback = EnumSet.noneOf(ActionType.class);

    private CardLayoutEngine() {}

    // 可按动作类型单独回退，不改注册和持久化格式。
    public static void useView(ActionType type, boolean enabled) {
        if (enabled) fallback.add(type);
        else fallback.remove(type);
    }

    public static boolean supports(ActionType type) {
        // 变量卡需要绑定特定作用域及变量实例，不具备可独立测量的无参模板。
        if (type == ActionType.GET_VARIABLE || type == ActionType.SET_VARIABLE
                || type == ActionType.GET_OR_SET_VARIABLE) return false;
        ActionInfo info = ActionInfo.getActionInfo(type);
        return info != null && info.getCardClass() == NormalActionCard.class && !fallback.contains(type);
    }

    // 普通卡片只从自己的测量树获取输入。标题等同名 id 通过绑定区分。
    public static CardGeometry layout(NormalActionCard card, CardNormalBinding b) {
        return layout(card, b, card.getAction(), card.getPinViews());
    }

    // 界面和自绘模板共用相同的叶子测量与父容器定位。
    public static CardGeometry layout(FrameLayout card, CardNormalBinding b, Action action, Map<String, PinView> views) {
        MeasuredBoxes boxes = new MeasuredBoxes();
        if (!boxes.calculate(card)) return null;
        float density = card.getResources().getDisplayMetrics().density;
        List<PinLayoutSpec> pins = pins(card, boxes, action, views);
        if (pins == null) return null;
        View root = b.getRoot();
        int width = root.getMeasuredWidth() + card.getPaddingLeft() + card.getPaddingRight();
        int height = root.getMeasuredHeight() + card.getPaddingTop() + card.getPaddingBottom();
        CardLayoutSpec spec = new CardLayoutSpec(width, height,
                boxes.get(b.icon), label(b.title, boxes.get(b.title)), label(b.des, boxes.get(b.des)),
                label(b.position, boxes.get(b.position)), label(b.errorText, boxes.get(b.errorText)),
                List.of(boxes.get(b.editButton), boxes.get(b.lockButton), boxes.get(b.expandButton),
                        boxes.get(b.copyButton), boxes.get(b.removeButton)), pins);
        return new CardGeometry(spec, density);
    }

    // 回退时直接读取真实控件的当前位置，包含排序中的平移，不将瞬时结果存入布局缓存。
    public static List<PinLayoutSpec> viewPins(ActionCard card) {
        return pins(card, null, card.getAction(), card.getPinViews());
    }

    private static List<PinLayoutSpec> pins(FrameLayout card, MeasuredBoxes boxes, Action action, Map<String, PinView> views) {
        List<PinLayoutSpec> result = new ArrayList<>();
        for (Pin pin : action.getPins()) {
            PinView row = views.get(pin.getId());
            if (row == null || row.getVisibility() != View.VISIBLE) continue;
            Box area = box(row, card, boxes);
            if (area.width() <= 0 || area.height() <= 0) continue;
            Box slot = box(row.getSlotBox(), card, boxes);
            if (boxes != null && (slot.width() <= 0 || slot.height() <= 0)) return null;
            ViewGroup widget = row.getWidgetBox();
            Box value = box(widget, card, boxes);
            TextView text = value == Box.EMPTY ? null : firstLabel(widget);
            Box textBox = text == null ? Box.EMPTY : relative(text, widget, value.left(), value.top());
            result.add(new PinLayoutSpec(pin.getId(), pin.isOut(), pin.isVertical(), pin.isLinked(),
                    area, label(row.getTitleView(), box(row.getTitleView(), card, boxes)), value,
                    label(text, textBox), slot, box(row.getCopyAndPasteButton(), card, boxes),
                    box(row.getRemoveButton(), card, boxes), box(row.getDragButton(), card, boxes)));
        }
        return Collections.unmodifiableList(result);
    }

    private static Box box(View view, FrameLayout card, MeasuredBoxes boxes) {
        return boxes == null ? relative(view, card, 0, 0) : boxes.get(view);
    }

    // 动态列表及复合值内部使用真实子控件，排除隐藏祖先与已回收的行。
    private static Box relative(View view, View ancestor, float x, float y) {
        if (view == null) return Box.EMPTY;
        for (View v = view; v != ancestor; ) {
            if (v.getVisibility() != View.VISIBLE || !(v.getParent() instanceof View parent)) return Box.EMPTY;
            x += v.getX() - parent.getScrollX();
            y += v.getY() - parent.getScrollY();
            v = parent;
        }
        return new Box(x, y, x + view.getWidth(), y + view.getHeight());
    }

    // 只提取值控件的主要文字，组合控件的命中边界始终取完整容器。
    private static TextView firstLabel(View v) {
        if (v.getVisibility() != View.VISIBLE) return null;
        if (v instanceof TextView t) return t;
        if (v instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView text = firstLabel(group.getChildAt(i));
                if (text != null) return text;
            }
        }
        return null;
    }

    // 取 Android 已经断行的排版宽度和首行基线，避免按字符数推算宽度。
    private static Label label(TextView text, Box box) {
        if (text == null || box == Box.EMPTY) return Label.EMPTY;
        Layout layout = text.getLayout();
        if (layout == null) return new Label(box, box.top() + text.getBaseline(), 0, 0);
        float width = 0;
        int lines = Math.min(text.getMaxLines() < 0 ? Integer.MAX_VALUE : text.getMaxLines(), layout.getLineCount());
        for (int i = 0; i < lines; i++) width = Math.max(width, layout.getLineMax(i));
        return new Label(box, box.top() + text.getBaseline(), width, lines);
    }
}
