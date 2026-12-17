package top.bogey.touch_tool.bean.save.task;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.AppLog;

/**
 * 任务摘要：列表标题、标签、搜索与触发器重排先用它判断，避免把整任务 Gson 解析搬到主线程。
 *
 * <p>字段只覆盖「不解析任务就能回答」的问题：标题/描述/标签/创建时间/根动作类型与数量、
 * 根开始动作的启用状态。动作类型集合用于回答「这个任务有没有某类触发器动作」，
 * 因此启动时重排闹钟/广播/传感器等不再需要解析无关任务。
 */
public class TaskSummary {
    /** 根任务里的一个开始动作（类型 + 启用状态） */
    public static class StartInfo {
        private String actionId;
        private String type;
        private boolean enable;

        public StartInfo() {
        }

        public StartInfo(String actionId, String type, boolean enable) {
            this.actionId = actionId;
            this.type = type;
            this.enable = enable;
        }

        public String getActionId() {
            return actionId;
        }

        public String getType() {
            return type;
        }

        public boolean isEnable() {
            return enable;
        }
    }

    private String id;
    private String title;
    private String description;
    private String screenId;

    // 旧版摘要没有指定屏绑定，管理页只需加载当前用户选择的整份任务。
    public String getScreenId() {
        return screenId == null ? "" : screenId;
    }
    private List<String> tags = new ArrayList<>();
    private long createTime;
    private int actionCount;
    // 根动作的动作类型名（去重），用于「有没有某类触发器」的快速判断
    private List<String> actionTypes = new ArrayList<>();
    private List<StartInfo> starts = new ArrayList<>();
    // 搜索用的全文（title-description，小写）
    private String searchText;

    public TaskSummary() {
    }

    public String getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public List<String> getTags() {
        return tags == null ? List.of() : tags;
    }

    public long getCreateTime() {
        return createTime;
    }

    public int getActionCount() {
        return actionCount;
    }

    public List<String> getActionTypes() {
        return actionTypes == null ? List.of() : actionTypes;
    }

    public List<StartInfo> getStarts() {
        return starts == null ? List.of() : starts;
    }

    public String getSearchText() {
        return searchText == null ? "" : searchText;
    }

    // 根任务里是否有任意开始动作处于启用状态（等价 Task.isEnable()，不需要解析任务）
    public boolean isEnable() {
        for (StartInfo start : getStarts()) {
            if (start.isEnable()) return true;
        }
        return false;
    }

    /**
     * 根动作里是否可能有 {@code actionClass} 的实例（含子类）。
     * 无法识别的历史类型按「可能有」处理，宁可多解析一个任务，也不要漏掉触发器。
     */
    public boolean hasActionClass(Class<? extends Action> actionClass) {
        for (String typeName : getActionTypes()) {
            ActionInfo info = actionInfo(typeName);
            if (info == null) return true;
            if (actionClass.isAssignableFrom(info.getClazz())) return true;
        }
        return false;
    }

