package top.bogey.touch_tool.bean.save.setting;

import android.graphics.Color;
import android.graphics.Point;

import top.bogey.touch_tool.R;

// 设置键的类型化单一事实源：SettingSaver 里每个键都引用这里的 SettingDef，
// 键名、分类、默认值与标题资源集中登记，新增设置项必须在这里登记；
// 键名与使用方不一致由 SettingGuardTest 拦下
public class SettingKeys {
    private SettingKeys() {
    }

    /// 运行次数
    public final static SettingDef<Integer> APP_RUN_TIMES = new SettingDef<>("APP_RUN_TIMES", "自动记录", 0, 0);

    /// 运行错误
    public final static SettingDef<String> APP_RUNNING_ERROR = new SettingDef<>("APP_RUNNING_ERROR", "自动记录", "", 0);

    /// 悬浮窗位置
    public final static SettingDef<Point> FLOAT_VIEW_POS = new SettingDef<>("FLOAT_VIEW_POS", "自动记录", new Point(0, 0), 0);

    /// 控件选择器选择方式
    public final static SettingDef<Integer> NODE_PICKER_PICK_TYPE = new SettingDef<>("NODE_PICKER_PICK_TYPE", "自动记录", 0, 0);

    /// 服务是否已启用
    public final static SettingDef<Boolean> APP_SERVICE = new SettingDef<>("APP_SERVICE", "应用", false, R.string.app_setting_enable);

    /// 用户是否主动关闭过服务总开关：主动关过后系统无障碍重连也不自动开启
    public final static SettingDef<Boolean> APP_SERVICE_MANUAL_OFF = new SettingDef<>("APP_SERVICE_MANUAL_OFF", "应用", false, 0);

    /// 上次无障碍连接是否未收到正常的解绑回调
    public final static SettingDef<Boolean> APP_SERVICE_LAST_CONNECTED = new SettingDef<>("APP_SERVICE_LAST_CONNECTED", "自动记录", false, 0);

    /// 是否已显示服务开启提示
    public final static SettingDef<Boolean> SHOW_APP_SERVICE_ENABLE_TIPS = new SettingDef<>("SHOW_APP_SERVICE_ENABLE_TIPS", "应用", false, 0);

    /// 隐藏应用后台
    public final static SettingDef<Boolean> APP_HIDE_ACTIVITY_BACKGROUND = new SettingDef<>("APP_HIDE_ACTIVITY_BACKGROUND", "应用", false, R.string.app_setting_hide_back);

    /// 前台保活服务
    public final static SettingDef<Boolean> APP_KEEP_ALIVE_SERVICE = new SettingDef<>("APP_KEEP_ALIVE_SERVICE", "应用", false, R.string.app_setting_forge_service);

    /// 超级用户权限
    public final static SettingDef<Integer> PERMISSION_SUPER_USER = new SettingDef<>("PERMISSION_SUPER_USER", "权限", 0, R.string.permission_setting_super_user);

    /// 通知权限
    public final static SettingDef<Integer> PERMISSION_NOTIFICATION = new SettingDef<>("PERMISSION_NOTIFICATION", "权限", 0, R.string.permission_setting_notification_type);

    /// 精确时间权限
    public final static SettingDef<Boolean> PERMISSION_EXACT_ALARM = new SettingDef<>("PERMISSION_EXACT_ALARM", "权限", false, R.string.permission_setting_alarm);

    /// 蓝牙权限
    public final static SettingDef<Boolean> PERMISSION_BLUETOOTH = new SettingDef<>("PERMISSION_BLUETOOTH", "权限", false, R.string.permission_setting_bluetooth);

    /// 定位权限
    public final static SettingDef<Boolean> PERMISSION_LOCATION = new SettingDef<>("PERMISSION_LOCATION", "权限", false, R.string.permission_setting_location);

    /// 自动备份
    public final static SettingDef<Integer> TASK_AUTO_BACKUP = new SettingDef<>("TASK_AUTO_BACKUP", "任务", 0, R.string.app_setting_auto_backup);

    public final static SettingDef<Integer> TASK_AUTO_BACKUP_TIMES = new SettingDef<>("TASK_AUTO_BACKUP_TIMES", "任务", 0, 0);

    /// 是否手势轨迹
    public final static SettingDef<Boolean> TASK_GESTURE_TRACE = new SettingDef<>("TASK_GESTURE_TRACE", "任务", false, R.string.task_setting_show_touch);

