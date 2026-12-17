package top.bogey.touch_tool.utils.float_window_manager;

import android.accessibilityservice.AccessibilityService;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Size;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Optional;

import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.ThemeUtil;

public class FloatWindowHelper {
    private final Context context;
    final FloatConfig config;

    WindowManager manager;
    WindowManager.LayoutParams params;

    public FloatViewParent viewParent;
    private Boolean isPortrait = null;

    FloatWindowHelper(Context context, FloatConfig config) {
        this.context = context;
        this.config = config;
    }

    boolean createFloatWindow() {
        manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        params = new WindowManager.LayoutParams();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (context instanceof AccessibilityService)
                params.type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
            else params.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        } else {
            params.type = WindowManager.LayoutParams.TYPE_SYSTEM_ALERT;
        }

        params.format = PixelFormat.RGBA_8888;
        params.gravity = Gravity.START | Gravity.TOP;
        params.flags = FloatWindow.NOT_FOCUSABLE | config.flag;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        params.width = config.width;
        params.height = config.height;

        // 现成的窗口内容已有主题，外层容器沿用它，避免在主线程重复生成动态色资源表。
        // WindowManager 和窗口类型仍取上面的服务上下文。
        View floatView = config.layoutView;
        Context themed = floatView == null ? ThemeUtil.wrap(context) : floatView.getContext();
        viewParent = new FloatViewParent(themed, this);
        viewParent.setVisibility(View.INVISIBLE);
        if (floatView == null) {
            floatView = LayoutInflater.from(viewParent.getContext()).inflate(config.layoutId, viewParent, true);
            config.layoutView = floatView;
        }
        viewParent.addView(floatView);

