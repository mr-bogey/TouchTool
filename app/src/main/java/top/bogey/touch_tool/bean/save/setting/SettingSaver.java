package top.bogey.touch_tool.bean.save.setting;

import android.app.Activity;
import android.app.Application;
import android.graphics.Point;

import top.bogey.touch_tool.bean.save.setting.special.AppHideActivityBackground;
import top.bogey.touch_tool.bean.save.setting.special.AppKeepAliveService;
import top.bogey.touch_tool.bean.save.setting.special.AppRunTimes;
import top.bogey.touch_tool.bean.save.setting.special.DynamicColor;
import top.bogey.touch_tool.bean.save.setting.special.DynamicColorOption;
import top.bogey.touch_tool.bean.save.setting.special.NightMode;
import top.bogey.touch_tool.bean.save.setting.special.PermissionExactAlarm;

public class SettingSaver {
    private static SettingSaver instance;

    public static SettingSaver getInstance() {
        synchronized (SettingSaver.class) {
            if (instance == null) {
                instance = new SettingSaver();
            }
        }
        return instance;
    }

    /// 自动记录型

    /// 运行次数
    public final static AppRunTimes APP_RUN_TIMES = new AppRunTimes(SettingKeys.APP_RUN_TIMES);
    /// 运行错误
    public final static SettingSave<String> APP_RUNNING_ERROR = new SettingSave<>(SettingKeys.APP_RUNNING_ERROR);

    /// 悬浮窗位置
    public final static SettingSave<Point> FLOAT_VIEW_POS = new SettingSave<>(SettingKeys.FLOAT_VIEW_POS);
    /// 控件选择器选择方式
    public final static SettingSave<Integer> NODE_PICKER_PICK_TYPE = new SettingSave<>(SettingKeys.NODE_PICKER_PICK_TYPE);


    /// 应用设置
    /// 服务是否已启用
    public final static SettingSave<Boolean> APP_SERVICE = new SettingSave<>(SettingKeys.APP_SERVICE);
    /// 用户是否主动关闭过服务总开关
    public final static SettingSave<Boolean> APP_SERVICE_MANUAL_OFF = new SettingSave<>(SettingKeys.APP_SERVICE_MANUAL_OFF);
    /// 正常解绑时清除，强停进程时保留
    public final static SettingSave<Boolean> APP_SERVICE_LAST_CONNECTED = new SettingSave<>(SettingKeys.APP_SERVICE_LAST_CONNECTED);
    /// 是否已显示服务开启提示
    public final static SettingSave<Boolean> SHOW_APP_SERVICE_ENABLE_TIPS = new SettingSave<>(SettingKeys.SHOW_APP_SERVICE_ENABLE_TIPS);
    /// 隐藏应用后台
    public final static AppHideActivityBackground APP_HIDE_ACTIVITY_BACKGROUND = new AppHideActivityBackground(SettingKeys.APP_HIDE_ACTIVITY_BACKGROUND);
    /// 前台保活服务
    public final static AppKeepAliveService APP_KEEP_ALIVE_SERVICE = new AppKeepAliveService(SettingKeys.APP_KEEP_ALIVE_SERVICE);

    /// 权限
    /// 超级用户权限
    public final static SettingSave<Integer> PERMISSION_SUPER_USER = new SettingSave<>(SettingKeys.PERMISSION_SUPER_USER);
    /// 通知权限
    public final static SettingSave<Integer> PERMISSION_NOTIFICATION = new SettingSave<>(SettingKeys.PERMISSION_NOTIFICATION);
    /// 精确时间权限
    public final static PermissionExactAlarm PERMISSION_EXACT_ALARM = new PermissionExactAlarm(SettingKeys.PERMISSION_EXACT_ALARM);
    /// 蓝牙权限
    public final static SettingSave<Boolean> PERMISSION_BLUETOOTH = new SettingSave<>(SettingKeys.PERMISSION_BLUETOOTH);
    /// 定位权限
    public final static SettingSave<Boolean> PERMISSION_LOCATION = new SettingSave<>(SettingKeys.PERMISSION_LOCATION);

