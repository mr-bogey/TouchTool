package top.bogey.touch_tool.ui.blueprint.card;

import java.util.LinkedHashMap;
import java.util.Map;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import java.lang.ref.WeakReference;

/**
 * 卡片尺寸缓存（P1-6）：键是卡片内容指纹，值是上次测量出的（宽, 高）。
 *
 * <p>指纹相同说明标题、针脚集合、各针脚值的显示文本、连线状态、展开状态与字体都没变，
 * 新建的同类卡片可以直接按上次尺寸一次 {@code EXACTLY} 测量，省掉「自然测量 + 对齐网格再测一次」
 * 的两趟子 View 测量。内容一变指纹就变，旧条目自然失效；缓存有上限，内存紧张时整表清空。
 */
final class CardMeasureCache {
    private static final int LIMIT = 512;
    private static Configuration configuration;
    private static WeakReference<Resources.Theme> theme = new WeakReference<>(null);

    // 在测量前核对当前配置和主题，兼容尚未挂入窗口的测量树。
    static void ensureConfiguration(Context context) {
        Configuration current = context.getResources().getConfiguration();
        if (context.getTheme() == theme.get() && current.equals(configuration)) return;
        clear();
        configuration = new Configuration(current);
        theme = new WeakReference<>(context.getTheme());
    }

    private static final Map<String, Long> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > LIMIT;
        }
    };

    private CardMeasureCache() {
    }

    // 返回值低 32 位是高度、高 32 位是宽度；null 表示没有缓存
    static Long get(String signature) {
        if (signature == null) return null;
        return CACHE.get(signature);
    }

    static void put(String signature, int width, int height) {
        if (signature == null || width <= 0 || height <= 0) return;
        CACHE.put(signature, ((long) width << 32) | (height & 0xFFFFFFFFL));
    }

    static void clear() {
        CACHE.clear();
        ACTION_SIZES.clear();
    }

    // 按动作 id 的实测尺寸：LOD 代理/countVisibleActions 每帧要按卡片大小判断，不能每次现算内容指纹
    private static final Map<String, Long> ACTION_SIZES = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > 4096;
        }
    };

    static void putForAction(String actionId, int width, int height) {
        if (actionId == null || width <= 0 || height <= 0) return;
        ACTION_SIZES.put(actionId, ((long) width << 32) | (height & 0xFFFFFFFFL));
    }

    static long getForAction(String actionId) {
        Long packed = actionId == null ? null : ACTION_SIZES.get(actionId);
        return packed == null ? 0L : packed;
    }

    static int getWidth(long packed) {
        return (int) (packed >> 32);
    }

    static int getHeight(long packed) {
        return (int) packed;
    }
}
