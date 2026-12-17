package top.bogey.touch_tool.ui.blueprint.picker;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.widget.Toast;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.image.FindImageAction;
import top.bogey.touch_tool.bean.action.image.ImageMatchPins;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.databinding.FloatPickerImagePreviewBinding;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.custom.float_view.TouchPathFloatView;
import top.bogey.touch_tool.ui.custom.ChoiceMenu;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.vision.VisionEngine;
import top.bogey.touch_tool.utils.MatchResult;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.callback.ResultCallback;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

@SuppressLint("ViewConstructor")
public class ImagePickerPreview extends BasePicker<Bitmap> {
    private final FloatPickerImagePreviewBinding binding;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Bitmap template;
    private boolean test;
    private final ImagePreviewSettings settings;
    private ImageMatchPins.Preview preview;
    private ImageMatchPins.Mode mode;
    private volatile int requestId;
    private boolean measuring;
    private boolean scopeRegion;
    private Rect testArea;

    public ImagePickerPreview(@NonNull Context context, ResultCallback<Bitmap> callback, Bitmap image,
                              ImageMatchPins cardOptions) {
        super(context, callback);
        editable = true;
        binding = FloatPickerImagePreviewBinding.inflate(LayoutInflater.from(context), this, true);
        ImageMatchPins options = cardOptions == null ? new FindImageAction().imageOptions() : cardOptions;
        preview = new ImageMatchPins.Preview(options);
        settings = new ImagePreviewSettings(binding.settings, options, this::closeSettings);
        mode = options.selected();
        VisionEngine.Options initial = options.resolve(null, mode);
        testArea = initial.area();
        scopeRegion = testArea != null;
        binding.threshold.setText(getResources().getString(R.string.vision_preview_threshold, initial.similarity()));
        binding.linkedHint.setVisibility(options.hasLinkedInputs() ? VISIBLE : GONE);
        setTemplate(image);

        binding.switchButton.setOnClickListener(v -> {
            requestId++;
            test = !test;
            binding.title.setText(test ? R.string.vision_preview_title : R.string.picker_image_title);
            binding.switchButton.setContentDescription(getResources().getString(
                    test ? R.string.picker_image_title : R.string.vision_preview_title));
            binding.current.setVisibility(test ? GONE : VISIBLE);
            binding.testBox.setVisibility(test ? VISIBLE : GONE);
            binding.parametersButton.setVisibility(test ? VISIBLE : GONE);
            if (test) runTest();
        });
        binding.backButton.setOnClickListener(v -> dismiss());
        binding.saveButton.setOnClickListener(v -> {
            if (callback != null) callback.onResult(template);
            dismiss();
        });
        binding.pickerButton.setOnClickListener(v -> {
            requestId++;
            new ImagePicker(context, result -> {
                if (result != null) setTemplate(result);
                if (test) retestAfterPicker();
            }, template).show();
        });

        List<String> modes = new ArrayList<>();
        Collections.addAll(modes, getResources().getStringArray(R.array.vision_modes));
        if (mode == ImageMatchPins.Mode.LEGACY) modes.add(getResources().getString(R.string.vision_legacy));
        binding.spinner.setText(modes.get(mode.ordinal()));
        binding.spinner.setOnClickListener(v -> ChoiceMenu.show(v, modes, mode.ordinal(), position -> {
            mode = ImageMatchPins.Mode.values()[position];
            preview.select(mode);
            binding.spinner.setText(modes.get(position));
            runTest();
        }));
        binding.threshold.setOnClickListener(v -> openSettings());
        binding.parametersButton.setOnClickListener(v -> openSettings());

        binding.scopeFullButton.setOnClickListener(v -> setScope(false));
        binding.scopeRegionButton.setOnClickListener(v -> {
            if (testArea == null) openRegionPicker();
            else setScope(true);
        });
        binding.regionSelectButton.setOnClickListener(v -> openRegionPicker());
        binding.copyAreaButton.setOnClickListener(v -> {
            if (testArea == null) return;
            PinView.copyPinValue(new PinArea(new Rect(testArea)));
            Toast.makeText(getContext(), R.string.copy_tips, Toast.LENGTH_SHORT).show();
        });
        binding.pasteAreaButton.setOnClickListener(v -> {
            if (PinView.peekCopyValue() instanceof PinArea && PinView.consumeCopyValue() instanceof PinArea area) {
                updateArea(area.getRegionOrNull());
                runTest();
            } else {
                Toast.makeText(getContext(), R.string.vision_preview_no_area, Toast.LENGTH_SHORT).show();
            }
        });
        applyScope();
        binding.benchButton.setOnClickListener(v -> {
            if (measuring) {
                requestId++;
                showResult(ImagePreviewResult.failure(R.string.cancel));
                return;
            }
            ChoiceMenu.show(v, java.util.Arrays.asList(getResources().getStringArray(R.array.vision_runs)), -1,
                    index -> runTest(false, new int[]{0, 10, 100, 1000}[index]));
        });
        binding.matchButton.setOnClickListener(v -> runTest());
        binding.touchButton.setOnClickListener(v -> runTest(true));
    }

