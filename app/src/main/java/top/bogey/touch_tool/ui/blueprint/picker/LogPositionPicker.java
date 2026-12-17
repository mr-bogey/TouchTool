package top.bogey.touch_tool.ui.blueprint.picker;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.Rect;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.normal.LoggerAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.databinding.FloatPickerLogPositionBinding;
import top.bogey.touch_tool.databinding.FloatToastBinding;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.FloatPositionMath;
import top.bogey.touch_tool.utils.callback.ResultCallback;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

// 输出日志卡片的位置选择：拖动预览提示框，保存「对齐点」的屏幕绝对坐标。
// 屏幕基准固定左上角，位置不再相对某个屏幕锚点；对齐点决定提示框哪个点固定、文字变长时往哪边伸缩。
@SuppressLint("ViewConstructor")
public class LogPositionPicker extends FullScreenPicker<Point> {
    private static final int PREVIEW_TEXT_LIMIT = 30;

    private final LoggerAction action;
    private final FloatPickerLogPositionBinding binding;
    private final FloatToastBinding toastBinding;
    private final Paint bitmapPaint;
    private final Paint markerPaint;

    private int toastX, toastY;
    private float dragX, dragY;
    private boolean placed = false;

    public LogPositionPicker(@NonNull Context context, LoggerAction action, ResultCallback<Point> callback) {
        super(context, callback);
        this.action = action;
        editable = false;
        // 位置预览要贴着蓝图选，和节点/坐标选择器不同：不把应用压到后台，
        // 截屏取的是蓝图本身，松手也不会把应用再切回来
        floatCallback = new LogPositionPickerCallback(this);

        binding = FloatPickerLogPositionBinding.inflate(LayoutInflater.from(context), this, true);
        toastBinding = FloatToastBinding.inflate(LayoutInflater.from(context));
        toastBinding.title.setText(getPreviewText());
        // 给预览框一圈描边，避免和截图里的真实界面混在一起
        toastBinding.getRoot().setStrokeWidth((int) DisplayUtil.dp2px(context, 2));
        toastBinding.getRoot().setStrokeColor(DisplayUtil.getAttrColor(context, androidx.appcompat.R.attr.colorPrimary));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        binding.toastLayer.addView(toastBinding.getRoot(), params);
        initDrag();

        bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        bitmapPaint.setFilterBitmap(true);
        bitmapPaint.setDither(true);

        markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        markerPaint.setStyle(Paint.Style.STROKE);
        markerPaint.setColor(DisplayUtil.getAttrColor(context, androidx.appcompat.R.attr.colorPrimary));
        markerPaint.setStrokeWidth(DisplayUtil.dp2px(context, 2));

        binding.backButton.setOnClickListener(v -> dismiss());
        binding.saveButton.setOnClickListener(v -> {
            if (callback != null) callback.onResult(calculateAnchorPoint());
            dismiss();
        });
    }

    // 预览文本取日志针脚的静态值；连线后的实际文本在运行前未知，用固定文案兜底
    private String getPreviewText() {
        PinString logPinValue = action.getLogPin().getValue(PinString.class);
        String text = logPinValue == null ? null : logPinValue.getValue();
        if (text == null || text.trim().isEmpty()) {
            return getContext().getString(R.string.log_position_preview_text);
        }
        text = text.replace('\n', ' ').trim();
        if (text.length() > PREVIEW_TEXT_LIMIT) {
            text = text.substring(0, PREVIEW_TEXT_LIMIT) + "…";
        }
        return text;
    }

