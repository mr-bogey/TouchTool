package top.bogey.touch_tool.ui.blueprint.pin_widget;

import android.annotation.SuppressLint;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;

import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.databinding.PopupPinMultiSelectDropdownItemBinding;
import top.bogey.touch_tool.utils.AppUtil;

// 下拉面板的选项列表：只展示动作给定的选项，支持搜索、勾选后立即回调
@SuppressLint("NotifyDataSetChanged")
public class PinWidgetMultiSelectDropdownAdapter extends RecyclerView.Adapter<PinWidgetMultiSelectDropdownAdapter.ViewHolder> {
    public interface OnSelectionChanged {
        void onSelectionChanged();
    }

    private final List<PinMultiSelect.MultiSelectObject> allObjects = new ArrayList<>();
    private final List<PinMultiSelect.MultiSelectObject> objects = new ArrayList<>();
    private final Set<Object> selectedValues = new LinkedHashSet<>();
    private final OnSelectionChanged callback;

    public PinWidgetMultiSelectDropdownAdapter(PinMultiSelect pinBase, OnSelectionChanged callback) {
        this.callback = callback;
        allObjects.addAll(pinBase.getSelectObjects());
        for (PinObject object : pinBase) {
            Object value = getObjectValue(object);
            if (value != null) selectedValues.add(value);
        }
        objects.addAll(allObjects);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        PopupPinMultiSelectDropdownItemBinding binding = PopupPinMultiSelectDropdownItemBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.refresh(objects.get(position));
    }

    @Override
    public int getItemCount() {
        return objects.size();
    }

    public void filter(String query) {
        objects.clear();
        if (query == null || query.isEmpty()) {
            objects.addAll(allObjects);
        } else {
            for (PinMultiSelect.MultiSelectObject object : allObjects) {
                if (matches(object, query)) objects.add(object);
            }
        }
        notifyDataSetChanged();
    }

    public void clearSelection() {
        if (selectedValues.isEmpty()) return;
        selectedValues.clear();
        notifyDataSetChanged();
        callback.onSelectionChanged();
    }

    public boolean hasSelection() {
        return !selectedValues.isEmpty();
    }

    public List<PinMultiSelect.MultiSelectObject> getSelectedObjects() {
        List<PinMultiSelect.MultiSelectObject> result = new ArrayList<>();
        for (PinMultiSelect.MultiSelectObject object : allObjects) {
            if (selectedValues.contains(object.value())) result.add(object);
        }
        return result;
    }

    private void toggle(PinMultiSelect.MultiSelectObject object) {
        boolean selected = selectedValues.contains(object.value());
        int index = objects.indexOf(object);
        if (selected) {
            selectedValues.remove(object.value());
        } else {
            selectedValues.add(object.value());
        }
        if (index >= 0) notifyItemChanged(index);
        callback.onSelectionChanged();
    }

    private boolean matches(PinMultiSelect.MultiSelectObject object, String query) {
        if (AppUtil.isStringContains(object.title(), query)) return true;
        if (object.description() != null && AppUtil.isStringContains(object.description(), query)) return true;
        return AppUtil.isStringContains(String.valueOf(object.value()), query);
    }

    private static Object getObjectValue(PinObject object) {
        if (object instanceof PinString pinString) return pinString.getValue();
        if (object instanceof PinNumber<?> pinNumber) return pinNumber.getValue();
        return null;
    }

    public class ViewHolder extends RecyclerView.ViewHolder {
        private final PopupPinMultiSelectDropdownItemBinding binding;

        public ViewHolder(@NonNull PopupPinMultiSelectDropdownItemBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            binding.getRoot().setOnClickListener(v -> {
                int position = getBindingAdapterPosition();
                if (position == RecyclerView.NO_POSITION) return;
                toggle(objects.get(position));
            });
        }

        public void refresh(PinMultiSelect.MultiSelectObject object) {
            boolean selected = selectedValues.contains(object.value());
            binding.title.setText(object.title());
            binding.check.setChecked(selected);
            binding.getRoot().setChecked(selected);
        }
    }
}