    // 选图与测试共用同一张模板，保存时只回传图片。
    private void setTemplate(Bitmap image) {
        template = image;
        binding.current.setImageBitmap(image);
        binding.targetImage.setImageBitmap(image);
    }


    // 在同一悬浮窗内切换编辑页，不叠加窗口高度。
    private void openSettings() {
        settings.edit(preview.copy(), mode);
        binding.header.setVisibility(GONE);
        binding.testBox.setVisibility(GONE);
        binding.footer.setVisibility(GONE);
        binding.settings.getRoot().setVisibility(VISIBLE);
    }

    // 取消时复用原结果，应用时等待软键盘退场后重新识别。
    private void closeSettings(ImageMatchPins.Preview result) {
        var helper = FloatWindow.getHelper(tag);
        if (helper != null) helper.setFocusable(false, false);
        binding.settings.getRoot().setVisibility(GONE);
        binding.header.setVisibility(VISIBLE);
        binding.testBox.setVisibility(VISIBLE);
        binding.footer.setVisibility(VISIBLE);
        if (result == null) return;
        preview = result;
        binding.threshold.setText(getResources().getString(R.string.vision_preview_threshold, preview.resolve().similarity()));
        retestAfterPicker();
    }

    @Override
    public void dismiss() {
        requestId++;
        super.dismiss();
    }

    @Override
    protected void onDetachedFromWindow() {
        requestId++;
        main.removeCallbacksAndMessages(null);
        super.onDetachedFromWindow();
    }

    // 打开选区时撤销旧请求，避免后台结果盖住框选窗口。
    private void openRegionPicker() {
        requestId++;
        Rect rect = testArea == null ? DisplayUtil.getScreenArea(getContext()) : new Rect(testArea);
        FloatWindow.hide(tag);
        new AreaPicker(getContext(), result -> {
            if (result != null) updateArea(result);
            retestAfterPicker();
        }, rect).show();
    }

    // 等选择器退场后再截屏，期间切回选图或开始新测试都会取消本次重测。
    private void retestAfterPicker() {
        int id = ++requestId;
        setRunning(true);
        main.postDelayed(() -> {
            if (isCurrent(id)) runTest();
        }, 250);
    }

    // 框选和粘贴一致地把整屏区域还原为全屏模式。
    private void updateArea(Rect value) {
        Rect screen = DisplayUtil.getScreenArea(getContext());
        testArea = value == null || value.isEmpty() || (value.left <= 0 && value.top <= 0
                && value.right >= screen.width() - 2 && value.bottom >= screen.height() - 2) ? null : new Rect(value);
        scopeRegion = testArea != null;
        applyScope();
    }

    // 临时切到全屏时仍保留上一次选区。
    private void setScope(boolean region) {
        if (scopeRegion == region) return;
        scopeRegion = region;
        applyScope();
        runTest();
    }

    // 高亮当前实际参与识别的范围。
    private void applyScope() {
        binding.scopeFullButton.setChecked(!scopeRegion);
        binding.scopeRegionButton.setChecked(scopeRegion);
        binding.regionSelectButton.setText(testArea == null ? R.string.picker_test_region_select : R.string.picker_test_region_reselect);
        binding.copyAreaButton.setEnabled(testArea != null);
    }

    // 测试中禁用重复提交，切换参数仍可发起新请求。
    private void setRunning(boolean running) {
        boolean ready = !running && template != null && !template.isRecycled();
        if (!running) measuring = false;
        binding.benchButton.setEnabled(ready || measuring);
        binding.benchButton.setText(measuring ? R.string.vision_stop : R.string.vision_bench);
        binding.matchButton.setEnabled(ready);
        binding.touchButton.setEnabled(ready);
        binding.progress.setVisibility(running ? VISIBLE : GONE);
        if (running) {
            binding.timings.setVisibility(GONE);
            binding.matchedImage.setImageDrawable(null);
            binding.resultTitle.setText(R.string.vision_preview_result);
            binding.similarity.setText(R.string.vision_preview_running);
        }
    }

    // 过期请求不得修改新窗口或执行点击。
    private boolean isCurrent(int id) {
        return id == requestId && test && isAttachedToWindow();
    }

