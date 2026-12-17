package top.bogey.touch_tool.ui.tool.plugin;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.databinding.ViewToolInstalledPluginBinding;
import top.bogey.touch_tool.ui.MainActivity;

public class InstalledPluginView extends Fragment {
    private ViewToolInstalledPluginBinding binding;
    private InstalledPluginAdapter adapter;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        MainActivity activity = (MainActivity) requireActivity();

        binding = ViewToolInstalledPluginBinding.inflate(inflater, container, false);
        binding.toolBar.setNavigationOnClickListener(v -> activity.getOnBackPressedDispatcher().onBackPressed());

        adapter = new InstalledPluginAdapter();
        binding.pluginList.setAdapter(adapter);

        binding.emptyBox.setVisibility(View.GONE);
        binding.refreshButton.setOnClickListener(v -> refresh());

        // 有插件时也要能刷新：右上角放一个刷新按钮，空态的刷新按钮只负责首次发现
        binding.toolBar.inflateMenu(R.menu.menu_tool_installed_plugin);
        binding.toolBar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.refresh) {
                refresh();
                return true;
            }
            return false;
        });

        refresh();
        return binding.getRoot();
    }

    // 重新枚举已安装的 OCR / YOLO 插件应用，并按结果切换列表/空态
    private void refresh() {
        if (binding == null) return;
        List<InstalledPlugin> plugins = InstalledPluginLoader.load(requireContext());
        adapter.refresh(plugins);
        boolean empty = plugins.isEmpty();
        binding.emptyBox.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.pluginList.setVisibility(empty ? View.GONE : View.VISIBLE);
    }
}
