package top.bogey.touch_tool.ui.blueprint.selecter.multi_select;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;

import java.util.Map;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinNodeFilterList;
import top.bogey.touch_tool.databinding.DialogNodeFilterListBinding;
import top.bogey.touch_tool.databinding.DialogNodeFilterListItemBinding;
import top.bogey.touch_tool.ui.custom.ChoiceMenu;
import top.bogey.touch_tool.utils.DisplayUtil;

// 条件列表编辑对话框：每行「类型下拉 + 参数输入 + 删除」，底部添加行
@SuppressLint("ViewConstructor")
public class NodeFilterListDialog extends LinearLayout {
    // 类型内部名，与 R.array.node_filter_condition_types 逐位对应；5 起为标志类（无参数）
    private final static String[] TYPE_NAMES = {
            "text", "desc", "id", "class", "area",
            "clickable", "long_clickable", "editable", "enabled", "visible",
            "focused", "selected", "checkable", "checked"
    };
    private final static int FLAG_TYPE_START = 5;

    private final DialogNodeFilterListBinding binding;
    private final String[] typeTitles;
    private final String paramHint;
    private final String areaHint;
    private final String noParamHint;

    public NodeFilterListDialog(@NonNull Context context, PinNodeFilterList list) {
        super(context);
        binding = DialogNodeFilterListBinding.inflate(LayoutInflater.from(context), this, true);

        typeTitles = context.getResources().getStringArray(R.array.node_filter_condition_types);
        paramHint = context.getString(R.string.node_filter_condition_param_hint);
        areaHint = context.getString(R.string.node_filter_condition_area_hint);
        noParamHint = context.getString(R.string.node_filter_condition_no_param);

        // 预填现有条件，空列表只有添加按钮
        for (PinObject object : list) addRow(object);
        binding.addButton.setOnClickListener(v -> addRow(null));
        updateRowsHeight();
    }

    // 加一行：object 为空时给默认「文本」类型
    private void addRow(PinObject object) {
        DialogNodeFilterListItemBinding rowBinding = DialogNodeFilterListItemBinding.inflate(LayoutInflater.from(getContext()), binding.rowsBox, false);
        binding.rowsBox.addView(rowBinding.getRoot());

        ChoiceMenu.attach(rowBinding.typeEdit, java.util.Arrays.asList(typeTitles));
        rowBinding.typeEdit.setThreshold(0);
        rowBinding.typeEdit.setOnClickListener(v -> rowBinding.typeEdit.showDropDown());
        rowBinding.typeEdit.setOnItemClickListener((parent, view, position, id) -> updateRowParam(rowBinding, position));

        int index = 0;
        String param = "";
        if (object instanceof PinMap map) {
            for (Map.Entry<PinObject, PinObject> entry : map.entrySet()) {
                int nameIndex = findTypeNameIndex(entry.getKey().toString());
                if (nameIndex >= 0) index = nameIndex;
                param = entry.getValue().toString();
                break;
            }
        }
        rowBinding.typeEdit.setText(typeTitles[index], false);
        rowBinding.paramEdit.setText(param);
        updateRowParam(rowBinding, index);
        rowBinding.deleteButton.setOnClickListener(v -> {
            binding.rowsBox.removeView(rowBinding.getRoot());
            updateRowsHeight();
        });
        updateRowsHeight();
    }

    // 按类型更新参数框：标志类禁用并提示无参数，区域提示「左,上,右,下」，其余提示正则
    private void updateRowParam(DialogNodeFilterListItemBinding rowBinding, int typeIndex) {
        boolean flag = typeIndex >= FLAG_TYPE_START;
        rowBinding.paramEdit.setEnabled(!flag);
        if (flag) {
            rowBinding.paramEdit.setText("");
            rowBinding.paramLayout.setHint(noParamHint);
        } else if (typeIndex == 4) {
            rowBinding.paramLayout.setHint(areaHint);
        } else {
            rowBinding.paramLayout.setHint(paramHint);
        }
    }

    // 编辑结果：每行一个 PinMap（key=类型内部名，value=参数），标志类参数固定为空
    public PinNodeFilterList getConditionList() {
        PinNodeFilterList result = new PinNodeFilterList();
        for (int i = 0; i < binding.rowsBox.getChildCount(); i++) {
            View child = binding.rowsBox.getChildAt(i);
            DialogNodeFilterListItemBinding rowBinding = DialogNodeFilterListItemBinding.bind(child);
            int index = findTypeTitleIndex(rowBinding.typeEdit.getText().toString());
            if (index < 0) continue;
            String param = index >= FLAG_TYPE_START ? "" : rowBinding.paramEdit.getText().toString().trim();
            result.add(PinNodeFilterList.condition(TYPE_NAMES[index], param));
        }
        return result;
    }

    private int findTypeNameIndex(String typeName) {
        for (int i = 0; i < TYPE_NAMES.length; i++) {
            if (TYPE_NAMES[i].equals(typeName)) return i;
        }
        return -1;
    }

    private int findTypeTitleIndex(String title) {
        for (int i = 0; i < typeTitles.length; i++) {
            if (typeTitles[i].equals(title)) return i;
        }
        return -1;
    }

    // 行区高度自适应：内容不超过屏幕一半时跟内容走，超过后限高滚动
    private void updateRowsHeight() {
        binding.rowsScroll.post(() -> {
            int maxHeight = DisplayUtil.getScreenArea(getContext()).height() / 2;
            binding.rowsBox.measure(View.MeasureSpec.makeMeasureSpec(binding.rowsScroll.getWidth(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            DisplayUtil.setViewHeight(binding.rowsScroll, Math.min(binding.rowsBox.getMeasuredHeight(), maxHeight));
        });
    }
}