    /// 是否显示目标标记
    public final static SettingDef<Boolean> TASK_TARGET_MARK = new SettingDef<>("TASK_TARGET_MARK", "任务", false, R.string.task_setting_show_target_area);

    /// 是否显示任务运行提示
    public final static SettingDef<Boolean> TASK_RUNNING_TIPS = new SettingDef<>("TASK_RUNNING_TIPS", "任务", true, R.string.task_setting_start_tips);

    /// 是否记录任务详细日志
    public final static SettingDef<Boolean> TASK_DETAIL_LOG = new SettingDef<>("TASK_DETAIL_LOG", "任务", true, R.string.task_setting_detail_log);

    /// 是否每次重置任务运行日志
    public final static SettingDef<Boolean> TASK_RESET_DETAIL_LOG = new SettingDef<>("TASK_RESET_DETAIL_LOG", "任务", false, R.string.task_setting_log_reset_on_start);

    /// 是否启用音量键关闭任务
    public final static SettingDef<Boolean> TASK_VOLUME_KEY_STOP = new SettingDef<>("TASK_VOLUME_KEY_STOP", "任务", false, R.string.task_setting_volume_button_exit);

    /// 任务默认运行屏幕（0 = 主屏，1 = 虚拟屏；任务自身的「运行屏幕」可覆盖）
    public final static SettingDef<String> DISPLAY_SCREENS = new SettingDef<>("DISPLAY_SCREENS", "任务", "[]", R.string.task_setting_display_mode);
    public final static SettingDef<String> DISPLAY_DEFAULT_ID = new SettingDef<>("DISPLAY_DEFAULT_ID", "任务", "", R.string.task_setting_display_mode);
    public final static SettingDef<Boolean> DISPLAY_SHOW_TEMP = new SettingDef<>("DISPLAY_SHOW_TEMP", "任务", true, R.string.task_setting_display_mode);
    public final static SettingDef<Boolean> DISPLAY_SHOW_THUMB = new SettingDef<>("DISPLAY_SHOW_THUMB", "任务", true, R.string.task_setting_display_mode);
    public final static SettingDef<Boolean> DISPLAY_PARK_MAIN = new SettingDef<>("DISPLAY_PARK_MAIN", "任务", false, R.string.task_setting_display_mode);
    public final static SettingDef<Integer> TASK_DISPLAY_MODE = new SettingDef<>("TASK_DISPLAY_MODE", "任务", 0, R.string.task_setting_display_mode);

    /// 手势节奏（0 = 自然，1 = 瞬时；瞬时供回放/测试使用）
    public final static SettingDef<Integer> TASK_GESTURE_PACING = new SettingDef<>("TASK_GESTURE_PACING", "任务", 0, R.string.task_setting_gesture_pacing);

    /// 虚拟屏实时预览悬浮窗
    public final static SettingDef<Boolean> TASK_DISPLAY_PREVIEW = new SettingDef<>("TASK_DISPLAY_PREVIEW", "任务", false, R.string.task_setting_display_preview);

    /// 预览窗口点击穿透（F3，可选）：开启后预览只显示画面，触摸落到下面的应用
    public final static SettingDef<Boolean> TASK_DISPLAY_PREVIEW_CLICK_THROUGH = new SettingDef<>("TASK_DISPLAY_PREVIEW_CLICK_THROUGH", "任务", false, R.string.display_preview_click_through);

    /// 任务录制（C4，调试用）：把虚拟屏画面按 JPEG 序列 + 时间戳清单录到缓存目录；默认关闭
    public final static SettingDef<Boolean> TASK_DISPLAY_RECORD = new SettingDef<>("TASK_DISPLAY_RECORD", "任务", false, R.string.display_record);

    /// 建屏参数（A1）：JSON 字符串，空串表示跟随主屏
    public final static SettingDef<String> TASK_DISPLAY_PROFILE = new SettingDef<>("TASK_DISPLAY_PROFILE", "任务", "", R.string.display_profile);

    /// flags 预设（A4）：0 兼容 / 1 默认 / 2 独占
    public final static SettingDef<Integer> TASK_DISPLAY_FLAGS_PRESET = new SettingDef<>("TASK_DISPLAY_FLAGS_PRESET", "任务", 1, R.string.display_flags_preset);

    /// 并发虚拟屏上限（A2，默认 3）

