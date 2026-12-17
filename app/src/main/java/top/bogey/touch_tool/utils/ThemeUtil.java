package top.bogey.touch_tool.utils;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.view.ContextThemeWrapper;

import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.DynamicColorsOptions;

import java.util.Calendar;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;

/**
 * 独立窗口（无障碍悬浮窗、应用悬浮窗、Toast、虚拟屏预览）的主题入口。
 * Activity 在 {@link top.bogey.touch_tool.bean.save.setting.special.DynamicColor} 里已按同一规则套过主题，
 * 其它上下文没有生命周期回调，必须在这里补应用主题与动态取色，否则会和页面里的颜色不一致。
 */
public final class ThemeUtil {

    private ThemeUtil() {
    }

    public static Context wrap(Context context) {
        if (context == null) return null;
        // Activity 已经由 DynamicColor 的生命周期回调应用过动态色，直接复用
        if (context instanceof Activity) return context;

        // 服务上下文默认跟系统，独立窗口需在首次读资源前应用 AppCompat 的模式。
        int night = switch (AppCompatDelegate.getDefaultNightMode()) {
            case AppCompatDelegate.MODE_NIGHT_YES -> Configuration.UI_MODE_NIGHT_YES;
            case AppCompatDelegate.MODE_NIGHT_NO -> Configuration.UI_MODE_NIGHT_NO;
            case AppCompatDelegate.MODE_NIGHT_AUTO_TIME -> resolveAutoTimeNightMode(context);
            default -> Configuration.UI_MODE_NIGHT_UNDEFINED;
        };
        ContextThemeWrapper wrapper = new ContextThemeWrapper(context, R.style.Theme_TouchTool_DayNight) {
            // Material 用空配置另建动态色资源，显式传递应用昼夜模式，避免回到系统模式。
            @Override
            public Context createConfigurationContext(Configuration config) {
                if (night == Configuration.UI_MODE_NIGHT_UNDEFINED
                        || (config.uiMode & Configuration.UI_MODE_NIGHT_MASK) != 0) {
                    return super.createConfigurationContext(config);
                }
                Configuration merged = new Configuration(config);
                merged.uiMode |= night;
                return super.createConfigurationContext(merged);
            }
        };
        if (night != Configuration.UI_MODE_NIGHT_UNDEFINED) {
            Configuration override = new Configuration();
            override.uiMode = (context.getResources().getConfiguration().uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | night;
            wrapper.applyOverrideConfiguration(override);
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return wrapper;
        if (!Boolean.TRUE.equals(SettingSaver.DYNAMIC_COLOR.get())) return wrapper;

        int sourceColor = SettingSaver.DYNAMIC_COLOR_OPTIONS.get();
        // 默认纯黑走主题里固定的昼夜色板，不套动态取色
        if (sourceColor == Color.BLACK) return wrapper;

        // 与 DynamicColor 保持同一套覆盖：先套 Expressive 的动态主题覆盖，再按自选颜色生成调色板
        wrapper.getTheme().applyStyle(
                com.google.android.material.R.style.ThemeOverlay_Material3Expressive_DynamicColors_DayNight, true);
        DynamicColorsOptions options = new DynamicColorsOptions.Builder()
                .setContentBasedSource(sourceColor)
                .build();
        Context themed = DynamicColors.wrapContextIfAvailable(wrapper, options);
        if (themed != wrapper) {
            // 动态色加载了新的资源表，按原顺序重放主题，恢复输入框依赖的 actionBarItemBackground 等属性。
            themed.getTheme().rebase();
        }
        return themed;
    }

    // 跟随时间优先沿用 Activity 已由 AppCompat 算出的昼夜，后台冷启动沿用 AppCompat 的无定位时段。
    private static int resolveAutoTimeNightMode(Context context) {
        MainApplication application = MainApplication.getInstance();
        Activity activity = application == null ? null : application.getActivity();
        if (activity != null && !activity.isDestroyed()) {
            return activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        }
        UiModeManager manager = context.getSystemService(UiModeManager.class);
        if (manager != null && manager.getNightMode() == UiModeManager.MODE_NIGHT_AUTO) {
            return Configuration.UI_MODE_NIGHT_UNDEFINED;
        }
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return hour < 6 || hour >= 22 ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
    }
}
