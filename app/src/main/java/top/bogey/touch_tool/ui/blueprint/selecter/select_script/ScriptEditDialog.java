package top.bogey.touch_tool.ui.blueprint.selecter.select_script;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.databinding.DialogScriptEditBinding;
import top.bogey.touch_tool.script.api.ScriptApi;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.callback.StringResultCallback;
import top.bogey.touch_tool.utils.script.ScriptEngineHost;

// 脚本编辑器：全屏对话框 + 等宽编辑区；试运行走只读沙箱（不能写变量/执行任务/POST），最多 5 秒
public class ScriptEditDialog {
    private static final long PREVIEW_TIMEOUT_MS = 5000;

    private final Context context;
    private final String initial;
    private final StringResultCallback callback;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    private DialogScriptEditBinding binding;
    private AlertDialog dialog;
    private boolean testing;
    private int lastWindowHeight = -1;
    private ViewTreeObserver.OnGlobalLayoutListener heightListener;

    public ScriptEditDialog(Context context, String initial, StringResultCallback callback) {
        this.context = context;
        this.initial = initial;
        this.callback = callback;
    }

    public void show() {
        show(null);
    }

    public void show(Runnable onDismiss) {
        if (dialog != null) return;
        binding = DialogScriptEditBinding.inflate(LayoutInflater.from(context));
        binding.scriptEdit.setText(initial == null ? "" : initial);
        binding.scriptEdit.setSelection(binding.scriptEdit.length());

        dialog = new MaterialAlertDialogBuilder(context)
                .setView(binding.getRoot())
                .create();
        dialog.setOnShowListener(d -> {
            // 全屏编辑器：铺满窗口、去圆角背景，键盘弹出时让出空间
            Window window = dialog.getWindow();
            if (window != null) {
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                window.setBackgroundDrawable(new ColorDrawable(DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorSurface)));
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            }
            binding.scriptClose.setOnClickListener(v -> dialog.dismiss());
            binding.scriptSave.setOnClickListener(v -> save());
            binding.scriptSample.setOnClickListener(v -> insertSample());
            binding.scriptTest.setOnClickListener(v -> test());
            binding.scriptEdit.requestFocus();
            // AlertDialog 的自定义面板默认按内容 wrap，这里把根布局高度贴到窗口可见区域，让编辑区吃掉剩余空间
            heightListener = () -> {
                Window current = dialog.getWindow();
                if (current == null) return;
                Rect frame = new Rect();
                current.getDecorView().getWindowVisibleDisplayFrame(frame);
                int height = frame.height();
                if (height <= 0 || height == lastWindowHeight) return;
                lastWindowHeight = height;
                ViewGroup.LayoutParams params = binding.getRoot().getLayoutParams();
                if (params != null) {
                    params.height = height;
                    binding.getRoot().setLayoutParams(params);
                }
            };
            binding.getRoot().getViewTreeObserver().addOnGlobalLayoutListener(heightListener);
        });
        // 编辑中的长脚本误触外面就丢了，关掉外部点击关闭；返回键仍可退出
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(d -> {
            if (heightListener != null && binding.getRoot().getViewTreeObserver().isAlive()) {
                binding.getRoot().getViewTreeObserver().removeOnGlobalLayoutListener(heightListener);
                heightListener = null;
            }
            cancelled.set(true);
            if (onDismiss != null) onDismiss.run();
        });
        dialog.show();
    }

    private void save() {
        String text = binding.scriptEdit.getText().toString();
        if (callback != null) callback.onResult(text);
        dialog.dismiss();
    }

    // 示例插到光标处；空编辑区直接填入，非空时用换行与原文隔开
    private void insertSample() {
        String sample = context.getString(R.string.script_edit_sample_code);
        EditText edit = binding.scriptEdit;
        int start = Math.max(edit.getSelectionStart(), 0);
        int end = Math.max(edit.getSelectionEnd(), 0);
        if (start > end) {
            int temp = start;
            start = end;
            end = temp;
        }
        String text = edit.getText().toString();
        if (!text.isEmpty()) {
            sample = (start > 0 && text.charAt(start - 1) != '\n' ? "\n" : "") + sample
                    + (start < text.length() && text.charAt(start) != '\n' ? "\n" : "");
        }
        edit.getText().replace(start, end, sample);
    }

    private void test() {
        if (testing) return;
        String script = binding.scriptEdit.getText().toString();
        if (script.trim().isEmpty()) {
            showResult(context.getString(R.string.script_edit_no_result), false);
            return;
        }

        testing = true;
        binding.scriptTest.setEnabled(false);
        binding.scriptTest.setText(R.string.script_edit_testing);
        binding.scriptResultCard.setVisibility(View.VISIBLE);
        binding.scriptResult.setText("");

        List<String> logs = Collections.synchronizedList(new ArrayList<>());
        ScriptApi api = ScriptApi.preview(PREVIEW_TIMEOUT_MS, logs::add);
        long startedAt = SystemClock.elapsedRealtime();
        ThreadUtil.execute(() -> {
            ScriptEngineHost.Result result = ScriptEngineHost.executeFunction(script, Map.of("api", api), PREVIEW_TIMEOUT_MS, cancelled::get);
            long elapsed = SystemClock.elapsedRealtime() - startedAt;
            new Handler(Looper.getMainLooper()).post(() -> finishTest(result, logs, elapsed));
        });
    }

    private void finishTest(ScriptEngineHost.Result result, List<String> logs, long elapsed) {
        testing = false;
        if (dialog == null || !dialog.isShowing()) return;
        binding.scriptTest.setEnabled(true);
        binding.scriptTest.setText(R.string.script_edit_test);

        boolean failed = result == null || result.error != null;
        StringBuilder builder = new StringBuilder();
        if (result == null) {
            builder.append(context.getString(R.string.script_edit_error, "脚本执行结果为空"));
        } else if (result.error != null) {
            builder.append(context.getString(R.string.script_edit_error, result.error));
        } else if (result.value == null || result.value.isEmpty() || "undefined".equals(result.value)) {
            builder.append(context.getString(R.string.script_edit_no_result));
        } else {
            builder.append(context.getString(R.string.script_edit_result, result.value));
        }
        builder.append('\n').append(context.getString(R.string.script_edit_elapsed, elapsed));

        List<String> snapshot;
        synchronized (logs) {
            snapshot = new ArrayList<>(logs);
        }
        if (!snapshot.isEmpty()) {
            builder.append('\n').append(context.getString(R.string.script_edit_logs));
            for (String line : snapshot) builder.append('\n').append(line);
        }
        showResult(builder.toString(), failed);
    }

    private void showResult(String text, boolean failed) {
        binding.scriptResultCard.setVisibility(View.VISIBLE);
        binding.scriptResult.setText(text);
        int color = DisplayUtil.getAttrColor(context, failed
                ? androidx.appcompat.R.attr.colorError
                : com.google.android.material.R.attr.colorOnSurface);
        binding.scriptResult.setTextColor(color);
    }
}