    /// 任务设置
    /// 自动备份
    public final static SettingSave<Integer> TASK_AUTO_BACKUP = new SettingSave<>(SettingKeys.TASK_AUTO_BACKUP);
    public final static SettingSave<Integer> TASK_AUTO_BACKUP_TIMES = new SettingSave<>(SettingKeys.TASK_AUTO_BACKUP_TIMES);
    /// 是否手势轨迹
    public final static SettingSave<Boolean> TASK_GESTURE_TRACE = new SettingSave<>(SettingKeys.TASK_GESTURE_TRACE);
    /// 是否显示目标标记
    public final static SettingSave<Boolean> TASK_TARGET_MARK = new SettingSave<>(SettingKeys.TASK_TARGET_MARK);
    /// 是否显示任务运行提示
    public final static SettingSave<Boolean> TASK_RUNNING_TIPS = new SettingSave<>(SettingKeys.TASK_RUNNING_TIPS);
    /// 是否记录任务详细日志
    public final static SettingSave<Boolean> TASK_DETAIL_LOG = new SettingSave<>(SettingKeys.TASK_DETAIL_LOG);
    /// 是否每次重置任务运行日志
    public final static SettingSave<Boolean> TASK_RESET_DETAIL_LOG = new SettingSave<>(SettingKeys.TASK_RESET_DETAIL_LOG);
    /// 是否启用音量键关闭任务
    public final static SettingSave<Boolean> TASK_VOLUME_KEY_STOP = new SettingSave<>(SettingKeys.TASK_VOLUME_KEY_STOP);
    /// 任务默认运行屏幕（0 = 主屏，1 = 虚拟屏）
    public final static SettingSave<String> DISPLAY_SCREENS = new SettingSave<>(SettingKeys.DISPLAY_SCREENS);
    public final static SettingSave<String> DISPLAY_DEFAULT_ID = new SettingSave<>(SettingKeys.DISPLAY_DEFAULT_ID);
    public final static SettingSave<Boolean> DISPLAY_SHOW_TEMP = new SettingSave<>(SettingKeys.DISPLAY_SHOW_TEMP);
    public final static SettingSave<Boolean> DISPLAY_SHOW_THUMB = new SettingSave<>(SettingKeys.DISPLAY_SHOW_THUMB);
    public final static SettingSave<Boolean> DISPLAY_PARK_MAIN = new SettingSave<>(SettingKeys.DISPLAY_PARK_MAIN);
    public final static SettingSave<Integer> TASK_DISPLAY_MODE = new SettingSave<>(SettingKeys.TASK_DISPLAY_MODE);
    public final static SettingSave<Integer> TASK_GESTURE_PACING = new SettingSave<>(SettingKeys.TASK_GESTURE_PACING);
    public final static SettingSave<Boolean> TASK_DISPLAY_PREVIEW = new SettingSave<>(SettingKeys.TASK_DISPLAY_PREVIEW);
    /// 预览窗口点击穿透（F3）
    public final static SettingSave<Boolean> TASK_DISPLAY_PREVIEW_CLICK_THROUGH = new SettingSave<>(SettingKeys.TASK_DISPLAY_PREVIEW_CLICK_THROUGH);
    /// 任务录制（C4）
    public final static SettingSave<Boolean> TASK_DISPLAY_RECORD = new SettingSave<>(SettingKeys.TASK_DISPLAY_RECORD);
    /// 建屏参数（A1，JSON 字符串，空串 = 跟随主屏）
    public final static SettingSave<String> TASK_DISPLAY_PROFILE = new SettingSave<>(SettingKeys.TASK_DISPLAY_PROFILE);
    /// flags 预设（A4）
    public final static SettingSave<Integer> TASK_DISPLAY_FLAGS_PRESET = new SettingSave<>(SettingKeys.TASK_DISPLAY_FLAGS_PRESET);
    /// 并发虚拟屏上限（A2）
    /// 屏生命周期默认策略（A3）
    public final static SettingSave<Integer> TASK_DISPLAY_KEEP_ALIVE_MODE = new SettingSave<>(SettingKeys.TASK_DISPLAY_KEEP_ALIVE_MODE);
    public final static SettingSave<Integer> TASK_DISPLAY_KEEP_ALIVE_MINUTES = new SettingSave<>(SettingKeys.TASK_DISPLAY_KEEP_ALIVE_MINUTES);
    /// 主屏接管超时（D1）
    public final static SettingSave<Integer> TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT = new SettingSave<>(SettingKeys.TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT);
    /// 切走后自动挪回虚拟屏（D1）
    public final static SettingSave<Boolean> TASK_DISPLAY_AUTO_MOVE_BACK = new SettingSave<>(SettingKeys.TASK_DISPLAY_AUTO_MOVE_BACK);
    public final static SettingSave<Integer> TASK_DISPLAY_AUTO_MOVE_DELAY = new SettingSave<>(SettingKeys.TASK_DISPLAY_AUTO_MOVE_DELAY);
    /// 小窗出现时自动收进虚拟屏（D1 扩展）
    public final static SettingSave<Boolean> TASK_DISPLAY_SMALL_WINDOW_TAKEOVER = new SettingSave<>(SettingKeys.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER);
    /// 小窗收进前等待秒数（0 = 立即）
    public final static SettingSave<Integer> TASK_DISPLAY_SMALL_WINDOW_DELAY = new SettingSave<>(SettingKeys.TASK_DISPLAY_SMALL_WINDOW_DELAY);
    /// 挂机保活方式（E1）
    public final static SettingSave<Integer> TASK_DISPLAY_ACTIVITY_KEEP = new SettingSave<>(SettingKeys.TASK_DISPLAY_ACTIVITY_KEEP);
    public final static SettingSave<Integer> TASK_DISPLAY_ACTIVITY_KEEP_INTERVAL = new SettingSave<>(SettingKeys.TASK_DISPLAY_ACTIVITY_KEEP_INTERVAL);