    private static ActionInfo actionInfo(String typeName) {
        try {
            ActionType type = ActionType.valueOf(typeName);
            return ActionInfo.getActionInfo(type);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 触发器签名：只摘出开始动作的 JSON 串做摘要，用来判断一次保存是否动了触发器。
     * 卡片移动/普通改值不会改变它，保存后就不用再为重建触发器解析整任务。
     * 返回 null 表示解析失败，调用方按「触发器可能变了」处理。
     */
    public static String triggerSignature(String json) {
        if (json == null || json.isEmpty()) return "";
        try {
            return triggerSignatureFromTree(JsonParser.parseString(json));
        } catch (Exception e) {
            return null;
        }
    }

    // 冷加载已经拿到 JSON 树，直接读取签名，和字符串保存路径共用规则。
    static String triggerSignatureFromTree(JsonElement tree) {
        if (tree == null || !tree.isJsonObject()) return null;
        JsonObject root = tree.getAsJsonObject();
        JsonArray actions = array(object(root, "actionManager"), "actions");
        if (actions == null) actions = array(root, "actions");
        if (actions == null) return "";
        StringBuilder builder = new StringBuilder();
        for (JsonElement element : actions) {
            if (element == null || !element.isJsonObject()) continue;
            JsonObject action = element.getAsJsonObject();
            ActionInfo info = actionInfo(string(action, "type"));
            // 认不出类型时保守算进签名；认出不是开始动作就跳过。
            if (info != null && !StartAction.class.isAssignableFrom(info.getClazz())) continue;
            builder.append(action);
        }
        if (builder.length() == 0) return "";
        return Integer.toHexString(builder.toString().hashCode()) + ":" + builder.length();
    }

    // 从内存任务对象生成摘要：保存路径在后台线程序列化后顺带调用（O(根动作数)）
    public static TaskSummary from(Task task) {
        TaskSummary summary = new TaskSummary();
        summary.id = task.getId();
        summary.title = task.getTitle();
        if (task.getDisplayMode() == Task.DISPLAY_MODE_NAMED) summary.screenId = task.getScreenId();
        summary.description = task.getDescription();
        summary.tags = new ArrayList<>(task.getTags());
        summary.createTime = task.getCreateTime();
        summary.searchText = lower(task.getFullDescription());

        List<Action> actions = task.getActions();
        summary.actionCount = actions.size();
        Set<String> types = new LinkedHashSet<>();
        for (Action action : actions) {
            if (action == null) continue;
            ActionType type = action.getType();
            if (type == null) continue;
            types.add(type.name());
            if (action instanceof StartAction start) {
                summary.starts.add(new StartInfo(action.getId(), type.name(), start.isEnable()));
            }
        }
        summary.actionTypes = new ArrayList<>(types);
        return summary;
    }

    /**
     * 从存档 JSON 迁移摘要：只解析 JSON 树，不构造 Task/Action（构造才是冷启动卡顿的来源）。
     * 存档结构里动作在 {@code actionManager.actions}、标签在 {@code tagManager.tags}
     * （老/手工 JSON 里也可能是顶层 actions/tags，两种都兼容）。
     * 开始动作的启用状态取第一个针脚（StartAction 的 enablePin 总是第一个）。
     */
    public static TaskSummary fromJson(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            TaskSummary summary = new TaskSummary();
            summary.id = string(root, "id");
            summary.title = string(root, "title");
            if (number(root, "displayMode") == Task.DISPLAY_MODE_NAMED) summary.screenId = string(root, "screenId");
            summary.description = string(root, "description");
            summary.createTime = number(root, "createTime");
            summary.tags = new ArrayList<>();
            JsonArray tags = array(object(root, "tagManager"), "tags");
            if (tags == null) tags = array(root, "tags");
            if (tags != null) {
                for (JsonElement tag : tags) {
                    if (tag != null && tag.isJsonPrimitive()) summary.tags.add(tag.getAsString());
                }
            }
            summary.searchText = lower(join(summary.title, summary.description));

            JsonArray actions = array(object(root, "actionManager"), "actions");
            if (actions == null) actions = array(root, "actions");
            summary.actionCount = actions == null ? 0 : actions.size();
            Set<String> types = new LinkedHashSet<>();
            if (actions != null) {
                for (JsonElement element : actions) {
                    if (element == null || !element.isJsonObject()) continue;
                    JsonObject action = element.getAsJsonObject();
                    String type = string(action, "type");
                    if (type == null) continue;
                    types.add(type);
                    ActionInfo info = actionInfo(type);
                    if (info != null && StartAction.class.isAssignableFrom(info.getClazz())) {
                        summary.starts.add(new StartInfo(string(action, "id"), type, startEnabled(action)));
                    }
                }
            }
            summary.actionTypes = new ArrayList<>(types);
            return summary;
        } catch (Exception e) {
            AppLog.e(e);
            return null;
        }
    }

    // 开始动作的启用开关：第一个针脚（PinBoolean 的 value），读不到按启用处理（与老数据默认一致）
    private static boolean startEnabled(JsonObject action) {
        JsonArray pins = array(action, "pins");
        if (pins == null || pins.isEmpty()) return true;
        JsonElement pin = pins.get(0);
        if (pin == null || !pin.isJsonObject()) return true;
        JsonElement value = pin.getAsJsonObject().get("value");
        if (value == null || !value.isJsonObject()) return true;
        JsonElement flag = value.getAsJsonObject().get("value");
        if (flag == null || !flag.isJsonPrimitive() || !flag.getAsJsonPrimitive().isBoolean()) return true;
        return flag.getAsBoolean();
    }

    private static JsonArray array(JsonObject object, String key) {
        if (object == null) return null;
        JsonElement element = object.get(key);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : null;
    }

    private static JsonObject object(JsonObject object, String key) {
        if (object == null) return null;
        JsonElement element = object.get(key);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static String string(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : null;
    }

    private static long number(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive()) return 0;
        try {
            return element.getAsLong();
        } catch (Exception e) {
            return 0;
        }
    }

    private static String lower(String text) {
        return text == null ? "" : text.toLowerCase();
    }

    private static String join(String title, String description) {
        String left = title == null ? "" : title;
        String right = description == null ? "" : description;
        if (left.isEmpty()) return right;
        if (right.isEmpty()) return left;
        return left + "-" + right;
    }
}
