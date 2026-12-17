package top.bogey.touch_tool.utils;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.Size;
import android.util.SparseIntArray;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.ListView;

import androidx.annotation.ColorInt;
import androidx.appcompat.widget.ListPopupWindow;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class DisplayUtil {
    private static int statusHeight = -1;

    // 系统栏边距按「屏幕尺寸」缓存：旋转/分辨率变化时尺寸会变，自动失效
    private static Size insetsCacheSize;
    private static Rect insetsCache;

    // 属性色按 Theme 与当前昼夜配置缓存，避免同一 Theme 在配置变化后沿用旧值。
    // 蓝图每张卡构造都要解析三四个属性色（每次都 obtainStyledAttributes），1000 张卡就是几千次，
    // 这里按 (Theme, attr) 只解析一次；Theme 为 null（部分测试/非界面 Context）时退回直读。
    // 样式序列相同的 Theme 可能相等，但动态色资源表不同。额外核对实例，弱引用避免留住窗口。
    private record ThemeColors(WeakReference<Resources.Theme> owner, int nightMode, SparseIntArray colors) {}
    private static final java.util.WeakHashMap<Resources.Theme, ThemeColors> ATTR_COLOR_CACHE = new java.util.WeakHashMap<>();

    @ColorInt
    public static int getAttrColor(Context context, int id) {
        if (context == null) return 0;
        Resources.Theme theme = context.getTheme();
        if (theme == null) return resolveAttrColor(context, id);

        int nightMode = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        synchronized (ATTR_COLOR_CACHE) {
            ThemeColors entry = ATTR_COLOR_CACHE.get(theme);
            if (entry == null || entry.owner().get() != theme || entry.nightMode() != nightMode) {
                entry = new ThemeColors(new WeakReference<>(theme), nightMode, new SparseIntArray());
                ATTR_COLOR_CACHE.put(theme, entry);
            }
            SparseIntArray cache = entry.colors();
            int index = cache.indexOfKey(id);
            if (index >= 0) return cache.valueAt(index);
            int color = resolveAttrColor(context, id);
            cache.put(id, color);
            return color;
        }
    }

    // 未命中缓存时的真实解析（一次 obtainStyledAttributes）
    @ColorInt
    private static int resolveAttrColor(Context context, int id) {
        int[] attrs = {id};
        try (TypedArray typedArray = context.obtainStyledAttributes(attrs)) {
            // 直接取主题已解析的颜色，避免二次查资源时按系统模式选到另一套色板。
            return typedArray.getColor(0, Color.TRANSPARENT);
        }
    }

    // 手动清空属性色缓存（主题被就地改动、又没换 Theme 对象的场景）
    public static void clearAttrColorCache() {
        synchronized (ATTR_COLOR_CACHE) {
            ATTR_COLOR_CACHE.clear();
        }
    }

    @ColorInt
    public static int blendColor(int color1, int color2, float ratio) {
        ratio = Math.clamp(ratio, 0f, 1f);
        final float inverseRatio = 1f - ratio;
        int a = (int) (Color.alpha(color1) * inverseRatio + Color.alpha(color2) * ratio);
        int r = (int) (Color.red(color1) * inverseRatio + Color.red(color2) * ratio);
        int g = (int) (Color.green(color1) * inverseRatio + Color.green(color2) * ratio);
        int b = (int) (Color.blue(color1) * inverseRatio + Color.blue(color2) * ratio);
        return Color.argb(a, r, g, b);
    }

    @ColorInt
    public static int getTextColor(@ColorInt int backgroundColor) {
        // 黑白文字的对比度在此亮度相等，取较高的一侧。
        return Color.luminance(backgroundColor) > 0.179f ? Color.BLACK : Color.WHITE;
    }

    public static float dp2px(Context context, float dp) {
        return dp * context.getResources().getDisplayMetrics().density;
    }

    public static float sp2px(Context context, float sp) {
        return sp * context.getResources().getDisplayMetrics().scaledDensity;
    }

    public static boolean isPortrait(Context context) {
        int orientation = context.getResources().getConfiguration().orientation;
        return orientation != Configuration.ORIENTATION_LANDSCAPE;
    }

    public static boolean isInFreeFormMode(Activity activity) {
        if (activity.isInMultiWindowMode()) return true;
        Size screenSize = getScreenSize(activity);

        View decorView = activity.getWindow().getDecorView();
        Rect rect = new Rect();
        decorView.getDrawingRect(rect);
        return screenSize.getWidth() != rect.width() || screenSize.getHeight() != rect.height();
    }

    public static Rect getScreenArea(Context context) {
        Size size = getScreenSize(context);
        return new Rect(0, 0, size.getWidth(), size.getHeight());
    }

    // 定向手势按目标屏幕实际的逻辑宽高取坐标，失效的副屏返回空区域。
    public static Rect getScreenArea(Context context, int displayId) {
        if (displayId == Display.DEFAULT_DISPLAY) return getScreenArea(context);
        DisplayManager manager = context.getSystemService(DisplayManager.class);
        Display display = manager == null ? null : manager.getDisplay(displayId);
        Point size = new Point();
        if (display != null && display.isValid()) display.getRealSize(size);
        return new Rect(0, 0, size.x, size.y);
    }

    public static Size getScreenSize(Context context) {
        Point point = new Point();
        // 获取屏幕宽高
        ((WindowManager) context.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealSize(point);
        return new Size(point.x, point.y);
    }

    public static int getScreenWidth(Context context) {
        Size size = getScreenSize(context);
        return Math.min(size.getWidth(), size.getHeight());
    }

    // 系统栏（状态栏/导航栏/刘海）占用的边距：left/top/right/bottom，供浮窗按安全区夹取
    @SuppressLint({"DiscouragedApi", "InternalInsetResource"})
    public static Rect getSystemBarInsets(Context context) {
        return getSystemBarInsets(context, getScreenSize(context));
    }

    private static Rect getSystemBarInsets(Context context, Size size) {
        synchronized (DisplayUtil.class) {
            if (insetsCacheSize != null && insetsCache != null && insetsCacheSize.equals(size)) {
                return new Rect(insetsCache);
            }
        }
        Rect insets = readSystemBarInsets(context);
        synchronized (DisplayUtil.class) {
            insetsCacheSize = size;
            insetsCache = new Rect(insets);
        }
        return insets;
    }

    private static Rect readSystemBarInsets(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                WindowManager manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
                if (manager != null) {
                    // 用 maximumWindowMetrics 与 getRealSize 保持整屏基准，分屏/自由窗口下不缩成应用窗口；
                    // getInsetsIgnoringVisibility 在导航栏临时隐藏时仍按「存在」预留，提示框不会跳变
                    WindowInsets insets = manager.getMaximumWindowMetrics().getWindowInsets();
                    android.graphics.Insets barInsets = insets.getInsetsIgnoringVisibility(
                            WindowInsets.Type.statusBars()
                                    | WindowInsets.Type.displayCutout()
                                    | WindowInsets.Type.navigationBars());
                    return new Rect(barInsets.left, barInsets.top, barInsets.right, barInsets.bottom);
                }
            } catch (Exception e) {
                AppLog.e("显示", "读取系统栏失败", e);
            }
        }
        // API < 30 回退：status_bar_height / navigation_bar_height 资源值；
        // navigation_bar_height 在部分手势导航设备上是三键高度，偏保守但安全
        return new Rect(0, getStatusBarHeight(context), 0, getNavigationBarHeight(context));
    }

    // 浮窗安全区：整块屏幕去掉系统栏，基准与 getScreenSize 一致
    public static Rect getSafeArea(Context context) {
        Size size = getScreenSize(context);
        Rect insets = getSystemBarInsets(context, size);
        FloatPositionMath.SafeBounds bounds = FloatPositionMath.safeBounds(size.getWidth(), size.getHeight(),
                insets.left, insets.top, insets.right, insets.bottom);
        return new Rect(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
    }

    @SuppressLint({"DiscouragedApi", "InternalInsetResource"})
    public static int getNavigationBarHeight(Context context) {
        int navigationBarHeight = 0;
        int resourceId = context.getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        if (resourceId > 0) navigationBarHeight = context.getResources().getDimensionPixelSize(resourceId);
        return navigationBarHeight;
    }

    @SuppressLint({"DiscouragedApi", "InternalInsetResource"})
    public static int getStatusBarHeight(Context context) {
        int statusBarHeight = 0;
        int resourceId = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (resourceId > 0) statusBarHeight = context.getResources().getDimensionPixelSize(resourceId);
        return statusBarHeight;
    }

    public static int getStatusBarHeight(View view, WindowManager.LayoutParams params) {
        if (statusHeight >= 0) return statusHeight;
        if (view == null) return 0;
        if (params == null) return getStatusBarHeight(view.getContext());

        int[] location = new int[2];
        view.getLocationOnScreen(location);

        // 绝对坐标与相对坐标一致，代表状态栏高度为0
        statusHeight = location[0] + location[1] - params.x - params.y;
        return statusHeight;
    }

    public static void resetStatusBarHeight() {
        statusHeight = -1;
    }

    // 不用getLocationOnScreen，因为这种方法没有考虑缩放
    public static PointF getLocationRelativeToView(View view, View relativeView) {
        return getLocationRelativeToView(view, relativeView, new PointF());
    }

    // 复用调用方的 PointF：绘制阶段每条连线每帧都要取两端坐标，别再额外分配
    public static PointF getLocationRelativeToView(View view, View relativeView, PointF out) {
        out.set(view.getX(), view.getY());
        ViewParent viewParent = view.getParent();
        while (viewParent != null && viewParent != relativeView) {
            View parentView = (View) viewParent;
            out.offset(parentView.getX(), parentView.getY());
            viewParent = viewParent.getParent();
        }
        return out;
    }

    public static void setViewWidth(View view, int width) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params == null) params = new ViewGroup.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        else params.width = width;
        view.setLayoutParams(params);
    }

    public static void setViewHeight(View view, int height) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params == null) params = new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, height);
        else params.height = height;
        view.setLayoutParams(params);
    }

    public static void setViewMargin(View view, int left, int top, int right, int bottom) {
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
        if (params == null) return;
        params.setMargins(left, top, right, bottom);
        view.setLayoutParams(params);
    }

    public static void setListPopupWindowAutoHeight(ListPopupWindow popup) {
        if (popup == null) return;

        ListView listView = popup.getListView();
        View anchorView = popup.getAnchorView();
        if (listView == null || anchorView == null) return;

        Context context = listView.getContext();
        int padding = 0;
        Drawable background = popup.getBackground();
        if (background != null) {
            Rect rect = new Rect();
            background.getPadding(rect);
            padding = rect.top + rect.bottom;
        }
        int height = listView.getHeight() + listView.getPaddingTop() + listView.getPaddingBottom() + padding;

        int[] location = new int[2];
        anchorView.getLocationOnScreen(location);
        Size screenSize = DisplayUtil.getScreenSize(context);
        int maxHeight = screenSize.getHeight() - location[1] - anchorView.getHeight();
        int minHeight = (int) DisplayUtil.dp2px(context, 32);
        // 锚点贴近屏幕底边时沿用系统向上展开的高度。
        if (maxHeight < minHeight) return;
        height = Math.clamp(height, minHeight, maxHeight);
        popup.setHeight(height);
        popup.show();
    }

    public static Rect getPointsArea(List<Point> points) {
        Rect rect = new Rect();
        boolean init = false;
        for (Point point : points) {
            if (init) {
                rect.left = Math.min(rect.left, point.x);
                rect.top = Math.min(rect.top, point.y);
                rect.right = Math.max(rect.right, point.x);
                rect.bottom = Math.max(rect.bottom, point.y);
            } else {
                rect.set(point.x, point.y, point.x, point.y);
                init = true;
            }
        }
        return rect;
    }

    public static RectF getPointFsArea(List<PointF> points) {
        RectF rect = new RectF();
        boolean init = false;
        for (PointF point : points) {
            if (init) {
                rect.left = Math.min(rect.left, point.x);
                rect.top = Math.min(rect.top, point.y);
                rect.right = Math.max(rect.right, point.x);
                rect.bottom = Math.max(rect.bottom, point.y);
            } else {
                rect.set(point.x, point.y, point.x, point.y);
                init = true;
            }
        }
        return rect;
    }

    public static Bitmap createScaledBitmap(Bitmap bitmap, int width, int height) {
        final int srcWidth = bitmap.getWidth();
        final int srcHeight = bitmap.getHeight();
        if (srcWidth == width && srcHeight == height) return bitmap;

        final float scaleX = width / (float) srcWidth;
        final float scaleY = height / (float) srcHeight;
        final float scale = Math.min(scaleX, scaleY);
        final Matrix matrix = new Matrix();
        matrix.setScale(scale, scale);
        return Bitmap.createBitmap(bitmap, 0, 0, srcWidth, srcHeight, matrix, true);
    }

    public static Bitmap safeScaleBitmap(Bitmap bitmap, int maxWidth, int maxHeight) {
        if (bitmap == null || bitmap.isRecycled()) return null;
        final int srcWidth = bitmap.getWidth();
        final int srcHeight = bitmap.getHeight();
        if (srcWidth <= maxWidth && srcHeight <= maxHeight) return bitmap;
        return createScaledBitmap(bitmap, maxWidth, maxHeight);
    }

    public static Bitmap safeClipBitmap(Bitmap bitmap, int x, int y, int width, int height) {
        Rect area = safeClipBitmapArea(bitmap, x, y, width, height);
        if (area == null) return null;
        return Bitmap.createBitmap(bitmap, area.left, area.top, area.width(), area.height());
    }

    public static Rect safeClipBitmapArea(Bitmap bitmap, int x, int y, int width, int height) {
        if (bitmap == null || bitmap.isRecycled()) return null;
        if (x < 0) {
            width += x;
            x = 0;
        }
        if (y < 0) {
            height += y;
            y = 0;
        }
        int bitmapWidth = bitmap.getWidth();
        int bitmapHeight = bitmap.getHeight();
        if (x > bitmapWidth) return null;
        if (y > bitmapHeight) return null;
        if (x + width > bitmapWidth) width = bitmapWidth - x;
        if (y + height > bitmapHeight) height = bitmapHeight - y;
        // 裁剪后宽高可能为零或负数，此时没有可截取的区域
        if (width <= 0 || height <= 0) return null;
        return new Rect(x, y, x + width, y + height);
    }


    public static Bitmap createTextBitmap(Context context, String text, int textColor, int textSizeSp, int maxWidth, int lineSpacing, int padding) {
        // 1. 初始化Paint
        Paint paint = new Paint();
        paint.setColor(textColor);
        paint.setTextSize(sp2px(context, textSizeSp));
        paint.setAntiAlias(true);

        // 2. 分割文本为多行并记录每行实际宽度
        String[] paragraphs = text.split("\n", -1); // -1保留空行

        List<String> lines = new ArrayList<>();
        List<Float> lineWidths = new ArrayList<>();
        for (String paragraph : paragraphs) {
            if (paragraph.isEmpty()) {
                lines.add(" ");
                lineWidths.add(0f);
                continue;
            }

            int start = 0;
            while (start < paragraph.length()) {
                // 测量能显示多少个字符
                int count = paint.breakText(paragraph, start, paragraph.length(), true, maxWidth - 2 * padding, null);
                String line = paragraph.substring(start, start + count);
                lines.add(line);

                // 记录每行实际宽度
                float lineWidth = paint.measureText(line);
                lineWidths.add(lineWidth);

                start += count;
            }
        }

        // 3. 计算实际需要的宽度（取最长行宽度）
        float maxLineWidth = 0;
        for (float width : lineWidths) {
            if (width > maxLineWidth) {
                maxLineWidth = width;
            }
        }
        int totalWidth = (int) (maxLineWidth + 2 * padding);

        // 4. 测量总高度
        Paint.FontMetrics fm = paint.getFontMetrics();
        float lineHeight = fm.descent - fm.ascent;
        int totalHeight = (int) (lines.size() * lineHeight + (lines.size() - 1) * lineSpacing + 2 * padding);

        // 5. 创建Bitmap（使用实际需要的宽度而非最大宽度）
        Bitmap bitmap = Bitmap.createBitmap(totalWidth, totalHeight, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);

        // 6. 逐行绘制文本
        float y = padding - fm.ascent; // 初始y位置
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            canvas.drawText(line, padding, y, paint);
            y += lineHeight + lineSpacing;
        }

        return bitmap;
    }

    public static int measureArrayAdapterContentWidth(Context context, ArrayAdapter<?> adapter) {
        int maxWidth = 0;
        View itemView = null;
        int itemType = 0;

        final int widthMeasureSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        final int heightMeasureSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);

        for (int i = 0; i < adapter.getCount(); i++) {
            int positionType = adapter.getItemViewType(i);
            if (positionType != itemType) {
                itemType = positionType;
                itemView = null;
            }
            itemView = adapter.getView(i, itemView, new FrameLayout(context));
            itemView.measure(widthMeasureSpec, heightMeasureSpec);
            maxWidth = Math.max(maxWidth, itemView.getMeasuredWidth());
        }

        return maxWidth;
    }

    // native 只接受 ARGB_8888 位图，其它配置先转换一份；返回原对象时调用方不要回收
    public static Bitmap ensureArgb8888(Bitmap bitmap) {
        if (bitmap == null || bitmap.getConfig() == Bitmap.Config.ARGB_8888) return bitmap;
        try {
            return bitmap.copy(Bitmap.Config.ARGB_8888, false);
        } catch (Exception e) {
            return null;
        }
    }



    public static native MatchResult nativeMatchTemplate(Bitmap bitmap, Bitmap template, int downsample, double[] scales, boolean canny);

    public static Rect matchTemplate(Bitmap bitmap, Bitmap template, Rect area, int similarity) {
        return matchTemplate(bitmap, template, area, similarity, 0, false);
    }

    // speed 是缩放选项的下标，解析规则与图片卡片一致。
    public static Rect matchTemplate(Bitmap bitmap, Bitmap template, Rect area, int similarity, int speed, boolean canny) {
        MatchResult matchResult = matchTemplateResult(bitmap, template, area, similarity, speed, canny);
        if (matchResult == null) return null;
        return matchResult.area;
    }

    public static MatchResult matchTemplateResult(Bitmap bitmap, Bitmap template, Rect area, int similarity) {
        return matchTemplateResult(bitmap, template, area, similarity, 0, false);
    }
    public static MatchResult matchTemplateResult(Bitmap bitmap, Bitmap template, Rect area, int similarity, int speed, boolean canny) {
        ImageMatchUtil.MatchScale scale = ImageMatchUtil.resolveIndex(speed);
        return matchTemplateResult(bitmap, template, area, similarity, scale.downsample(), scale.scales(), canny);
    }

    // downsample: 整体降采样倍数（旧「两倍/四倍」语义）；scales: 模板缩放比例数组（多尺度搜索）
    public static MatchResult matchTemplateResult(Bitmap bitmap, Bitmap template, Rect area, int similarity, int downsample, double[] scales, boolean canny) {
        if (bitmap == null || template == null) return null;

        Bitmap srcArgb = ensureArgb8888(bitmap);
        Bitmap tmplArgb = ensureArgb8888(template);
        if (srcArgb == null || tmplArgb == null) {
            recycleExtra(bitmap, srcArgb);
            recycleExtra(template, tmplArgb);
            return null;
        }

        Bitmap clip = null;
        try {
            Bitmap src = srcArgb;
            Rect clipArea = area == null ? new Rect() : area;
            if (!clipArea.isEmpty()) {
                clip = safeClipBitmap(srcArgb, clipArea.left, clipArea.top, clipArea.width(), clipArea.height());
                if (clip == null) return null;
                src = clip;
            }

            MatchResult matchResult = nativeMatchTemplate(src, tmplArgb, downsample, scales, canny);
            if (matchResult == null || matchResult.area.isEmpty()) return null;
            AppLog.d("图像", "matchTemplateResult: value = " + matchResult.value + ", scale = " + matchResult.scale);
            if (matchResult.value * 100 < similarity) return null;
            matchResult.area.offset(clipArea.left, clipArea.top);
            return matchResult;
        } finally {
            recycleExtra(srcArgb, clip);
            recycleExtra(bitmap, srcArgb);
            recycleExtra(template, tmplArgb);
        }
    }

    // 自己复制出来的位图用完即回收，原图不动
    private static void recycleExtra(Bitmap origin, Bitmap converted) {
        if (converted != null && converted != origin && !converted.isRecycled()) converted.recycle();
    }

    public static native List<MatchResult> nativeMatchAllTemplate(Bitmap bitmap, Bitmap template, int similarity, int downsample, double[] scales, boolean canny);

    public static synchronized List<MatchResult> matchAllTemplate(Bitmap bitmap, Bitmap template, Rect area, int similarity, int speed, boolean canny) {
        ImageMatchUtil.MatchScale scale = ImageMatchUtil.resolveIndex(speed);
        return matchAllTemplate(bitmap, template, area, similarity, scale.downsample(), scale.scales(), canny);
    }

    // downsample: 整体降采样倍数；scales: 模板缩放比例数组，跨尺度结果统一去重后按分数降序
    public static synchronized List<MatchResult> matchAllTemplate(Bitmap bitmap, Bitmap template, Rect area, int similarity, int downsample, double[] scales, boolean canny) {
        if (bitmap == null || template == null) return null;

        Bitmap srcArgb = ensureArgb8888(bitmap);
        Bitmap tmplArgb = ensureArgb8888(template);
        if (srcArgb == null || tmplArgb == null) {
            recycleExtra(bitmap, srcArgb);
            recycleExtra(template, tmplArgb);
            return null;
        }

        Bitmap clip = null;
        try {
            Bitmap src = srcArgb;
            Rect clipArea = area == null ? new Rect() : area;
            if (!clipArea.isEmpty()) {
                clip = safeClipBitmap(srcArgb, clipArea.left, clipArea.top, clipArea.width(), clipArea.height());
                if (clip == null) return null;
                src = clip;
            }

            List<MatchResult> matchResults = nativeMatchAllTemplate(src, tmplArgb, similarity, downsample, scales, canny);
            if (matchResults == null || matchResults.isEmpty()) return null;

            matchResults.sort(Comparator.comparingDouble(result -> result.value));
            List<MatchResult> resultList = new ArrayList<>();
            for (int i = matchResults.size() - 1; i >= 0; i--) {
                MatchResult result = matchResults.get(i);
                result.area.offset(clipArea.left, clipArea.top);
                resultList.add(result);
            }
            return resultList;
        } finally {
            recycleExtra(srcArgb, clip);
            recycleExtra(bitmap, srcArgb);
            recycleExtra(template, tmplArgb);
        }
    }

    public static native List<MatchResult> nativeMatchColor(Bitmap bitmap, int[] color, int similarity);

    // 金字塔匹配：顶层粗搜候选，逐层在 1.5 倍窗口内精化，原分辨率按严格阈值定案
    public static native List<MatchResult> nativeMatchAllTemplatePyramid(Bitmap bitmap, Bitmap template, int similarity, double[] scales, boolean canny, int maxLevel);

    public static synchronized List<MatchResult> matchAllTemplatePyramid(Bitmap bitmap, Bitmap template, Rect area, int similarity, double[] scales, boolean canny, int maxLevel) {
        if (bitmap == null || template == null) return null;

        Bitmap srcArgb = ensureArgb8888(bitmap);
        Bitmap tmplArgb = ensureArgb8888(template);
        if (srcArgb == null || tmplArgb == null) {
            recycleExtra(bitmap, srcArgb);
            recycleExtra(template, tmplArgb);
            return null;
        }

        Bitmap clip = null;
        try {
            Bitmap src = srcArgb;
            Rect clipArea = area == null ? new Rect() : area;
            if (!clipArea.isEmpty()) {
                clip = safeClipBitmap(srcArgb, clipArea.left, clipArea.top, clipArea.width(), clipArea.height());
                if (clip == null) return null;
                src = clip;
            }

            List<MatchResult> matchResults = nativeMatchAllTemplatePyramid(src, tmplArgb, similarity, scales, canny, maxLevel);
            if (matchResults == null || matchResults.isEmpty()) return null;

            matchResults.sort(Comparator.comparingDouble(result -> result.value));
            List<MatchResult> resultList = new ArrayList<>();
            for (int i = matchResults.size() - 1; i >= 0; i--) {
                MatchResult result = matchResults.get(i);
                result.area.offset(clipArea.left, clipArea.top);
                resultList.add(result);
            }
            return resultList;
        } finally {
            recycleExtra(srcArgb, clip);
            recycleExtra(bitmap, srcArgb);
            recycleExtra(template, tmplArgb);
        }
    }

    // 金字塔单点匹配：取全部命中里分数最高的一处
    public static MatchResult matchTemplateResultPyramid(Bitmap bitmap, Bitmap template, Rect area, int similarity, double[] scales, boolean canny, int maxLevel) {
        List<MatchResult> results = matchAllTemplatePyramid(bitmap, template, area, similarity, scales, canny, maxLevel);
        if (results == null || results.isEmpty()) return null;
        return results.get(0);
    }

    // 多点找色：colors[0] 为首色，offsets 为各点相对首色的 dx,dy 对
    public static native List<MatchResult> nativeFindMultiColors(Bitmap bitmap, int[] colors, int[] offsets, int threshold, int limit);

    public static synchronized List<Rect> matchMultiColors(Bitmap bitmap, int[] colors, int[] offsets, int threshold, Rect area, int limit) {
        if (bitmap == null || colors == null || colors.length == 0) return null;

        Bitmap srcArgb = ensureArgb8888(bitmap);
        if (srcArgb == null) return null;

        Bitmap clip = null;
        try {
            Bitmap src = srcArgb;
            Rect clipArea = area == null ? new Rect() : area;
            if (!clipArea.isEmpty()) {
                clip = safeClipBitmap(srcArgb, clipArea.left, clipArea.top, clipArea.width(), clipArea.height());
                if (clip == null) return null;
                src = clip;
            }

            List<MatchResult> matchResults = nativeFindMultiColors(src, colors, offsets == null ? new int[0] : offsets, threshold, limit);
            if (matchResults == null || matchResults.isEmpty()) return null;

            List<Rect> rectList = new ArrayList<>();
            for (MatchResult result : matchResults) {
                result.area.offset(clipArea.left, clipArea.top);
                rectList.add(result.area);
            }
            return rectList;
        } finally {
            recycleExtra(srcArgb, clip);
            recycleExtra(bitmap, srcArgb);
        }
    }

    public static synchronized List<Rect> matchColor(Bitmap bitmap, int color, Rect area, int similarity) {
        if (bitmap == null) return null;
        if (area == null) area = new Rect();

        Bitmap source = bitmap;
        if (!area.isEmpty()) {
            bitmap = safeClipBitmap(bitmap, area.left, area.top, area.width(), area.height());
            if (bitmap == null) return null;
        }

        int[] rgb = {Color.red(color), Color.green(color), Color.blue(color)};

        List<MatchResult> matchResults;
        try {
            matchResults = nativeMatchColor(bitmap, rgb, similarity);
        } finally {
            // 不可变位图整图裁剪可以返回原对象，只释放新创建的裁剪图。
            recycleExtra(source, bitmap);
        }

        if (matchResults == null || matchResults.isEmpty()) return null;
        matchResults.sort(Comparator.comparingDouble(result -> result.value));
        List<Rect> rectList = new ArrayList<>();
        for (int i = matchResults.size() - 1; i >= 0; i--) {
            MatchResult result = matchResults.get(i);
            result.area.offset(area.left, area.top);
            rectList.add(result.area);
        }
        return rectList;
    }
}