    /// 屏生命周期默认策略（A3）：0 销毁 / 1 保留到空闲 / 2 保留指定分钟
    public final static SettingDef<Integer> TASK_DISPLAY_KEEP_ALIVE_MODE = new SettingDef<>("TASK_DISPLAY_KEEP_ALIVE_MODE", "任务", 0, R.string.display_keep_alive);

    /// 保留指定分钟策略的默认分钟数
    public final static SettingDef<Integer> TASK_DISPLAY_KEEP_ALIVE_MINUTES = new SettingDef<>("TASK_DISPLAY_KEEP_ALIVE_MINUTES", "任务", 5, R.string.display_keep_alive_minutes);

    /// 主屏接管超时（分钟，0 = 不超时）
    public final static SettingDef<Integer> TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT = new SettingDef<>("TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT", "任务", 10, R.string.display_main_takeover_timeout);

    /// 切走后自动把应用挪回虚拟屏（默认关闭，避免抢用户界面）
    public final static SettingDef<Boolean> TASK_DISPLAY_AUTO_MOVE_BACK = new SettingDef<>("TASK_DISPLAY_AUTO_MOVE_BACK", "任务", false, R.string.display_auto_move_back);
    public final static SettingDef<Integer> TASK_DISPLAY_AUTO_MOVE_DELAY = new SettingDef<>("TASK_DISPLAY_AUTO_MOVE_DELAY", "任务", 1, R.string.display_auto_move_delay);

    /// 小窗出现时自动收进虚拟屏（默认关闭，避免抢用户界面）
    public final static SettingDef<Boolean> TASK_DISPLAY_SMALL_WINDOW_TAKEOVER = new SettingDef<>("TASK_DISPLAY_SMALL_WINDOW_TAKEOVER", "任务", false, R.string.display_small_window_takeover);

    /// 小窗收进前等待秒数（0 表示立即）
    public final static SettingDef<Integer> TASK_DISPLAY_SMALL_WINDOW_DELAY = new SettingDef<>("TASK_DISPLAY_SMALL_WINDOW_DELAY", "任务", 2, R.string.display_small_window_delay);

    /// 挂机保活方式（E1）：0 关闭 / 1 前台服务+白名单 / 2 定期活性触摸 / 3 PARTIAL_WAKE_LOCK
    public final static SettingDef<Integer> TASK_DISPLAY_ACTIVITY_KEEP = new SettingDef<>("TASK_DISPLAY_ACTIVITY_KEEP", "任务", 0, R.string.display_activity_keep);

    /// 保活活性触摸间隔（分钟）
    public final static SettingDef<Integer> TASK_DISPLAY_ACTIVITY_KEEP_INTERVAL = new SettingDef<>("TASK_DISPLAY_ACTIVITY_KEEP_INTERVAL", "任务", 5, R.string.display_activity_keep_interval);

    public final static SettingDef<String> LLM_BASE_URL = new SettingDef<>("LLM_BASE_URL", "LLM", "https://api.openai.com/v1", R.string.llm_config_base_url);

    public final static SettingDef<String> LLM_MODEL = new SettingDef<>("LLM_MODEL", "LLM", "gpt-4o-mini", R.string.llm_config_model);

    public final static SettingDef<String> LLM_API_KEY = new SettingDef<>("LLM_API_KEY", "LLM", "", R.string.llm_config_api_key);

    public final static SettingDef<String> LLM_PROFILES_JSON = new SettingDef<>("LLM_PROFILES_JSON", "LLM", "", 0);

    public final static SettingDef<String> LLM_ACTIVE_PROFILE_ID = new SettingDef<>("LLM_ACTIVE_PROFILE_ID", "LLM", "", 0);

    public final static SettingDef<Boolean> LLM_PROFILES_MIGRATED = new SettingDef<>("LLM_PROFILES_MIGRATED", "LLM", false, 0);

    public final static SettingDef<String> TASK_QUICK_TASK_ID = new SettingDef<>("TASK_QUICK_TASK_ID", "快捷", "", 0);

    /// 单次任务运行的并行分支上限（0 = 不限制）
    public final static SettingDef<Integer> TASK_BRANCH_LIMIT = new SettingDef<>("TASK_BRANCH_LIMIT", "任务", 0, R.string.task_setting_branch_limit);

    /// 蓝图是否可编辑
    public final static SettingDef<Boolean> BLUEPRINT_EDITABLE = new SettingDef<>("BLUEPRINT_EDITABLE", "蓝图", true, 0);

