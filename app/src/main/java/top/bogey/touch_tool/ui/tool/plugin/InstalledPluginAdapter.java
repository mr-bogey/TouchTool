package top.bogey.touch_tool.ui.tool.plugin;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.databinding.ViewToolInstalledPluginItemBinding;
import top.bogey.touch_tool.utils.AppUtil;

public class InstalledPluginAdapter extends RecyclerView.Adapter<InstalledPluginAdapter.ViewHolder> {
    private final List<InstalledPlugin> plugins = new ArrayList<>();

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(ViewToolInstalledPluginItemBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.refresh(plugins.get(position));
    }

    @Override
    public int getItemCount() {
        return plugins.size();
    }

    public void refresh(List<InstalledPlugin> pluginList) {
        plugins.clear();
        plugins.addAll(pluginList);
        notifyDataSetChanged();
    }

    public class ViewHolder extends RecyclerView.ViewHolder {
        private final Context context;
        private final PackageManager packageManager;
        private final ViewToolInstalledPluginItemBinding binding;

        public ViewHolder(@NonNull ViewToolInstalledPluginItemBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            context = binding.getRoot().getContext();
            packageManager = context.getPackageManager();

            // 点整行进系统的应用详情页，与工具页「应用信息」区分：这里只做跳转
            binding.getRoot().setOnClickListener(v -> {
                int index = getBindingAdapterPosition();
                if (index == RecyclerView.NO_POSITION) return;
                InstalledPlugin plugin = plugins.get(index);
                if (!AppUtil.gotoAppDetailView(context, plugin.getApplicationInfo().packageName)) {
                    Toast.makeText(context, R.string.installed_plugin_open_detail_failed, Toast.LENGTH_SHORT).show();
                }
            });
        }

        public void refresh(InstalledPlugin plugin) {
            ApplicationInfo applicationInfo = plugin.getApplicationInfo();
            binding.icon.setImageDrawable(applicationInfo.loadIcon(packageManager));
            binding.title.setText(applicationInfo.loadLabel(packageManager));
            binding.pluginType.setText(plugin.getTypeLabel(context));
            binding.packageName.setText(applicationInfo.packageName);
        }
    }
}
