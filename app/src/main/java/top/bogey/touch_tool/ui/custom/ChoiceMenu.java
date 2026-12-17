package top.bogey.touch_tool.ui.custom;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckedTextView;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.widget.ListPopupWindow;

import com.google.android.material.shape.MaterialShapeDrawable;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;

import java.util.List;
import java.util.function.IntConsumer;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.utils.DisplayUtil;

// 类型、拾取器和日志共用单选菜单。列表索引直接对应调用方的数据，保留同名选项。
public final class ChoiceMenu {
    private ChoiceMenu() {}

    // 文本按钮按当前标题回显，有同名项或图标按钮时由调用方指定下标。
    public static void show(TextView anchor, List<String> labels, IntConsumer choose) {
        show(anchor, labels, labels.indexOf(anchor.getText().toString()), choose);
    }

    // 宽度随选项增长，限制在可见窗口内。高度由弹窗按锚点上下空间测量。
    public static void show(View anchor, List<String> labels, int selected, IntConsumer choose) {
        show(anchor, labels, selected, choose, false);
    }

    // 输入配置悬浮窗需要在首帧布局后按锚点下方剩余空间再次限制高度。
    public static void show(View anchor, List<String> labels, int selected, IntConsumer choose, boolean fitBelowAnchor) {
        if (labels.isEmpty() || !anchor.isAttachedToWindow()) return;
        Context context = anchor.getContext();
        ListPopupWindow popup = new ListPopupWindow(context);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(context, R.layout.item_choice_menu, labels);
        popup.setAnchorView(anchor);
        popup.setModal(true);
        popup.setAdapter(adapter);
        popup.setBackgroundDrawable(background(context));
        Rect frame = new Rect();
        anchor.getWindowVisibleDisplayFrame(frame);
        int limit = (int) DisplayUtil.dp2px(context, 320);
        int gutter = (int) DisplayUtil.dp2px(context, 8);
        if (frame.width() > 2 * gutter) limit = Math.min(limit, frame.width() - 2 * gutter);
        int width = Math.max(anchor.getWidth(), (int) DisplayUtil.dp2px(context, 180));
        int spec = View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST);
        FrameLayout parentView = new FrameLayout(context);
        View row = null;
        for (int i = 0; i < labels.size() && width < limit; i++) {
            row = adapter.getView(i, row, parentView);
            row.measure(spec, View.MeasureSpec.UNSPECIFIED);
            width = Math.max(width, row.getMeasuredWidth() + 2 * gutter);
        }
        popup.setWidth(Math.min(limit, width));
        popup.setOnItemClickListener((parent, view, position, id) -> {
            // 找图等操作会立即截图，先关闭菜单。
            popup.dismiss();
            choose.accept(position);
        });
        popup.show();
        if (fitBelowAnchor) anchor.post(() -> {
            if (popup.isShowing() && anchor.isAttachedToWindow()) DisplayUtil.setListPopupWindowAutoHeight(popup);
        });
        ListView list = popup.getListView();
        if (list == null) return;
        list.setDivider(null);
        list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        if (selected >= 0 && selected < labels.size()) {
            list.setItemChecked(selected, true);
            list.setSelection(selected);
        }
    }

    // 保留可编辑下拉框的过滤、键盘及无障碍行为。
    public static ArrayAdapter<String> attach(MaterialAutoCompleteTextView field, List<String> labels) {
        Context context = field.getContext();
        ArrayAdapter<String> adapter = new ArrayAdapter<>(context, R.layout.item_choice_menu, labels) {
            @Override
            public View getView(int position, View recycled, ViewGroup parent) {
                CheckedTextView row = (CheckedTextView) super.getView(position, recycled, parent);
                // 过滤后的下标不再对应原列表，用实际文字回显，并重置复用行。
                row.setChecked(row.getText().toString().contentEquals(field.getText()));
                return row;
            }
        };
        field.setDropDownBackgroundDrawable(background(context));
        field.setAdapter(adapter);
        return adapter;
    }

    // 弹层与项目的圆角菜单使用相同的主题表面色。
    private static MaterialShapeDrawable background(Context context) {
        MaterialShapeDrawable shape = new MaterialShapeDrawable();
        shape.setFillColor(ColorStateList.valueOf(DisplayUtil.getAttrColor(context,
                com.google.android.material.R.attr.colorSurfaceContainerHigh)));
        shape.setStroke(DisplayUtil.dp2px(context, 1), DisplayUtil.getAttrColor(context,
                com.google.android.material.R.attr.colorOutlineVariant));
        shape.setCornerSize(DisplayUtil.dp2px(context, 16));
        int padding = (int) DisplayUtil.dp2px(context, 8);
        shape.setPadding(padding, padding, padding, padding);
        return shape;
    }
}
