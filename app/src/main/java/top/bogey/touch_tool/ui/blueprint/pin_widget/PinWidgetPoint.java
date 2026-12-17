package top.bogey.touch_tool.ui.blueprint.pin_widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Point;
import android.text.Editable;
import android.util.Size;
import android.view.LayoutInflater;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.bean.action.normal.LoggerAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.databinding.PinWidgetPointBinding;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.picker.LogPositionPicker;
import top.bogey.touch_tool.ui.blueprint.picker.PointPickerPreview;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

@SuppressLint("ViewConstructor")
public class PinWidgetPoint extends PinWidget<PinPoint> {
    private final PinWidgetPointBinding binding;
    // 程序化回填输入框时抑制 TextWatcher，避免反过来再写一次针脚值
    private boolean updating = false;
    private int lastScreenWidth = 0;
    private int lastScreenHeight = 0;
    private final OnLayoutChangeListener screenSizeListener =
            (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> refreshIfScreenSizeChanged();

    public PinWidgetPoint(@NonNull Context context, ActionCard card, PinView pinView, PinPoint pinBase, boolean custom) {
        super(context, card, pinView, pinBase, custom);
        binding = PinWidgetPointBinding.inflate(LayoutInflater.from(context), this, true);
        init();
    }

    @Override
    protected void initBase() {
        // 比例模型下 getValue() 返回当前屏幕像素的副本：这里只负责显示，不再写回针脚
        Size initSize = DisplayUtil.getScreenSize(getContext());
        lastScreenWidth = initSize.getWidth();
        lastScreenHeight = initSize.getHeight();
        refreshValue();

        binding.xEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                if (updating) return;
                // 逐轴从当前比例取当前屏幕像素：旋转后不能拿 initBase 缓存的旧屏幕值写回另一轴
                Point current = pinBase.getValue();
                current.x = toInt(s);
                pinBase.setValue(current);
                pinView.getPin().notifyValueUpdated(card.getTask());
            }
        });

        binding.yEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                if (updating) return;
                Point current = pinBase.getValue();
                current.y = toInt(s);
                pinBase.setValue(current);
                pinView.getPin().notifyValueUpdated(card.getTask());
            }
        });

        binding.pickButton.setOnClickListener(v -> {
            // 输出日志的位置存的是整屏比例，通用的绝对坐标选择器与「对齐点」语义对不上；
            // 这张卡改用拖动预览框的方式选择，保存时由对齐点反推位置
            if (card.getAction() instanceof LoggerAction loggerAction
                    && loggerAction.getShowPosPin() == pinView.getPin()) {
                new LogPositionPicker(getContext(), loggerAction, this::applyPickedPoint).show();
                return;
            }

            // 定位按钮同样先取当前值，只改被选中的点
            new PointPickerPreview(getContext(), this::applyPickedPoint, pinBase.getValue()).show();
        });
    }

    // 选择器回填：先取当前比例解析出的像素，再整体替换，两个轴同时生效
    private void applyPickedPoint(Point result) {
        if (result == null) return;
        Point current = pinBase.getValue();
        current.set(result.x, result.y);
        pinBase.setValue(current);
        pinView.getPin().notifyValueUpdated(card.getTask());
        refreshValue();
    }

    // 按当前比例重新解析并回填输入框（旋转/屏幕尺寸变化后调用）
    @Override
    public void refreshValue() {
        updating = true;
        try {
            Point point = pinBase.getValue();
            binding.xEdit.setText(String.valueOf(point.x));
            binding.yEdit.setText(String.valueOf(point.y));
        } finally {
            updating = false;
        }
    }

    // 旋转不重建页面：屏幕尺寸变化后把两个输入框换成新屏幕下的像素
    private void refreshIfScreenSizeChanged() {
        if (lastScreenWidth <= 0 || lastScreenHeight <= 0) return;
        Size size = DisplayUtil.getScreenSize(getContext());
        if (size.getWidth() == lastScreenWidth && size.getHeight() == lastScreenHeight) return;
        lastScreenWidth = size.getWidth();
        lastScreenHeight = size.getHeight();
        refreshValue();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        addOnLayoutChangeListener(screenSizeListener);
        refreshIfScreenSizeChanged();
    }

    @Override
    protected void onDetachedFromWindow() {
        removeOnLayoutChangeListener(screenSizeListener);
        super.onDetachedFromWindow();
    }

    @Override
    protected void initCustom() {

    }

    private int toInt(Editable s) {
        if (s == null || s.length() == 0) return 0;
        try {
            return Integer.parseInt(s.toString());
        } catch (NumberFormatException e) {
            AppLog.e(e);
            return 0;
        }
    }
}
