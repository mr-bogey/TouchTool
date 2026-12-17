package top.bogey.touch_tool.ui.blueprint.pin_widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.LayoutInflater;

import androidx.annotation.NonNull;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinNodeFilterList;
import top.bogey.touch_tool.databinding.PinWidgetMultiSelectBinding;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.selecter.multi_select.NodeFilterListDialog;

@SuppressLint("ViewConstructor")
public class PinWidgetNodeFilterList extends PinWidget<PinNodeFilterList> {
    private final PinWidgetMultiSelectBinding binding;

    public PinWidgetNodeFilterList(@NonNull Context context, ActionCard card, PinView pinView, PinNodeFilterList pinBase, boolean custom) {
        super(context, card, pinView, pinBase, custom);
        binding = PinWidgetMultiSelectBinding.inflate(LayoutInflater.from(context), this, true);
        init();
    }

    // PinView 反射取精确类型构造器；父类型参数构造器用于直接实例化的场景
    public PinWidgetNodeFilterList(@NonNull Context context, ActionCard card, PinView pinView, PinList pinBase, boolean custom) {
        this(context, card, pinView, (PinNodeFilterList) pinBase, custom);
    }

    @Override
    protected void initBase() {
        binding.pickButton.setVisibility(VISIBLE);
        binding.pickButton.setOnClickListener(v -> {
            NodeFilterListDialog dialog = new NodeFilterListDialog(getContext(), pinBase);
            new MaterialAlertDialogBuilder(getContext())
                    .setTitle(R.string.pin_node_filter_list)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.enter, (d, which) -> {
                        // 确认后整表替换并刷新显示
                        PinNodeFilterList edited = dialog.getConditionList();
                        pinView.beginValueEdit();
                        pinBase.clear();
                        pinBase.addAll(edited);
                        refreshText();
                        pinView.getPin().notifyValueUpdated(card.getTask());
                        pinView.commitValueEdit();
                    })
                    .setView(dialog)
                    .show();
        });
        refreshText();
    }

    @Override
    protected void initCustom() {

    }

    // 列表标题：空列表显示「无条件」，否则显示条数
    private void refreshText() {
        binding.text.setText(pinBase.isEmpty()
                ? getResources().getString(R.string.node_filter_list_empty)
                : getResources().getString(R.string.node_filter_list_count, pinBase.size()));
    }
}