    private void initDrag() {
        toastBinding.getRoot().setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    dragX = event.getRawX() - toastX;
                    dragY = event.getRawY() - toastY;
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                }
                case MotionEvent.ACTION_MOVE -> moveToast(
                        Math.round(event.getRawX() - dragX),
                        Math.round(event.getRawY() - dragY));
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
                }
                default -> {
                }
            }
            return true;
        });
    }

    // 按当前对齐点把绝对坐标还原成预览框左上角
    private void placeInitial() {
        Point anchorPoint = action.getShowPos();
        int width = toastBinding.getRoot().getWidth();
        int height = toastBinding.getRoot().getHeight();
        moveToast(
                FloatPositionMath.toastLeft(anchorPoint.x, width, action.getAnchor()),
                FloatPositionMath.toastTop(anchorPoint.y, height, action.getAnchor()));
    }

    // 拖动只改预览框位置，保存时再由对齐点反推绝对坐标，运行时会与预览的锚点重合
    private void moveToast(int x, int y) {
        int width = toastBinding.getRoot().getWidth();
        int height = toastBinding.getRoot().getHeight();
        if (width <= 0 || height <= 0) return;

        // 与运行时 ToastFloatView 共用同一套夹取：先把左上角换成对齐点，夹进安全区后再换回左上角，
        // 预览就不会被拖进状态栏/导航栏，保存的坐标与运行时落点一致
        Point anchorPoint = new Point(
                FloatPositionMath.anchorX(x, width, action.getAnchor()),
                FloatPositionMath.anchorY(y, height, action.getAnchor()));
        Rect safe = DisplayUtil.getSafeArea(getContext());
        // location 是选择器窗口在屏幕上的偏移；全屏选择器通常为 0，这里按文档公式换算到同一坐标系
        safe.offset(location[0], location[1]);
        Point clamped = FloatPositionMath.clampAnchor(action.getAnchor(), anchorPoint, width, height, safe);
        toastX = FloatPositionMath.toastLeft(clamped.x, width, action.getAnchor());
        toastY = FloatPositionMath.toastTop(clamped.y, height, action.getAnchor());
        toastBinding.getRoot().setX(toastX - location[0]);
        toastBinding.getRoot().setY(toastY - location[1]);
        invalidate();
    }

    // 预览框对齐点的屏幕绝对坐标，就是卡片里保存的位置
    private Point calculateAnchorPoint() {
        int width = toastBinding.getRoot().getWidth();
        int height = toastBinding.getRoot().getHeight();
        return new Point(
                FloatPositionMath.anchorX(toastX, width, action.getAnchor()),
                FloatPositionMath.anchorY(toastY, height, action.getAnchor()));
    }

    private void tryPlaceInitial() {
        if (placed) return;
        if (toastBinding.getRoot().getWidth() <= 0 || toastBinding.getRoot().getHeight() <= 0) return;
        placed = true;
        placeInitial();
    }

    @Override
    protected void realShow() {
        // 等预览框完成测量再摆位置：此时宽高才不是 0；截图刚就绪，重绘一次
        toastBinding.getRoot().post(this::tryPlaceInitial);
        invalidate();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        tryPlaceInitial();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // 全屏窗口吃掉空白区域的触摸，避免穿透到下层界面
        return true;
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        Bitmap screenShot = screenInfo == null ? null : screenInfo.getScreenShot();
        if (screenShot != null) canvas.drawBitmap(screenShot, 0, 0, bitmapPaint);
        super.dispatchDraw(canvas);

        // 在预览框的对齐点上画一个圈，明确运行时哪个点固定
        int width = toastBinding.getRoot().getWidth();
        int height = toastBinding.getRoot().getHeight();
        if (width <= 0 || height <= 0) return;
        float x = toastX - location[0] + FloatPositionMath.anchorOffsetX(width, action.getAnchor());
        float y = toastY - location[1] + FloatPositionMath.anchorOffsetY(height, action.getAnchor());
        canvas.drawCircle(x, y, DisplayUtil.dp2px(getContext(), 5), markerPaint);
    }

    // 通用 FullScreenPicker 的回调会把应用压到后台（方便选别的应用里的坐标）；
    // 位置预览只需要当前蓝图，因此保留「隐藏其它浮窗 + 首次截屏」，去掉前后台切换
    private static class LogPositionPickerCallback extends FullScreenPickerCallback {
        private final LogPositionPicker picker;
        private boolean first = true;

        public LogPositionPickerCallback(LogPositionPicker picker) {
            super(picker);
            this.picker = picker;
        }

        @Override
        public void onShow(String tag) {
            if (first) {
                // 先把自己也藏起来再截屏，否则预览框会被拍进背景图，拖动后留下一个残影；
                // picker.onShow() 截完会用 FloatWindow.show(tag) 重新显示
                first = false;
                FloatWindow.hideAll(null);
                picker.onShow();
            } else {
                FloatWindow.hideAll(tag);
            }
        }

        @Override
        public void onDismiss() {
            // 应用始终在前台，不需要 moveTaskToFront；但仍要恢复被 hideAll 藏起来的其它浮窗
            FloatWindow.showLast();
        }
    }
}
