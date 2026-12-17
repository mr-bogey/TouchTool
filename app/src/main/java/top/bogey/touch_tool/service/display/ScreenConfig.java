package top.bogey.touch_tool.service.display;

import com.google.gson.Gson;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import top.bogey.touch_tool.bean.save.setting.SettingSaver;

// 永久配置与 Android 临时屏号分离。读取返回独立副本，取消编辑不会改存档。
public final class ScreenConfig {
    public String id = UUID.randomUUID().toString();
    public String name = "";
    public String profile = "";
    public String app = "";
    public boolean autoStart = true;
    public int orientation; // 0 跟随配置，1 横屏，2 竖屏
    public int flags = -1;
    public int activityKeep = -1;
    public int lifetime; // 0 手动，1 空闲，2 指定分钟
    public int minutes = 5;

    private static final Gson GSON = new Gson();

    // 只在创建屏幕时解析跟随全局的参数。
    public DisplayProfile resolve() {
        DisplayProfile base = DisplayProfile.fromJson(profile.isEmpty()
                ? SettingSaver.TASK_DISPLAY_PROFILE.get() : profile);
        if (orientation == 0) return base;
        int[] main = base.isFollowMain() ? DisplaySession.mainMetrics() : new int[3];
        var size = base.resolve(main[0], main[1], main[2]);
        int wide = Math.max(size.width, size.height);
        int narrow = Math.min(size.width, size.height);
        return DisplayProfile.custom(orientation == 1 ? wide : narrow,
                orientation == 1 ? narrow : wide, size.densityDpi);
    }

    public String lifeLabel() {
        return lifetime == 0 ? "手动关闭" : lifetime == 1 ? "空闲关闭" : minutes + " 分钟后关闭";
    }

    public static synchronized List<ScreenConfig> all() {
        ScreenConfig[] data = GSON.fromJson(SettingSaver.DISPLAY_SCREENS.get(), ScreenConfig[].class);
        return data == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(data));
    }

    public static ScreenConfig find(String id) {
        if (id == null || id.isEmpty()) return null;
        for (ScreenConfig screen : all()) if (screen.id.equals(id)) return screen;
        return null;
    }

    public static synchronized void save(ScreenConfig screen) {
        List<ScreenConfig> data = all();
        int index = 0;
        while (index < data.size() && !data.get(index).id.equals(screen.id)) index++;
        if (index < data.size()) data.set(index, screen);
        else data.add(screen);
        SettingSaver.DISPLAY_SCREENS.set(GSON.toJson(data));
    }

    public static synchronized void delete(String id) {
        List<ScreenConfig> data = all();
        data.removeIf(it -> it.id.equals(id));
        SettingSaver.DISPLAY_SCREENS.set(GSON.toJson(data));
    }
}
