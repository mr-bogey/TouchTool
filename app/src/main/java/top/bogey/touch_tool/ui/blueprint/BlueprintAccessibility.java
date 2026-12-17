package top.bogey.touch_tool.ui.blueprint;

import android.graphics.Rect;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.EditText;

import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.customview.widget.ExploreByTouchHelper;

import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutSpec.Box;

/** 朗读遵循标题、工具栏、针脚声明顺序。仅在无障碍服务启用时创建。 */
final class BlueprintAccessibility extends ExploreByTouchHelper {
    private static final int TITLE = 0;
    private static final int BUTTON_BASE = 1;
    private static final int PIN_BASE = 10;
    // 虚拟 id 保持稳定。朗读顺序对齐标题右侧编辑按钮和下一排从左到右的控件。
    private static final int[] TOOLBAR_ORDER = {0, 2, 1, 3, 4};
    private static final int[] BUTTONS = {R.id.editButton, R.id.lockButton, R.id.expandButton,
            R.id.copyButton, R.id.removeButton};
    private final BlueprintRenderer.Layer layer;

    BlueprintAccessibility(BlueprintRenderer.Layer layer) {
        super(layer);
        this.layer = layer;
    }

    @Override protected int getVirtualViewAt(float x, float y) {
        var spec = layer.stamp.geometry().spec;
        for (int i = 0; i < spec.buttons().size(); i++) {
            if (spec.buttons().get(i).contains(x, y)) return BUTTON_BASE + i;
        }
        for (int i = 0; i < layer.stamp.slots().size(); i++) {
            var g = layer.stamp.slots().get(i);
            if (g != null && g.spec().row().contains(x, y)) return PIN_BASE + i;
        }
        return spec.title().box().contains(x, y) ? TITLE : INVALID_ID;
    }

    @Override protected void getVisibleVirtualViews(List<Integer> ids) {
        ids.add(TITLE);
        for (int index : TOOLBAR_ORDER) ids.add(BUTTON_BASE + index);
        for (int i = 0; i < layer.stamp.slots().size(); i++) {
            if (layer.stamp.slots().get(i) != null) ids.add(PIN_BASE + i);
        }
    }

    private String buttonText(int index) {
        Action action = layer.action;
        return layer.getContext().getString(switch (index) {
            case 0 -> R.string.control_edit_card;
            case 1 -> action.isLocked() ? R.string.control_unlock_card : R.string.control_lock_card;
            case 2 -> switch (action.getExpandType()) {
                case NONE -> R.string.control_card_none;
                case HALF -> R.string.control_card_half;
                case FULL -> R.string.control_card_full;
            };
            case 3 -> R.string.control_copy_card;
            default -> R.string.control_remove_card;
        });
    }

    private final int[] screenOrigin = new int[2];

    // 节点在父节点中使用原始内容像素，系统高亮框需显式换算到缩放后的屏幕像素。
    private void bounds(AccessibilityNodeInfoCompat node, Box box) {
        layer.getLocationOnScreen(screenOrigin);
        node.setBoundsInScreen(new Rect(
                screenOrigin[0] + Math.round(box.left() * layer.getScaleX()),
                screenOrigin[1] + Math.round(box.top() * layer.getScaleY()),
                screenOrigin[0] + Math.round(box.right() * layer.getScaleX()),
                screenOrigin[1] + Math.round(box.bottom() * layer.getScaleY())));
        node.setBoundsInParent(new Rect((int) box.left(), (int) box.top(),
                (int) Math.ceil(box.right()), (int) Math.ceil(box.bottom())));
    }

    @Override protected void onPopulateNodeForVirtualView(int id, AccessibilityNodeInfoCompat node) {
        Action action = layer.action;
        if (id == TITLE) {
            String message = action.getTitle();
            if (action.getDescription() != null && !action.getDescription().isBlank())
                message += "，" + action.getDescription();
            node.setText(message);
            node.setHeading(true);
            bounds(node, layer.stamp.geometry().spec.title().box());
        } else if (id >= BUTTON_BASE && id < BUTTON_BASE + BUTTONS.length) {
            node.setClassName(Button.class.getName());
            node.setContentDescription(buttonText(id - BUTTON_BASE));
            bounds(node, layer.stamp.geometry().spec.buttons().get(id - BUTTON_BASE));
        } else if (id >= PIN_BASE && id - PIN_BASE < layer.stamp.slots().size()
                && layer.stamp.slots().get(id - PIN_BASE) != null) {
            Pin pin = action.getPins().get(id - PIN_BASE);
            String title = pin.getTitle();
            if (title == null || title.isEmpty()) title = layer.getContext().getString(R.string.pin_execute);
            if (!pin.isLinked() && !pin.isOut() && !pin.isVertical()) {
                title += "，" + pin.getValue();
                if (pin.getValue() instanceof PinBoolean value) {
                    node.setCheckable(true);
                    node.setChecked(value.getValue());
                }
            }
            node.setContentDescription(title);
            bounds(node, layer.stamp.slots().get(id - PIN_BASE).spec().row());
        } else {
            // 可见性变化同帧，系统可能最后一次读取已经收起的行。
            node.setText("");
            node.setBoundsInParent(new Rect(0, 0, 1, 1));
            node.setVisibleToUser(false);
            return;
        }
        if (layer.getParent() instanceof CardLayoutView layout && layout.isEditable()) {
            node.setClickable(true);
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK);
        }
    }

    @Override protected boolean onPerformActionForVirtualView(int id, int code, Bundle args) {
        if (code != AccessibilityNodeInfo.ACTION_CLICK || !(layer.getParent() instanceof CardLayoutView parent)
                || !parent.isEditable()) return false;
        Action action = layer.action;
        layer.post(() -> {
            if (layer.getParent() != parent || !parent.isEditable()) return;
            if (id == TITLE) {
                parent.focusCard(action.getId());
                return;
            }
            var card = parent.getActionCard(action);
            if (card == null) return;
            if (id >= BUTTON_BASE && id < BUTTON_BASE + BUTTONS.length) {
                card.findViewById(BUTTONS[id - BUTTON_BASE]).performClick();
            } else if (id >= PIN_BASE && id - PIN_BASE < action.getPins().size()) {
                var row = card.getPinView(action.getPins().get(id - PIN_BASE).getId());
                if (row == null) return;
                View widget = firstEditable(row.getWidgetBox());
                if (widget == null) row.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
                else {
                    row.beginValueEdit();
                    if (widget instanceof EditText edit) {
                        edit.requestFocus();
                        edit.performClick();
                    } else widget.performClick();
                }
            }
        });
        return true;
    }

    private static View firstEditable(View view) {
        if (view == null || !view.isEnabled() || view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof EditText || view.isClickable()) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = firstEditable(group.getChildAt(i));
                if (result != null) return result;
            }
        }
        return null;
    }
}