    /// 蓝图最后打开的分组
    public final static SettingDef<String> BLUEPRINT_LAST_GROUP = new SettingDef<>("BLUEPRINT_LAST_GROUP", "蓝图", "", 0);

    public final static SettingDef<Boolean> APP_AUTO_RESTART_SERVICE = new SettingDef<>("APP_AUTO_RESTART_SERVICE", "应用", false, 0);

    public final static SettingDef<Boolean> APP_AUTO_START = new SettingDef<>("APP_AUTO_START", "应用", false, R.string.app_setting_auto_start);

    public final static SettingDef<Boolean> APP_LOG_EVENT = new SettingDef<>("APP_LOG_EVENT", "应用", false, R.string.app_setting_log_event);

    /// 蓝图最后打开的子分组
    public final static SettingDef<String> BLUEPRINT_LAST_SUB_GROUP = new SettingDef<>("BLUEPRINT_LAST_SUB_GROUP", "蓝图", "", 0);

    /// 任务页最后停留的分组
    public final static SettingDef<String> TASK_LAST_GROUP = new SettingDef<>("TASK_LAST_GROUP", "任务", "", 0);

    /// 蓝图卡片搜索展开状态
    public final static SettingDef<Boolean> BLUEPRINT_CARD_SEARCH_EXPAND = new SettingDef<>("BLUEPRINT_CARD_SEARCH_EXPAND", "蓝图", false, 0);

    /// 蓝图卡片默认展开状态
    public final static SettingDef<Integer> BLUEPRINT_CARD_EXPAND_STATE = new SettingDef<>("BLUEPRINT_CARD_EXPAND_STATE", "蓝图", 2, R.string.blueprint_setting_card_default);

    /// 蓝图卡片整理时默认间距
    public final static SettingDef<Integer> BLUEPRINT_CARD_ARRANGE_PADDING = new SettingDef<>("BLUEPRINT_CARD_ARRANGE_PADDING", "蓝图", 2, R.string.blueprint_setting_arrange_card_offset);

    /// 蓝图搜索带拼音
    public final static SettingDef<Boolean> BLUEPRINT_SEARCH_WITH_PINYIN = new SettingDef<>("BLUEPRINT_SEARCH_WITH_PINYIN", "蓝图", false, 0);

    /// 蓝图搜索带位置
    public final static SettingDef<Boolean> BLUEPRINT_SEARCH_WITH_POSITION = new SettingDef<>("BLUEPRINT_SEARCH_WITH_POSITION", "蓝图", false, 0);

    /// 蓝图搜索带大小写
    public final static SettingDef<Boolean> BLUEPRINT_SEARCH_WITH_CASE = new SettingDef<>("BLUEPRINT_SEARCH_WITH_CASE", "蓝图", false, 0);

    /// 蓝图搜索带正则
    public final static SettingDef<Boolean> BLUEPRINT_SEARCH_WITH_REGEX = new SettingDef<>("BLUEPRINT_SEARCH_WITH_REGEX", "蓝图", false, 0);

    /// 小窗优化
    public final static SettingDef<Boolean> FREE_FORM_OPTIMIZE = new SettingDef<>("FREE_FORM_OPTIMIZE", "偏好", false, R.string.preference_setting_support_free_form);

    /// 夜间模式
    public final static SettingDef<Integer> NIGHT_MODE = new SettingDef<>("NIGHT_MODE", "偏好", 0, R.string.preference_setting_theme);

    /// 动态颜色
    public final static SettingDef<Boolean> DYNAMIC_COLOR = new SettingDef<>("DYNAMIC_COLOR", "偏好", true, R.string.preference_setting_color);

    public final static SettingDef<Integer> DYNAMIC_COLOR_OPTIONS = new SettingDef<>("DYNAMIC_COLOR_OPTIONS", "偏好", Color.BLACK, 0);

    /// 手动执行悬浮窗展开状态
    public final static SettingDef<Boolean> MANUAL_PLAY_VIEW_EXPAND_STATE = new SettingDef<>("MANUAL_PLAY_VIEW_EXPAND_STATE", "悬浮窗", false, 0);

    /// 手动执行悬浮窗位置
    public final static SettingDef<Point> MANUAL_PLAY_VIEW_POS = new SettingDef<>("MANUAL_PLAY_VIEW_POS", "悬浮窗", new Point(0, 0), 0);

