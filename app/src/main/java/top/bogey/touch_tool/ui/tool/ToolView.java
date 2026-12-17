package top.bogey.touch_tool.ui.tool;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinColor;
import top.bogey.touch_tool.databinding.ViewToolBinding;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.ui.blueprint.picker.ColorPickerPreview;
import top.bogey.touch_tool.ui.blueprint.picker.NodePickerPreview;
import top.bogey.touch_tool.ui.custom.float_view.DisplayPreviewFloatView;
import top.bogey.touch_tool.ui.tool.app_info.AppInfoFloatView;
import top.bogey.touch_tool.ui.tool.log.LogFloatView;

public class ToolView extends Fragment {
    public static final String TOOL_CAPTURE_SERVICE = "capture_service";
    public static final String TOOL_PACKAGE_ACTIVITY = "package_activity";
    public static final String TOOL_NODE_PICKER = "node_picker";
    public static final String TOOL_COLOR_PICKER = "color_picker";
    public static final String TOOL_RUNNING_LOG = "running_log";
    public static final String TOOL_MODEL_MANAGER = "model_manager";
    public static final String TOOL_INSTALLED_PLUGIN = "installed_plugin";

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        ViewToolBinding binding = ViewToolBinding.inflate(inflater, container, false);

        List<ToolItem> items = new ArrayList<>();
        items.add(new ToolItem(TOOL_CAPTURE_SERVICE, R.drawable.icon_videocam, R.string.capture_service));
        items.add(new ToolItem(TOOL_MODEL_MANAGER, R.drawable.icon_detection_and_zone, R.string.model_manager));
        items.add(new ToolItem(TOOL_INSTALLED_PLUGIN, R.drawable.icon_extension, R.string.installed_plugin));
        items.add(new ToolItem(TOOL_PACKAGE_ACTIVITY, R.drawable.icon_apps, R.string.package_activity));
        items.add(new ToolItem(TOOL_NODE_PICKER, R.drawable.icon_widgets, R.string.node_picker));
        items.add(new ToolItem(TOOL_COLOR_PICKER, R.drawable.icon_palette, R.string.color_picker));
        items.add(new ToolItem(TOOL_RUNNING_LOG, R.drawable.icon_draw, R.string.running_log));
        items.add(new ToolItem("display_manager", R.drawable.icon_mobile, R.string.screen_manager,
                () -> startActivity(new android.content.Intent(requireContext(), top.bogey.touch_tool.ui.display.ScreenActivity.class))));
        // 只允许用户在工具页主动显示屏幕内容，不通过外部 open_tool 链接弹窗。
        items.add(new ToolItem("display_preview", R.drawable.icon_visibility, R.string.task_menu_display_preview,
                () -> {
                    if (checkService()) DisplayPreviewFloatView.toggleCurrent(requireContext());
                }));

        ToolViewAdapter adapter = new ToolViewAdapter(items);
        binding.toolList.setAdapter(adapter);

        return binding.getRoot();
    }

    public static void openTool(Context context, String toolName) {
        if (toolName == null || toolName.isEmpty()) return;

        switch (toolName) {
            case TOOL_CAPTURE_SERVICE -> {
                MainAccessibilityService service = MainApplication.getInstance().getService();
                if (service != null && service.isEnabled()) {
                    if (service.isCaptureEnabled()) {
                        service.stopCapture();
                    } else {
                        service.startCapture(null);
                    }
                }
            }
            case TOOL_MODEL_MANAGER -> MainActivity.openModelManagerView();
            case TOOL_INSTALLED_PLUGIN -> MainActivity.openInstalledPluginView();
            case TOOL_PACKAGE_ACTIVITY -> {
                if (!checkService()) return;
                new AppInfoFloatView(context).show();
            }
            case TOOL_NODE_PICKER -> {
                if (!checkService()) return;
                new NodePickerPreview(context, null, null).show();
            }
            case TOOL_COLOR_PICKER -> {
                if (!checkService()) return;
                new ColorPickerPreview(context, null, new PinColor.ColorInfo(0, 0, 0)).show();
            }
            case TOOL_RUNNING_LOG -> new LogFloatView(context).show();
        }
    }

    // 鏃犻殰纰嶆湇鍔℃病璧锋潵鏃舵偓娴獥鍔犱笉杩涘幓锛岀偣浜嗕細娌″弽搴旓紝杩欓噷鍏堝垽鏂苟鎻愮ず
    private static boolean checkService() {
        MainAccessibilityService service = MainApplication.getInstance().getService();
        // 浠呴潪绌轰笉澶燂細鏈嶅姟琚郴缁熷仠鐢ㄥ悗鍗曚緥杩樺湪锛屼絾绐楀彛 token 宸插け鏁堬紝鍔犵獥鍙ｄ細鎶?BadToken
        if (service != null && service.isConnected()) return true;
        Toast.makeText(MainApplication.getInstance(), R.string.app_setting_enable_error, Toast.LENGTH_SHORT).show();
        return false;
    }
}