        // 加窗失败必须往上反馈：以前吞掉异常还把 helper 记进静态表，
        // 结果窗口不存在但 tags 里留着记录，之后 show() 一律空转，表现为「点了没反应」。
        // 无障碍 overlay 依赖服务令牌，服务重连期间令牌会失效，
        // 这时退到 TYPE_APPLICATION_OVERLAY（已申请 SYSTEM_ALERT_WINDOW）保证窗口仍能出来。
        if (addViewToWindow()) return true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            params.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
            if (addViewToWindow()) {
                top.bogey.touch_tool.utils.AppLog.e("悬浮窗", "无障碍 overlay 不可用，已退回应用悬浮窗");
                return true;
            }
        }
        return false;
    }

    private boolean addViewToWindow() {
        try {
            manager.addView(viewParent, params);
            return true;
        } catch (Throwable e) {
            top.bogey.touch_tool.utils.AppLog.e("悬浮窗", "加窗失败: type=" + params.type, e);
            try {
                manager.removeViewImmediate(viewParent);
            } catch (Throwable ignored) {
            }
            return false;
        }
    }

    void onLayoutCreated() {
        setRelativePoint(config.anchor, config.gravity, config.location);
        isPortrait = DisplayUtil.isPortrait(context);

        if (config.callback != null) config.callback.onCreate();
        showFloatWindow();

        viewParent.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            boolean portrait = DisplayUtil.isPortrait(context);
            if (isPortrait == null || portrait == isPortrait) return;
            isPortrait = portrait;
            DisplayUtil.resetStatusBarHeight();
            setRelativePoint(config.anchor, config.gravity, config.location);
            if (config.callback != null) config.callback.onRotate();
        });

        if (config.hideByScreenshot) {
            viewParent.post(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        Object viewRootImpl = HiddenApiBypass.invoke(View.class, viewParent, "getViewRootImpl");
                        if (viewRootImpl != null) {
                            Object surfaceControl = HiddenApiBypass.invoke(viewRootImpl.getClass(), viewRootImpl, "getSurfaceControl");
                            if (surfaceControl != null) {
                                List<Field> fields = HiddenApiBypass.getInstanceFields(viewRootImpl.getClass());
                                Optional<Field> first = fields.stream().filter(field -> field.getName().equals("mTransaction")).findFirst();
                                if (first.isPresent()) {
                                    Field transactionField = first.get();
                                    transactionField.setAccessible(true);
                                    Object transaction = transactionField.get(viewRootImpl);
                                    if (transaction != null) {
                                        HiddenApiBypass.invoke(transaction.getClass(), transaction, "setSkipScreenshot", surfaceControl, true);
                                        manager.updateViewLayout(viewParent, params);
                                    }
                                }
                            }
                        }
                    }
                } catch (Exception e) {
                    AppLog.e(e);
                }
            });
        }

        if (config.existEditText) initEditText(viewParent);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Rect rect = new Rect(0, 0, viewParent.getWidth(), viewParent.getHeight());
            viewParent.setSystemGestureExclusionRects(List.of(rect));
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    void initEditText(View view) {
        if (view instanceof ViewGroup viewGroup) {
            for (int i = 0; i < viewGroup.getChildCount(); i++) {
                initEditText(viewGroup.getChildAt(i));
            }
        } else if (view instanceof EditText editText) {
            editText.setOnTouchListener((v, event) -> {
                if (event.getAction() == MotionEvent.ACTION_DOWN) {
                    params.flags = FloatWindow.FOCUSABLE | config.flag;
                    manager.updateViewLayout(viewParent, params);

                    new Handler(Looper.getMainLooper()).postDelayed(() -> {
                        InputMethodManager inputMethodManager = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
                        if (inputMethodManager != null) inputMethodManager.showSoftInput(editText, 0);
                    }, 100);
                }
                return false;
            });
        }
    }

    void showFloatWindow() {
        if (config.animator != null) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                Animator enter = config.animator.enter(viewParent, config.side);
                if (enter != null) {
                    enter.addListener(new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationCancel(Animator animation) {
                            super.onAnimationCancel(animation);
                            config.animating = false;
                        }

                        @Override
                        public void onAnimationEnd(Animator animation) {
                            super.onAnimationEnd(animation);
                            config.animating = false;
                            viewParent.toDockSide();
                        }

                        @Override
                        public void onAnimationStart(Animator animation) {
                            super.onAnimationStart(animation);
                            config.animating = true;
                            viewParent.setVisibility(View.VISIBLE);
                            if (config.callback != null) config.callback.onShow(config.tag);
                        }
                    });
                    enter.start();
                } else {
                    viewParent.setVisibility(View.VISIBLE);
                    viewParent.toDockSide();
                    if (config.callback != null) config.callback.onShow(config.tag);
                }
            }, 50);
        } else {
            viewParent.setVisibility(View.VISIBLE);
            viewParent.toDockSide();
            if (config.callback != null) config.callback.onShow(config.tag);
        }
    }

    // 窗口是否真的还挂在 WindowManager 上：服务重连或被系统移除后这里会是 false
    boolean isAttached() {
        return viewParent != null && viewParent.isAttachedToWindow();
    }

    void dismissFloatWindow() {
        if (config.animator != null) {
            Animator exit = config.animator.exit(viewParent, config.side);
            if (exit != null) {
                exit.addListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationCancel(Animator animation) {
                        super.onAnimationCancel(animation);
                        config.animating = false;
                        removeViewFromWindow(viewParent);
                    }

                    @Override
                    public void onAnimationEnd(Animator animation) {
                        super.onAnimationEnd(animation);
                        config.animating = false;
                        removeViewFromWindow(viewParent);
                    }

                    @Override
                    public void onAnimationStart(Animator animation) {
                        super.onAnimationStart(animation);
                        config.animating = true;
                    }
                });
                exit.start();
            } else {
                removeViewFromWindow(viewParent);
            }
        } else {
            removeViewFromWindow(viewParent);
        }
    }

    private void removeViewFromWindow(View view) {
        try {
            manager.removeView(view);
        } catch (Exception ignored) {
        }
    }

    // 设置窗口位置
    void setRelativePoint(EAnchor anchor, EAnchor gravity, Point relativePoint) {
        setRelativePoint(anchor, gravity, relativePoint, viewParent.getWidth(), viewParent.getHeight());
    }

    // 按给定窗口宽高摆位：运行时改尺寸后要用新宽高重算，
    // 否则右对齐/居中的窗口会按旧尺寸定位，变宽时被撑出屏幕或偏离中心
    void setRelativePoint(EAnchor anchor, EAnchor gravity, Point relativePoint, int width, int height) {
        if (width <= 0) width = viewParent.getWidth();
        if (height <= 0) height = viewParent.getHeight();
        Rect showArea = getShowArea(width, height);
        showArea.sort();
        config.anchor = anchor;
        config.gravity = gravity;
        config.location = relativePoint;
        Point gravityPoint = getGravityPoint();
        Point offset = config.anchor.getAnchorOffset(width, height);
        params.x = Math.clamp(gravityPoint.x + relativePoint.x + offset.x, showArea.left, showArea.right);
        params.y = Math.clamp(gravityPoint.y + relativePoint.y + offset.y, showArea.top, showArea.bottom);
        manager.updateViewLayout(viewParent, params);
    }

    // 获取相对位置
    public Point getRelativePoint() {
        Point point = new Point(params.x, params.y);
        Point garvityPoint = getGravityPoint();
        point.offset(-garvityPoint.x, -garvityPoint.y);
        Point offset = getAnchorOffset();
        point.offset(-offset.x, -offset.y);
        return point;
    }

    Point getAnchorOffset() {
        int width = viewParent.getWidth();
        int height = viewParent.getHeight();
        return config.anchor.getAnchorOffset(width, height);
    }

    Point getGravityPoint() {
        return config.gravity.getAnchorPoint();
    }

    Rect getShowArea() {
        return getShowArea(viewParent.getWidth(), viewParent.getHeight());
    }

    Rect getShowArea(int width, int height) {
        Size size = DisplayUtil.getScreenSize(context);
        int statusBar = DisplayUtil.getStatusBarHeight(viewParent, params);

        Rect showArea = new Rect(0, 0, size.getWidth(), size.getHeight() - statusBar);
        showArea.left += config.border.left;
        showArea.top += config.border.top;
        showArea.right -= config.border.right;
        showArea.bottom -= config.border.bottom;

        showArea.right -= width;
        showArea.bottom -= height;

        return showArea;
    }

    public void setBorder(Rect border) {
        Point point = getRelativePoint();
        config.border = border;
        setRelativePoint(config.anchor, config.gravity, point);
    }

    public void setFocusable(boolean focusable, boolean withIM) {
        if (focusable) {
            params.flags = (withIM ? FloatWindow.FOCUSABLE : FloatWindow.FOCUSABLE_NOT_IM) | config.flag;
        } else {
            params.flags = FloatWindow.NOT_FOCUSABLE | config.flag;
        }
        manager.updateViewLayout(viewParent, params);
    }
}