    // 切换参数只影响预览，不修改卡片。
    private void runTest() {
        runTest(false);
    }

    // 普通识别截完图即恢复窗口，测试点击则等手势结束再恢复，避免点到浮窗。
    private void runTest(boolean touch) {
        runTest(touch, 1);
    }

    // 测速只获取一份截图，切换方式、停止或退出时让旧请求在轮次之间退出。
    private void runTest(boolean touch, int count) {
        measuring = count != 1;
        int id = ++requestId;
        Bitmap target = template;
        if (target == null || target.isRecycled()) {
            showResult(ImagePreviewResult.failure(R.string.vision_preview_empty));
            return;
        }
        VisionEngine.Options params = preview.resolve();
        Rect area = scopeRegion ? testArea : null;
        float density = getResources().getDisplayMetrics().density;
        setRunning(true);
        FloatWindow.hide(tag);
        main.postDelayed(() -> {
            if (!isCurrent(id)) return;
            MainAccessibilityService service = MainApplication.getInstance().getService();
            try {
                ThreadUtil.getExecutorService().execute(() -> {
                    long start = System.nanoTime();
                    try (var frame = service == null || !service.isEnabled() ? null : service.acquireScreenFrame()) {
                        long capture = System.nanoTime() - start;
                        Bitmap screen = frame == null ? null : frame.bitmap();
                        if (!touch) main.post(() -> {
                            if (isCurrent(id)) FloatWindow.show(tag);
                        });
                        ImagePreviewResult result = ImagePreviewResult.measure(screen, target, params, area, density,
                                count, capture, () -> id != requestId, done -> main.post(() -> {
                                    if (isCurrent(id)) binding.similarity.setText(done + " / " + count);
                                }));
                        main.post(() -> finishTest(id, result, touch, service));
                    } catch (RuntimeException e) {
                        AppLog.e(e);
                        main.post(() -> finishTest(id, ImagePreviewResult.failure(R.string.vision_preview_error), touch, service));
                    }
                });
            } catch (RejectedExecutionException busy) {
                FloatWindow.show(tag);
                showResult(ImagePreviewResult.failure(R.string.vision_busy));
            }
        }, 100);
    }

    // 只有本次重新截屏命中的位置才可以点击。
    private void finishTest(int id, ImagePreviewResult result, boolean touch, MainAccessibilityService service) {
        if (!isCurrent(id)) return;
        showResult(result);
        MatchResult best = result.outcome().first();
        if (!touch || best == null) {
            if (!isShown()) FloatWindow.show(tag);
            return;
        }
        if (service == null || !service.isEnabled()) {
            finishTouch(id, false);
            return;
        }
        int x = best.area.centerX(), y = best.area.centerY();
        Runnable timeout = () -> finishTouch(id, false);
        main.postDelayed(timeout, 1500);
        try {
            service.runGesture(x, y, 50, success -> {
                main.removeCallbacks(timeout);
                if (isCurrent(id) && success) TouchPathFloatView.showGesture(x, y);
                finishTouch(id, success);
            });
        } catch (RuntimeException e) {
            AppLog.e(e);
            main.removeCallbacks(timeout);
            finishTouch(id, false);
        }
    }

    // 系统取消手势或未回调时也要恢复悬浮窗。
    private void finishTouch(int id, boolean success) {
        if (!isCurrent(id)) return;
        requestId++;
        FloatWindow.show(tag);
        Toast.makeText(getContext(), success ? R.string.vision_preview_touch_done
                : R.string.vision_preview_touch_failed, Toast.LENGTH_SHORT).show();
    }

    // 命中和失败都替换上次的图片与说明。
    void showResult(ImagePreviewResult result) {
        setRunning(false);
        binding.timings.setText(result.details());
        binding.timings.setVisibility(result.details().isEmpty() ? GONE : VISIBLE);
        if (result.thumbnail() == null) binding.matchedImage.setImageDrawable(null);
        else binding.matchedImage.setImageBitmap(result.thumbnail());
        VisionEngine.Outcome outcome = result.outcome();
        MatchResult best = outcome.first();
        if (best == null) {
            binding.resultTitle.setText(R.string.vision_preview_miss);
            binding.similarity.setText(outcome.elapsed() == 0 ? outcome.reason()
                    : getResources().getString(R.string.vision_preview_failed, outcome.reason(), outcome.elapsed()));
            return;
        }
        binding.resultTitle.setText(getResources().getString(R.string.vision_preview_hit,
                best.area.centerX(), best.area.centerY()));
        binding.similarity.setText(getResources().getString(R.string.vision_preview_info,
                (int) (best.value * 100), outcome.elapsed(), best.scale));
    }
}
