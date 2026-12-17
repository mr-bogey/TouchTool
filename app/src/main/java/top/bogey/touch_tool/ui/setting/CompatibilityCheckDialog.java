package top.bogey.touch_tool.ui.setting;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.databinding.DialogCompatibilityCheckBinding;
import top.bogey.touch_tool.databinding.DialogCompatibilityPanelBinding;
import top.bogey.touch_tool.databinding.ItemCompatibilityCheckBinding;
import top.bogey.touch_tool.databinding.ItemCompatibilityTotalBinding;
import top.bogey.touch_tool.service.display.DisplayFlags;
import top.bogey.touch_tool.ui.setting.widget.SettingRowCorner;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck.Item;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck.Report;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck.Severity;
import top.bogey.touch_tool.utils.selfcheck.CompatibilitySummary;

// 概览与原文共用一次自检结果，切换视图不会重新建屏。
public final class CompatibilityCheckDialog {
    private CompatibilityCheckDialog() {
    }

    // 设置主页入口。
    public static void show(Activity activity) {
        show(activity, null);
    }

    // 虚拟屏页面应用建议后同步刷新预设选择组。
    static void show(Activity activity, Runnable onPresetChanged) {
        // 缩小长报告的上下留白，旋转到横屏后仍能同时看到统计与明细。
        int inset = (int) DisplayUtil.dp2px(activity, 12);
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity)
                .setBackgroundInsetTop(inset)
                .setBackgroundInsetBottom(inset);
        LayoutInflater inflater = LayoutInflater.from(builder.getContext());
        // 滚动区只占按钮行以外的高度，避免系统按钮栏在窄屏堆叠后被裁切。
        DialogCompatibilityPanelBinding panel = DialogCompatibilityPanelBinding.inflate(inflater);
        DialogCompatibilityCheckBinding binding = panel.report;
        AlertDialog dialog = builder.setTitle(R.string.compatibility_check)
                .setView(panel.getRoot())
                .show();
        AtomicBoolean dismissed = new AtomicBoolean();
        dialog.setOnDismissListener(ignored -> dismissed.set(true));
        panel.close.setOnClickListener(v -> dialog.dismiss());
        Button copy = panel.copyJson;
        Button toggle = panel.toggle;

        ThreadUtil.execute(() -> {
            try {
                Report report = CompatibilityCheck.run(dismissed::get);
                if (report == null) return;
                String json = report.toJson();
                activity.runOnUiThread(() -> {
                    if (!dialog.isShowing() || activity.isFinishing() || activity.isDestroyed()) return;
                    binding.progress.setVisibility(View.GONE);
                    bindOverview(binding, inflater, report, onPresetChanged);
                    toggle.setEnabled(true);
                    toggle.setOnClickListener(v -> {
                        boolean original = binding.original.getVisibility() != View.VISIBLE;
                        if (original && binding.original.length() == 0) binding.original.setText(json);
                        binding.original.setVisibility(original ? View.VISIBLE : View.GONE);
                        binding.status.setVisibility(original ? View.GONE : View.VISIBLE);
                        binding.overview.setVisibility(original ? View.GONE : View.VISIBLE);
                        toggle.setText(original ? R.string.check_overview : R.string.check_original);
                        binding.getRoot().scrollTo(0, 0);
                    });
                    copy.setEnabled(true);
                    copy.setOnClickListener(v -> {
                        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
                        clipboard.setPrimaryClip(ClipData.newPlainText("TouchTool self-check", json));
                        Toast.makeText(activity, R.string.copy_tips, Toast.LENGTH_SHORT).show();
                    });
                });
            } catch (RuntimeException e) {
                AppLog.e("兼容性自检", "生成报告失败", e);
                activity.runOnUiThread(() -> {
                    if (dialog.isShowing() && !activity.isDestroyed() && !activity.isFinishing()) {
                        binding.progress.setVisibility(View.GONE);
                        binding.status.setText(R.string.check_error);
                    }
                });
            }
        });
    }

    // 按实际等级计数，避免将提醒合并到通过数。
    private static void bindOverview(DialogCompatibilityCheckBinding binding, LayoutInflater inflater,
                                     Report report, Runnable onPresetChanged) {
        Context context = inflater.getContext();
        String time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(report.time));
        binding.status.setText(context.getString(R.string.check_device,
                Build.BRAND, Build.MODEL, Build.VERSION.RELEASE, time));
        for (Severity level : Severity.values()) {
            ItemCompatibilityTotalBinding total = ItemCompatibilityTotalBinding.inflate(inflater, binding.totals, true);
            int count = report.count(level);
            total.label.setText(label(level));
            total.count.setText(String.valueOf(count));
            total.count.setTextColor(color(context, count == 0 ? Severity.SKIP : level));
        }
        bindPreset(binding, report.suggestedFlagsPreset, onPresetChanged);
        for (Item item : CompatibilitySummary.ordered(report)) {
            ItemCompatibilityCheckBinding row = ItemCompatibilityCheckBinding.inflate(inflater, binding.items, true);
            row.title.setText(CompatibilitySummary.title(item));
            row.detail.setText(CompatibilitySummary.detail(item));
            row.badge.setText(label(item.severity));
            int tint = color(context, item.severity);
            row.badge.setTextColor(tint);
            GradientDrawable background = new GradientDrawable();
            background.setCornerRadius(DisplayUtil.dp2px(context, 16));
            background.setColor(ColorUtils.setAlphaComponent(tint, 28));
            row.badge.setBackground(background);
        }
        SettingRowCorner.applyGroup(binding.items);
        binding.overview.setVisibility(View.VISIBLE);
    }

    // 只有预设不同才提供应用按钮，展示当前档位和目标档位。
    private static void bindPreset(DialogCompatibilityCheckBinding binding, int suggested, Runnable onPresetChanged) {
        Context context = binding.getRoot().getContext();
        String[] names = context.getResources().getStringArray(R.array.display_flags_preset);
        int current = DisplayFlags.clampPreset(SettingSaver.TASK_DISPLAY_FLAGS_PRESET.get());
        if (current == suggested) {
            binding.preset.setText(context.getString(R.string.check_preset_match, names[suggested]));
            binding.applyPreset.setVisibility(View.GONE);
            return;
        }
        binding.preset.setText(context.getString(R.string.check_preset_change, names[current], names[suggested]));
        binding.applyPreset.setOnClickListener(v -> {
            SettingSaver.TASK_DISPLAY_FLAGS_PRESET.set(suggested);
            if (onPresetChanged != null) onPresetChanged.run();
            bindPreset(binding, suggested, onPresetChanged);
        });
    }

    // 数量与条目共用中文等级。
    private static int label(Severity level) {
        return switch (level) {
            case PASS -> R.string.check_pass_label;
            case WARN -> R.string.check_warn_label;
            case FAIL -> R.string.check_fail_label;
            case SKIP -> R.string.check_skip_label;
        };
    }

    // 失败和跳过沿用主题色，通过和提醒分别适配昼夜模式。
    private static int color(Context context, Severity level) {
        return switch (level) {
            case PASS -> context.getColor(R.color.check_pass);
            case WARN -> context.getColor(R.color.check_warn);
            case FAIL -> DisplayUtil.getAttrColor(context, androidx.appcompat.R.attr.colorError);
            case SKIP -> DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant);
        };
    }
}