    // 云端 LLM（OpenAI 兼容协议三件套）
    public final static SettingSave<String> LLM_BASE_URL = new SettingSave<>(SettingKeys.LLM_BASE_URL);
    public final static SettingSave<String> LLM_MODEL = new SettingSave<>(SettingKeys.LLM_MODEL);
    public final static SettingSave<String> LLM_API_KEY = new SettingSave<>(SettingKeys.LLM_API_KEY);
    public final static SettingSave<String> LLM_PROFILES_JSON = new SettingSave<>(SettingKeys.LLM_PROFILES_JSON);
    public final static SettingSave<String> LLM_ACTIVE_PROFILE_ID = new SettingSave<>(SettingKeys.LLM_ACTIVE_PROFILE_ID);
    public final static SettingSave<Boolean> LLM_PROFILES_MIGRATED = new SettingSave<>(SettingKeys.LLM_PROFILES_MIGRATED);

    // 快捷任务（磁贴与桌面小部件共享的任务配置）
    public final static SettingSave<String> TASK_QUICK_TASK_ID = new SettingSave<>(SettingKeys.TASK_QUICK_TASK_ID);
    /// 单次任务运行的并行分支上限（0 = 不限制）
    public final static SettingSave<Integer> TASK_BRANCH_LIMIT = new SettingSave<>(SettingKeys.TASK_BRANCH_LIMIT);

    /// 蓝图设置
    /// 蓝图是否可编辑
    public final static SettingSave<Boolean> BLUEPRINT_EDITABLE = new SettingSave<>(SettingKeys.BLUEPRINT_EDITABLE);
    /// 蓝图最后打开的分组
    public final static SettingSave<String> BLUEPRINT_LAST_GROUP = new SettingSave<>(SettingKeys.BLUEPRINT_LAST_GROUP);
    // 是否记录无障碍界面事件（逐条格式化开销大，默认关闭）
    // 服务掉线时自动重绑
    public final static SettingSave<Boolean> APP_AUTO_RESTART_SERVICE = new SettingSave<>(SettingKeys.APP_AUTO_RESTART_SERVICE);
    // 开机自启
    public final static SettingSave<Boolean> APP_AUTO_START = new SettingSave<>(SettingKeys.APP_AUTO_START);
    public final static SettingSave<Boolean> APP_LOG_EVENT = new SettingSave<>(SettingKeys.APP_LOG_EVENT);
    /// 蓝图最后打开的子分组
    public final static SettingSave<String> BLUEPRINT_LAST_SUB_GROUP = new SettingSave<>(SettingKeys.BLUEPRINT_LAST_SUB_GROUP);
    /// 任务页最后停留的分组
    public final static SettingSave<String> TASK_LAST_GROUP = new SettingSave<>(SettingKeys.TASK_LAST_GROUP);
    /// 蓝图卡片搜索展开状态
    public final static SettingSave<Boolean> BLUEPRINT_CARD_SEARCH_EXPAND = new SettingSave<>(SettingKeys.BLUEPRINT_CARD_SEARCH_EXPAND);
    /// 蓝图卡片默认展开状态
    public final static SettingSave<Integer> BLUEPRINT_CARD_EXPAND_STATE = new SettingSave<>(SettingKeys.BLUEPRINT_CARD_EXPAND_STATE);
    /// 蓝图卡片整理时默认间距
    public final static SettingSave<Integer> BLUEPRINT_CARD_ARRANGE_PADDING = new SettingSave<>(SettingKeys.BLUEPRINT_CARD_ARRANGE_PADDING);
    /// 蓝图搜索带拼音
    public final static SettingSave<Boolean> BLUEPRINT_SEARCH_WITH_PINYIN = new SettingSave<>(SettingKeys.BLUEPRINT_SEARCH_WITH_PINYIN);
    /// 蓝图搜索带位置
    public final static SettingSave<Boolean> BLUEPRINT_SEARCH_WITH_POSITION = new SettingSave<>(SettingKeys.BLUEPRINT_SEARCH_WITH_POSITION);
    /// 蓝图搜索带大小写
    public final static SettingSave<Boolean> BLUEPRINT_SEARCH_WITH_CASE = new SettingSave<>(SettingKeys.BLUEPRINT_SEARCH_WITH_CASE);
    /// 蓝图搜索带正则
    public final static SettingSave<Boolean> BLUEPRINT_SEARCH_WITH_REGEX = new SettingSave<>(SettingKeys.BLUEPRINT_SEARCH_WITH_REGEX);

