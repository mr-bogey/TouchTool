package top.bogey.touch_tool.ui.blueprint.selecter.gamepad;

import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import java.util.Objects;

import top.bogey.touch_tool.databinding.ItemGamepadKeyBinding;
import top.bogey.touch_tool.databinding.ItemGamepadKeyHeaderBinding;
import top.bogey.touch_tool.utils.DisplayUtil;

/**
 * 配置弹窗的按键列表：按逻辑键分组（分组头 + 按键行），身份只认逻辑键 code，
 * 选中/可用/文案全部由弹窗状态计算后下发，行被回收复用也不会串状态。
 */
public class GamepadKeyAdapter extends ListAdapter<GamepadKeyAdapter.Row, RecyclerView.ViewHolder> {
    private static final int TYPE_HEADER = 0;
    private static final int TYPE_KEY = 1;

    public interface OnKeyClickListener {
        void onKeyClick(Row row);
    }

    private static final DiffUtil.ItemCallback<Row> DIFF = new DiffUtil.ItemCallback<>() {
        @Override
        public boolean areItemsTheSame(@NonNull Row oldItem, @NonNull Row newItem) {
            return oldItem.type() == newItem.type() && Objects.equals(oldItem.code(), newItem.code());
        }

        @Override
        public boolean areContentsTheSame(@NonNull Row oldItem, @NonNull Row newItem) {
            return oldItem.equals(newItem);
        }
    };

    private final OnKeyClickListener listener;

    public GamepadKeyAdapter(OnKeyClickListener listener) {
        super(DIFF);
        this.listener = listener;
    }

    @Override
    public int getItemViewType(int position) {
        return getItem(position).type() == Row.Type.HEADER ? TYPE_HEADER : TYPE_KEY;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_HEADER) {
            return new HeaderHolder(ItemGamepadKeyHeaderBinding.inflate(inflater, parent, false));
        }
        return new KeyHolder(ItemGamepadKeyBinding.inflate(inflater, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Row row = getItem(position);
        if (holder instanceof HeaderHolder headerHolder) {
            headerHolder.bind(row);
        } else if (holder instanceof KeyHolder keyHolder) {
            keyHolder.bind(row);
        }
    }

    private static final class HeaderHolder extends RecyclerView.ViewHolder {
        private final ItemGamepadKeyHeaderBinding binding;

        HeaderHolder(ItemGamepadKeyHeaderBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(Row row) {
            binding.getRoot().setText(row.title());
        }
    }

    private final class KeyHolder extends RecyclerView.ViewHolder {
        private final ItemGamepadKeyBinding binding;
        private final int selectedColor;

        KeyHolder(ItemGamepadKeyBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            selectedColor = DisplayUtil.getAttrColor(binding.getRoot().getContext(),
                    com.google.android.material.R.attr.colorSecondaryContainer);
        }

        void bind(Row row) {
            binding.label.setText(row.title());
            binding.hint.setText(row.hint());
            binding.hint.setVisibility(row.hint() == null || row.hint().isEmpty() ? View.GONE : View.VISIBLE);
            binding.check.setChecked(row.selected());
            itemView.setAlpha(row.available() ? 1f : 0.45f);
            itemView.setClickable(row.available());
            itemView.setFocusable(row.available());
            itemView.setBackgroundColor(row.selected() ? selectedColor : Color.TRANSPARENT);
            itemView.setOnClickListener(v -> {
                if (!row.available()) return;
                listener.onKeyClick(row);
            });
        }
    }

    public record Row(Type type, String code, String title, String hint, boolean selected, boolean available) {
        public enum Type {
            HEADER, KEY
        }

        public static Row header(String title) {
            return new Row(Type.HEADER, null, title, "", false, true);
        }

        public static Row key(String code, String title, String hint, boolean selected, boolean available) {
            return new Row(Type.KEY, code, title, hint, selected, available);
        }
    }
}
