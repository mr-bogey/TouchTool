package top.bogey.touch_tool.ui.custom.float_view;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.util.Size;
import android.view.LayoutInflater;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.databinding.FloatToastBinding;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.FloatPositionMath;
import top.bogey.touch_tool.utils.ThemeUtil;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;


@SuppressLint("ViewConstructor")
public class ToastFloatView extends FrameLayout implements FloatInterface {
    private final FloatToastBinding binding;
    private final Handler handler;
    // 等待「本次文本」完成布局后再夹取定位；复用时要把上一次未执行的监听换掉
    private ViewTreeObserver.OnPreDrawListener pendingLayoutListener;

    public static void showToast(String msg, EAnchor anchor, EAnchor gravity, Point pos) {
        showToast(msg, anchor, gravity, pos, 1500);
    }

    // 底部居中的浮窗 Toast，带时长（毫秒）；默认 2 秒，供日志/提示类浮窗复用
    public static void showToast(String msg, long durationMs) {
        Size size = DisplayUtil.getScreenSize(MainApplication.getInstance());
        showToast(msg, EAnchor.BOTTOM_CENTER, EAnchor.BOTTOM_CENTER, new Point(0, -size.getHeight() / 5), durationMs);
    }

    public static void showToast(String msg) {
        showToast(msg, 2000);
    }

    // 按提示框上的锚点定位到屏幕绝对坐标（屏幕基准固定左上角，pos 直接就是锚点的屏幕坐标）
    public static void showToastAt(String msg, EAnchor anchor, Point absoluteAnchorPoint) {
        showToast(msg, anchor, EAnchor.TOP_LEFT, absoluteAnchorPoint);
    }

    private static void showToast(String msg, EAnchor anchor, EAnchor gravity, Point pos, long durationMs) {
        // 悬浮窗体系依赖无障碍服务；服务不在时直接返回，由调用方退化到系统 Toast
        if (MainApplication.getInstance().getService() == null) return;
        KeepAliveFloatView keepView = (KeepAliveFloatView) FloatWindow.getView(KeepAliveFloatView.class.getName());
        // 主题上下文优先取保活悬浮窗（保留 Activity 上的动态颜色）；不存在时用应用主题包一层，
        // 应用上下文不是 Material 主题，MaterialCardView 直接 inflate 会抛 InflateException
        Context context = keepView != null ? keepView.getThemeContext()
                : ThemeUtil.wrap(MainApplication.getInstance());
        new Handler(Looper.getMainLooper()).post(() -> {
            ToastFloatView toastView = (ToastFloatView) FloatWindow.getView(ToastFloatView.class.getName());
            if (toastView == null) {
                toastView = new ToastFloatView(context);
                toastView.show();
            }
            toastView.innerShowToast(msg, anchor, gravity, pos, durationMs);
        });
    }

    private ToastFloatView(@NonNull Context context) {
        super(context);
        binding = FloatToastBinding.inflate(LayoutInflater.from(context), this, true);
        handler = new Handler(Looper.getMainLooper());
    }

    private void innerShowToast(String msg, EAnchor anchor, EAnchor gravity, Point pos, long durationMs) {
        binding.title.setText(msg);
        // 复用 Toast 时宽高还是上一条文本的旧值（非 0），不能只看宽高判断布局完成；
        // 用 OnPreDraw 等「本次文本」布局完成后再夹取，尺寸仍为 0 时下一帧重试
        applyLocationWhenLaidOut(anchor, gravity, pos);
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(this::dismiss, durationMs);
    }

    // 等本次文本布局完成后再按系统栏安全区夹取并设置位置；夹取确实改变位置时打 debug 日志
    private void applyLocationWhenLaidOut(EAnchor anchor, EAnchor gravity, Point pos) {
        removePendingLayoutListener();
        ViewTreeObserver observer = getViewTreeObserver();
        pendingLayoutListener = new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                // 还没量出本次文本的宽高，等下一帧；宁可晚一帧也不能用上一条的旧尺寸夹取
                if (getWidth() <= 0 || getHeight() <= 0) return true;
                if (observer.isAlive()) observer.removeOnPreDrawListener(this);
                pendingLayoutListener = null;

                Point target = clampToSafeArea(anchor, gravity, pos);
                // 传入点已在安全区内时，FloatWindowHelper 里旧的 getShowArea 夹取不会再把它拉到底部
                FloatWindow.setLocation(ToastFloatView.class.getName(), anchor, gravity, target);
                return true;
            }
        };
        observer.addOnPreDrawListener(pendingLayoutListener);
        requestLayout();
        invalidate();
    }

    // 与 LogPositionPicker 共用 FloatPositionMath.clampAnchor；pos 是相对 gravity 的偏移，先换算成屏幕绝对锚点
    private Point clampToSafeArea(EAnchor anchor, EAnchor gravity, Point pos) {
        Rect safe = DisplayUtil.getSafeArea(getContext());
        Point gravityPoint = gravity.getAnchorPoint();
        Point absolute = new Point(gravityPoint.x + pos.x, gravityPoint.y + pos.y);
        Point clamped = FloatPositionMath.clampAnchor(anchor, absolute, getWidth(), getHeight(), safe);
        if (clamped == null) return new Point(pos);
        if (!clamped.equals(absolute)) {
            AppLog.d("悬浮窗", "提示框按安全区夹取: 锚点(" + absolute.x + "," + absolute.y + ") -> (" + clamped.x + "," + clamped.y + ")");
        }
        return new Point(clamped.x - gravityPoint.x, clamped.y - gravityPoint.y);
    }

    private void removePendingLayoutListener() {
        if (pendingLayoutListener == null) return;
        ViewTreeObserver observer = getViewTreeObserver();
        if (observer.isAlive()) observer.removeOnPreDrawListener(pendingLayoutListener);
        pendingLayoutListener = null;
    }

    @Override
    public void show() {
        Size screenSize = DisplayUtil.getScreenSize(getContext());
        FloatWindow.with(MainApplication.getInstance().getService())
                .setLayout(this)
                .setTag(ToastFloatView.class.getName())
                .setLocation(EAnchor.BOTTOM_CENTER, 0, -screenSize.getHeight() / 5)
                .setSpecial(true)
                .setDragAble(false)
                .show();
    }

    @Override
    public void dismiss() {
        // 先停掉延时任务与未执行的定位监听，避免窗口关闭后回调仍在跑
        handler.removeCallbacksAndMessages(null);
        removePendingLayoutListener();
        FloatWindow.dismiss(ToastFloatView.class.getName());
    }
}
