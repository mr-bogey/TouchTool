package top.bogey.touch_tool.ui.blueprint.card;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Configuration;

import top.bogey.touch_tool.ui.blueprint.geometry.CardGeometry;
import top.bogey.touch_tool.ui.blueprint.geometry.CardLayoutEngine;
import top.bogey.touch_tool.ui.blueprint.geometry.PinGeometry;
import android.graphics.PointF;
import android.graphics.RectF;

import com.google.android.material.button.MaterialButton;

import java.util.Arrays;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.CardNormalBinding;
import top.bogey.touch_tool.ui.blueprint.BlueprintLayoutCache;
import top.bogey.touch_tool.ui.blueprint.pin.PinBottomView;
import top.bogey.touch_tool.ui.blueprint.pin.PinLeftView;
import top.bogey.touch_tool.ui.blueprint.pin.PinRightView;
import top.bogey.touch_tool.ui.blueprint.pin.PinTopView;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.utils.DisplayUtil;
import android.view.View;

@SuppressLint("ViewConstructor")
public class NormalActionCard extends ActionCard {
    private CardNormalBinding binding;
    private CardGeometry geometry;

    // 缓存仅属于当前真实卡片。不可用的排版方向、未完成的布局或尺寸不符时走原路径。
    public CardGeometry geometry() {
        if (!CardLayoutEngine.GEOMETRY_ENGINE || getClass() != NormalActionCard.class
                || !CardLayoutEngine.supports(action.getType()) || isLayoutRequested()
                || getLayoutDirection() != LAYOUT_DIRECTION_LTR || getWidth() <= 0 || getHeight() <= 0)
            return null;
        if (geometry == null) {
            CardGeometry result = CardLayoutEngine.layout(this, binding);
            if (result == null || result.spec.width() != getWidth() || result.spec.height() != getHeight()) return null;
            geometry = result;
        }
        return geometry;
    }

    public PinGeometry pinGeometry(Pin pin) {
        CardGeometry result = geometry();
        return result == null ? null : result.pin(pin.getId());
    }

    // 布局、显隐和槽位变动时仅作废当前实例，平移缩放不触发。
    public void invalidateGeometry() {
        geometry = null;
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        invalidateGeometry();
        super.onLayout(changed, left, top, right, bottom);
    }

    @Override protected void onConfigurationChanged(Configuration configuration) {
        clearMeasureCache();
        invalidateGeometry();
        super.onConfigurationChanged(configuration);
        requestLayout();
    }

    @Override protected void onDetachedFromWindow() {
        invalidateGeometry();
        super.onDetachedFromWindow();
    }

    public NormalActionCard(Context context, Task task, Action action) {
        super(context, task, action);
    }

    @Override
    public void init() {
        binding = CardNormalBinding.bind(BlueprintLayoutCache.attachPart(this, R.layout.card_normal));

        initCardInfo(binding.icon, binding.title, binding.des);
        initEditDesc(binding.editButton, binding.des);
        initDelete(binding.removeButton);
        initCopy(binding.copyButton);
        initLock(binding.lockButton);
        initExpand(binding.expandButton);
        initPosView(binding.position);
    }

    @Override
    public void refreshCardInfo() {
        invalidateGeometry();
        initCardInfo(binding.icon, binding.title, binding.des);
    }

    @Override
    public void refreshCardLockState() {
        initLock(binding.lockButton);
    }

    @Override
    public boolean check() {
        invalidateGeometry();
        ActionCheckResult result = new ActionCheckResult();
        action.check(result, task);
        ActionCheckResult.Result importantResult = result.getImportantResult();
        if (importantResult != null) {
            binding.errorText.setVisibility(VISIBLE);
            binding.errorText.setText(importantResult.msg());
            binding.errorText.setBackgroundColor(DisplayUtil.getAttrColor(getContext(), importantResult.type().getBackgroundColor()));
            binding.errorText.setTextColor(DisplayUtil.getAttrColor(getContext(), importantResult.type().getTextColor()));
        } else {
            binding.errorText.setVisibility(GONE);
        }
        return importantResult == null || importantResult.type() != ActionCheckResult.ResultType.ERROR;
    }

    @Override
    public void addPinView(Pin pin, int offset) {
        PinView pinView;
        if (pin.isOut()) {
            if (pin.isVertical()) {
                pinView = new PinBottomView(getContext(), this, pin);
                binding.bottomBox.addView(pinView, binding.bottomBox.getChildCount() - offset);
            } else {
                pinView = new PinRightView(getContext(), this, pin);
                binding.outBox.addView(pinView, binding.outBox.getChildCount() - offset);
            }
        } else {
            if (pin.isVertical()) {
                pinView = new PinTopView(getContext(), this, pin);
                binding.topBox.addView(pinView, binding.topBox.getChildCount() - offset);
            } else {
                pinView = new PinLeftView(getContext(), this, pin);
                binding.inBox.addView(pinView, binding.inBox.getChildCount() - offset);
            }
        }
        pinView.expand(action.getExpandType());
        pinViews.put(pin.getId(), pinView);
    }

    @Override
    public boolean isEmptyPosition(float x, float y) {
        float scale = getScaleX();
        CardGeometry layout = geometry();
        if (layout != null && scale > 0) return layout.isEmpty(x / scale, y / scale);

        List<View> buttons = Arrays.asList(binding.editButton, binding.lockButton, binding.expandButton, binding.copyButton, binding.removeButton);
        for (View button : buttons) {
            PointF pointF = DisplayUtil.getLocationRelativeToView(button, this);
            float px = pointF.x * scale;
            float py = pointF.y * scale;
            float width = button.getWidth() * scale;
            float height = button.getHeight() * scale;
            if (new RectF(px, py, px + width, py + height).contains(x, y)) return false;
        }
        return super.isEmptyPosition(x, y);
    }
}
