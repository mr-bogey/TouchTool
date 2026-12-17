package top.bogey.touch_tool.ui.blueprint.selecter.select_app;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.text.Editable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinApplications;
import top.bogey.touch_tool.databinding.DialogSelectAppBinding;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

public class SelectAppDialog extends BottomSheetDialog {
    private final PinApplications applications;
    private final SelectAppDialogAdapter adapter;

    private final DialogSelectAppBinding binding;
    private String searchString;
    private final boolean displayMode;

    // 虚拟屏沿用应用针脚的网格和搜索，单选包名后立即返回。
    public static void pickForDisplay(Context context, Consumer<String> onPick) {
        PinApplications selection = new PinApplications(PinSubType.SINGLE_APP);
        new SelectAppDialog(context, selection, null, onPick).show();
    }

    public SelectAppDialog(Context context, PinApplications applications, BooleanResultCallback callback) {
        this(context, applications, callback, null);
    }

    private SelectAppDialog(Context context, PinApplications applications,
                            BooleanResultCallback callback, Consumer<String> onPick) {
        super(context);
        displayMode = onPick != null;
        this.applications = applications;
        adapter = new SelectAppDialogAdapter(applications, displayMode ? result -> {
            if (applications.isEmpty()) return;
            dismiss();
            onPick.accept(applications.getPackageNames().get(0));
        } : callback);

        binding = DialogSelectAppBinding.inflate(LayoutInflater.from(getContext()));
        setContentView(binding.getRoot());

        BottomSheetBehavior<FrameLayout> behavior = getBehavior();
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);

        binding.appIconBox.setAdapter(adapter);
        binding.includeSystem.setChecked(displayMode);
        refreshApps();

        binding.searchEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                searchString = s.toString();
                refreshApps();
            }
        });

        // 横屏键盘占用较多高度，搜索键收起键盘，保留筛选结果。
        binding.searchEdit.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            view.getContext().getSystemService(InputMethodManager.class)
                    .hideSoftInputFromWindow(view.getWindowToken(), 0);
            view.clearFocus();
            return true;
        });

        binding.includeSystem.setOnCheckedChangeListener((button, checked) -> refreshApps());

        // 取当前窗口尺寸，管理页可独立于主界面打开。
        View window = context instanceof Activity activity ? activity.getWindow().getDecorView() : null;
        var size = DisplayUtil.getScreenSize(context);
        int width = window != null && window.getWidth() > 0 ? window.getWidth() : size.getWidth();
        int height = window != null && window.getHeight() > 0 ? window.getHeight() : size.getHeight();
        behavior.setMaxWidth(width);
        DisplayUtil.setViewHeight(binding.getRoot(), (int) (height * (width > height ? 0.92f : 0.80f)));
    }

    // 分享和快捷方式使用各自的过滤条件，虚拟屏只展示含 Activity 的包。
    private void refreshApps() {
        boolean includeSystemApp = binding.includeSystem.isChecked();
        List<PackageInfo> apps;
        if (applications.isShared()) {
            apps = TaskInfoSummary.getInstance().findSendApps(searchString, includeSystemApp);
        } else if (applications.isShortcut()) {
            apps = TaskInfoSummary.getInstance().findShortcutApps(searchString, includeSystemApp);
        } else {
            apps = TaskInfoSummary.getInstance().findApps(searchString, includeSystemApp);
        }
        if (displayMode) {
            apps.removeIf(info -> info.applicationInfo == null || info.activities == null || info.activities.length == 0);
            // 排序期间每个包仅读取一次应用名，卸载中的包回退到包名。
            Map<String, String> labels = new HashMap<>();
            apps.sort(Comparator.comparing(info -> labels.computeIfAbsent(info.packageName,
                    key -> appLabel(info)), String.CASE_INSENSITIVE_ORDER));
        }
        binding.resultCount.setText(getContext().getString(R.string.app_picker_count, apps.size()));
        if (!applications.isSingle() && (searchString == null || searchString.isEmpty())) {
            PackageInfo info = new PackageInfo();
            info.packageName = getContext().getString(R.string.common_package);
            apps.add(0, info);
        }

        List<String> packageNames = applications.getPackageNames();
        int index = 0;
        int i = 0;
        while (i < apps.size()) {
            PackageInfo packageInfo = apps.get(i);
            if (packageNames.contains(packageInfo.packageName)) {
                apps.add(index, apps.remove(i));
                index++;
            }
            i++;
        }

        binding.empty.setVisibility(apps.isEmpty() ? View.VISIBLE : View.GONE);
        binding.appIconBox.setVisibility(apps.isEmpty() ? View.GONE : View.VISIBLE);
        adapter.refreshApps(apps);
        binding.appIconBox.scrollToPosition(0);
    }

    private String appLabel(PackageInfo info) {
        try {
            return info.applicationInfo.loadLabel(getContext().getPackageManager()).toString();
        } catch (RuntimeException ignored) {
            return info.packageName;
        }
    }
}