    /// 手动执行悬浮窗显示时机
    public final static SettingDef<Integer> MANUAL_PLAY_VIEW_SHOW_TYPE = new SettingDef<>("MANUAL_PLAY_VIEW_SHOW_TYPE", "悬浮窗", 2, R.string.preference_setting_manual_play);

    /// 手动执行悬浮窗按钮暂停/停止
    public final static SettingDef<Integer> MANUAL_PLAY_VIEW_BUTTON_PAUSE_TYPE = new SettingDef<>("MANUAL_PLAY_VIEW_BUTTON_PAUSE_TYPE", "悬浮窗", 0, R.string.preference_setting_manual_play_pause);

    /// 手动执行悬浮窗按钮长按跳转
    public final static SettingDef<Boolean> MANUAL_PLAY_VIEW_BUTTON_LONG_PRESS_JUMP = new SettingDef<>("MANUAL_PLAY_VIEW_BUTTON_LONG_PRESS_JUMP", "悬浮窗", false, R.string.preference_setting_manual_play_goto_task);

    /// 手动执行悬浮窗隐藏策略
    public final static SettingDef<Integer> MANUAL_PLAY_VIEW_HIDE_TYPE = new SettingDef<>("MANUAL_PLAY_VIEW_HIDE_TYPE", "悬浮窗", 0, R.string.preference_setting_manual_play_hide);

    /// 手动执行悬浮窗是否截屏时隐藏
    public final static SettingDef<Boolean> MANUAL_PLAY_VIEW_HIDE_WHEN_SCREENSHOT = new SettingDef<>("MANUAL_PLAY_VIEW_HIDE_WHEN_SCREENSHOT", "悬浮窗", false, R.string.preference_setting_manual_play_hide_when_screen_shot);

    /// 手动执行悬浮窗按钮是否执行时隐藏
    public final static SettingDef<Boolean> MANUAL_PLAY_VIEW_BUTTON_HIDE_WHEN_EXECUTE = new SettingDef<>("MANUAL_PLAY_VIEW_BUTTON_HIDE_WHEN_EXECUTE", "悬浮窗", false, R.string.preference_setting_manual_playing_hide);

    /// 手动执行悬浮窗是否未使用时淡化
    public final static SettingDef<Boolean> MANUAL_PLAY_VIEW_NOT_USED_FADE = new SettingDef<>("MANUAL_PLAY_VIEW_NOT_USED_FADE", "悬浮窗", true, R.string.preference_setting_manual_not_play_hide);

    /// 手动执行悬浮窗淡化程度
    public final static SettingDef<Integer> MANUAL_PLAY_VIEW_NOT_USED_FADE_LEVEL = new SettingDef<>("MANUAL_PLAY_VIEW_NOT_USED_FADE_LEVEL", "悬浮窗", 50, R.string.preference_setting_manual_not_play_hide_alpha);

    /// 手动执行悬浮窗贴边距离
    public final static SettingDef<Integer> MANUAL_PLAY_VIEW_PADDING = new SettingDef<>("MANUAL_PLAY_VIEW_PADDING", "悬浮窗", 0, R.string.preference_setting_manual_play_padding);

    /// 手动执行悬浮窗按钮宽度
    public final static SettingDef<Integer> MANUAL_PLAY_VIEW_BUTTON_WIDTH = new SettingDef<>("MANUAL_PLAY_VIEW_BUTTON_WIDTH", "悬浮窗", 1, R.string.preference_setting_manual_play_size);

    /// 手动执行悬浮窗按钮高度
    public final static SettingDef<Integer> MANUAL_PLAY_VIEW_BUTTON_HEIGHT = new SettingDef<>("MANUAL_PLAY_VIEW_BUTTON_HEIGHT", "悬浮窗", 1, R.string.preference_setting_manual_play_height);

    /// 手动执行悬浮窗独立按钮大小
    public final static SettingDef<Integer> MANUAL_PLAY_VIEW_SINGLE_BUTTON_SIZE = new SettingDef<>("MANUAL_PLAY_VIEW_SINGLE_BUTTON_SIZE", "悬浮窗", 1, R.string.preference_setting_manual_play_single_size);

    /// 手动执行悬浮窗收起时宽度
    public final static SettingDef<Integer> MANUAL_PLAY_VIEW_ZOOM_SIZE = new SettingDef<>("MANUAL_PLAY_VIEW_ZOOM_SIZE", "悬浮窗", 1, R.string.preference_setting_manual_play_close_size);

}
