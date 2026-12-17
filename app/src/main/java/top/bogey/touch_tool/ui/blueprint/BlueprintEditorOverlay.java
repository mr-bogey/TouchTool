package top.bogey.touch_tool.ui.blueprint;

import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.inputmethod.InputMethodManager;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;

import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;

/** 临时使用现有原生编辑器。它沿用卡片的层级、位置和缩放，离开编辑对象即恢复为自绘层。 */
final class BlueprintEditorOverlay {
    static volatile boolean CANVAS_INTERACTION = true;
    private final Set<ActionCard> editors = new LinkedHashSet<>();
    private final CardLayoutView layout;
    private BlueprintHitTester.Hit toggle;
    private float downX, downY;
    private int slop;

    BlueprintEditorOverlay(CardLayoutView layout) {
        this.layout = layout;
    }

    void opened(ActionCard card) { editors.add(card); }
    void removed(ActionCard card) { editors.remove(card); }
    boolean contains(ActionCard card) { return editors.contains(card); }

    void cancelPendingValue() {
        if (CANVAS_INTERACTION) {
            for (ActionCard card : editors) PinView.cancelActiveValueEdit(card);
        }
        toggle = null;
    }
    int count() { return editors.size(); }

    // 只收起本画布编辑器唤起的输入法。切换到另一值控件时让系统直接转移输入焦点。
    private void releaseFocus(ActionCard card, boolean hide) {
        if (!card.hasFocus()) return;
        if (hide && card.getWindowToken() != null) {
            InputMethodManager ime = card.getContext().getSystemService(InputMethodManager.class);
            if (ime != null) ime.hideSoftInputFromWindow(card.getWindowToken(), 0);
        }
        card.clearFocus();
    }

    // 失焦或切换操作对象时，先把正在编辑的局部值交给原撤销管理器，再处理控件替换。
    void beforeDown(BlueprintHitTester.Hit hit) {
        toggle = null;
        if (editors.isEmpty()) return;
        PinView.commitActiveValueEdit();
        for (ActionCard card : new ArrayList<>(editors)) {
            if (hit != null && card == hit.child()) continue;
            releaseFocus(card, hit == null || hit.part() != BlueprintHitTester.Part.VALUE
                    || hit.pin().getValue() instanceof PinBoolean);
            layout.retireEditor(card);
        }
    }

    void clear() {
        toggle = null;
        if (!editors.isEmpty()) PinView.commitActiveValueEdit();
        for (ActionCard card : editors) releaseFocus(card, true);
        editors.clear();
    }

    // 只在抬手仍位于同一开关时写回，移动、取消与第二指接管不改变模型。
    boolean toggle(MotionEvent event, BlueprintHitTester.Hit hit) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (!CANVAS_INTERACTION || hit == null || !layout.isEditable() || hit.action().isLocked()
                    || hit.part() != BlueprintHitTester.Part.VALUE || hit.pin().isLinked()
                    || !(hit.pin().getValue() instanceof PinBoolean)) return false;
            toggle = hit;
            slop = ViewConfiguration.get(layout.getContext()).getScaledTouchSlop();
            downX = event.getX();
            downY = event.getY();
            return true;
        }
        if (toggle == null) return false;
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
            toggle = null;
            return action == MotionEvent.ACTION_CANCEL;
        }
        if (Math.abs(event.getX() - downX) > slop || Math.abs(event.getY() - downY) > slop) downX = Float.POSITIVE_INFINITY;
        if (action != MotionEvent.ACTION_UP) return true;
        BlueprintHitTester.Hit pressed = toggle;
        toggle = null;
        Pin pin = pressed.pin();
        if (Float.isFinite(downX) && pressed.child().getParent() == layout && !pin.isLinked()
                && pressed.equals(hit) && !pressed.action().isLocked() && layout.isEditable()
                && pin.getValue() instanceof PinBoolean value) {
            var before = value.copy();
            value.setValue(!value.getValue());
            pin.notifyValueUpdated(layout.getTask());
            layout.recordPinValue(pin, before, value.copy());
            layout.playSoundEffect(android.view.SoundEffectConstants.CLICK);
        }
        return true;
    }

    boolean hasToggle() { return toggle != null; }
}
