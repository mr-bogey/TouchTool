package top.bogey.touch_tool.ui.blueprint.selecter.multi_select;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.PopupWindow;

import androidx.recyclerview.widget.LinearLayoutManager;

import java.util.List;

import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.databinding.PopupPinMultiSelectDropdownBinding;
import top.bogey.touch_tool.databinding.PopupPinMultiSelectDropdownItemBinding;
import top.bogey.touch_tool.ui.blueprint.pin_widget.PinWidgetMultiSelectDropdownAdapter;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

// 普通多选和「多选下拉」共用的针脚浮层，勾选立即回写。
public final class MultiSelectPopup {
    private static final int MIN_WIDTH_DP = 200;
    private static final int MAX_WIDTH_DP = 224;
    private static final int POPUP_MAX_ROWS = 5;

    private final Context context;
    private final PinMultiSelect pinBase;
    private final View anchor;
    private final Runnable onChanged;
    private final Runnable onDismiss;
    private PopupWindow popup;
    private PopupPinMultiSelectDropdownBinding binding;
    private PinWidgetMultiSelectDropdownAdapter adapter;
    private int popupWidth;
    private int rowHeight;

    private MultiSelectPopup(Context context, PinMultiSelect pinBase, View anchor,
                             Runnable onChanged, Runnable onDismiss) {
        this.context = context;
        this.pinBase = pinBase;
        this.anchor = anchor;
        this.onChanged = onChanged;
        this.onDismiss = onDismiss;
    }

    public static void show(Context context, PinMultiSelect pinBase, View anchor,
                            Runnable onChanged, Runnable onDismiss) {
        if (context == null || pinBase == null || anchor == null) return;
        new MultiSelectPopup(context, pinBase, anchor, onChanged, onDismiss).show();
    }

    public static void show(Context context, PinMultiSelect pinBase, View anchor, Runnable onChanged) {
        show(context, pinBase, anchor, onChanged, null);
    }

    private void show() {
        binding = PopupPinMultiSelectDropdownBinding.inflate(LayoutInflater.from(context));
        measureOptions();
        binding.selectionBox.setLayoutManager(new LinearLayoutManager(context));
        adapter = new PinWidgetMultiSelectDropdownAdapter(pinBase, this::onSelectionChanged);
        binding.selectionBox.setAdapter(adapter);
        binding.searchEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                if (adapter == null) return;
                adapter.filter(s == null ? "" : s.toString());
                refreshChrome();
            }
        });
        binding.clearButton.setOnClickListener(v -> {
            if (adapter != null) adapter.clearSelection();
        });

        popup = new PopupWindow(binding.getRoot(), popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true);
        popup.setElevation(DisplayUtil.dp2px(context, 6));
        popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NEEDED);
        popup.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        popup.setOnDismissListener(() -> {
            popup = null;
            binding = null;
            adapter = null;
            if (onDismiss != null) onDismiss.run();
        });

        refreshChrome();
        popup.showAsDropDown(anchor, 0, (int) DisplayUtil.dp2px(context, 4));
    }

    // 打开时按最长选项测一次宽度和整行高度，搜索期间保持宽度不变。
    private void measureOptions() {
        var row = PopupPinMultiSelectDropdownItemBinding.inflate(LayoutInflater.from(context), binding.selectionBox, false);
        float longest = 0;
        for (var option : pinBase.getSelectObjects()) {
            longest = Math.max(longest, row.title.getPaint().measureText(option.title()));
        }
        int unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        row.getRoot().measure(unspecified, unspecified);
        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) row.getRoot().getLayoutParams();
        rowHeight = row.getRoot().getMeasuredHeight() + margins.topMargin + margins.bottomMargin;
        int contentWidth = row.getRoot().getMeasuredWidth() + (int) Math.ceil(longest)
                + binding.content.getPaddingLeft() + binding.content.getPaddingRight();
        int available = context.getResources().getDisplayMetrics().widthPixels - (int) DisplayUtil.dp2px(context, 32);
        int width = Math.clamp(contentWidth, (int) DisplayUtil.dp2px(context, MIN_WIDTH_DP),
                (int) DisplayUtil.dp2px(context, MAX_WIDTH_DP));
        popupWidth = Math.min(width, Math.max(1, available));
    }

    private void onSelectionChanged() {
        if (adapter == null) return;
        List<PinMultiSelect.MultiSelectObject> selected = adapter.getSelectedObjects();
        pinBase.clear();
        for (PinMultiSelect.MultiSelectObject object : selected) {
            Object value = object.value();
            if (value instanceof String string) {
                pinBase.add(new top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString(string));
            } else if (value instanceof Integer integer) {
                pinBase.add(new top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger(integer));
            }
        }
        if (onChanged != null) onChanged.run();
        // 勾选过程中不重新测量/刷新浮层高度：在触摸回调里 update PopupWindow 会被系统当成失焦并收起
        if (binding != null) {
            binding.clearButton.setVisibility(adapter.hasSelection() ? View.VISIBLE : View.GONE);
        }
    }

    private void refreshChrome() {
        if (binding == null || adapter == null) return;
        int count = adapter.getItemCount();
        boolean empty = count == 0;
        binding.emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.selectionBox.setVisibility(empty ? View.GONE : View.VISIBLE);
        int listHeight = Math.min(count, POPUP_MAX_ROWS) * rowHeight;
        ViewGroup.LayoutParams params = binding.selectionBox.getLayoutParams();
        if (params.height != listHeight) {
            params.height = listHeight;
            binding.selectionBox.setLayoutParams(params);
        }
        binding.clearButton.setVisibility(adapter.hasSelection() ? View.VISIBLE : View.GONE);
        measureAndUpdateHeight();
    }

    private void measureAndUpdateHeight() {
        if (popup == null || binding == null) return;
        View root = binding.getRoot();
        root.measure(View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        // 横屏和分屏时让列表在锚点可用空间内滚动，保留搜索栏。
        int available = popup.getMaxAvailableHeight(anchor, (int) DisplayUtil.dp2px(context, 4));
        int height = root.getMeasuredHeight();
        if (available > 0 && height > available && binding.selectionBox.getVisibility() == View.VISIBLE) {
            var params = binding.selectionBox.getLayoutParams();
            params.height = Math.max(1, params.height - (height - available));
            binding.selectionBox.setLayoutParams(params);
            height = available;
        }
        if (popup.isShowing()) {
            popup.update(popupWidth, height);
        } else {
            popup.setHeight(height);
        }
    }
}