    /// 偏好设置
    /// 小窗优化
    public final static SettingSave<Boolean> FREE_FORM_OPTIMIZE = new SettingSave<>(SettingKeys.FREE_FORM_OPTIMIZE);
    /// 夜间模式
    public final static NightMode NIGHT_MODE = new NightMode(SettingKeys.NIGHT_MODE);
    /// 动态颜色
    public final static DynamicColor DYNAMIC_COLOR = new DynamicColor(SettingKeys.DYNAMIC_COLOR);
    public final static DynamicColorOption DYNAMIC_COLOR_OPTIONS = new DynamicColorOption(SettingKeys.DYNAMIC_COLOR_OPTIONS);

    /// 手动执行悬浮窗
    /// 手动执行悬浮窗展开状态
    public final static SettingSave<Boolean> MANUAL_PLAY_VIEW_EXPAND_STATE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_EXPAND_STATE);
    /// 手动执行悬浮窗位置
    public final static SettingSave<Point> MANUAL_PLAY_VIEW_POS = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_POS);
    /// 手动执行悬浮窗显示时机
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_SHOW_TYPE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_SHOW_TYPE);
    /// 手动执行悬浮窗按钮暂停/停止
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_BUTTON_PAUSE_TYPE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_BUTTON_PAUSE_TYPE);
    /// 手动执行悬浮窗按钮长按跳转
    public final static SettingSave<Boolean> MANUAL_PLAY_VIEW_BUTTON_LONG_PRESS_JUMP = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_BUTTON_LONG_PRESS_JUMP);
    /// 手动执行悬浮窗隐藏策略
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_HIDE_TYPE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_HIDE_TYPE);
    /// 手动执行悬浮窗是否截屏时隐藏
    public final static SettingSave<Boolean> MANUAL_PLAY_VIEW_HIDE_WHEN_SCREENSHOT = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_HIDE_WHEN_SCREENSHOT);
    /// 手动执行悬浮窗按钮是否执行时隐藏
    public final static SettingSave<Boolean> MANUAL_PLAY_VIEW_BUTTON_HIDE_WHEN_EXECUTE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_BUTTON_HIDE_WHEN_EXECUTE);
    /// 手动执行悬浮窗是否未使用时淡化
    public final static SettingSave<Boolean> MANUAL_PLAY_VIEW_NOT_USED_FADE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_NOT_USED_FADE);
    /// 手动执行悬浮窗淡化程度
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_NOT_USED_FADE_LEVEL = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_NOT_USED_FADE_LEVEL);
    /// 手动执行悬浮窗贴边距离
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_PADDING = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_PADDING);
    /// 手动执行悬浮窗按钮宽度
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_BUTTON_WIDTH = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_BUTTON_WIDTH);
    /// 手动执行悬浮窗按钮高度
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_BUTTON_HEIGHT = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_BUTTON_HEIGHT);
    /// 手动执行悬浮窗独立按钮大小
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_SINGLE_BUTTON_SIZE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_SINGLE_BUTTON_SIZE);
    /// 手动执行悬浮窗收起时宽度
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_ZOOM_SIZE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_ZOOM_SIZE);

    public void init(Activity activity) {
        APP_HIDE_ACTIVITY_BACKGROUND.handle(activity);
        APP_KEEP_ALIVE_SERVICE.handle(activity);
    }

    public void init(Application application) {
        // 首个 Activity 与后台窗口创建前就恢复应用的昼夜设置。
        NIGHT_MODE.handle();
        DYNAMIC_COLOR.handle(application);
    }
}
