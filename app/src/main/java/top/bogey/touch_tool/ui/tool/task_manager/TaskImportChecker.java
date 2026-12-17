package top.bogey.touch_tool.ui.tool.task_manager;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.AppLog;

/**
 * 导入预检：把「原始 JSON」与「实际解析结果」对照，提前算出导入后会丢什么。
 * <p>
 * 对齐 APK 的 ad0.d：未知动作类型、读不出来的动作、整任务读不出来、连线指向已不存在的卡。
 * 只读不改；JSON 解析失败时返回空结果，后续仍按原有流程提示，不额外拦截。
 */
public final class TaskImportChecker {
    public enum Kind {UNKNOWN_TYPES, MISSING_ACTIONS, TASK_MISSING, BROKEN_LINKS}

    public static final class Issue {
        public final Kind kind;
        public final int count;
        public final List<String> names;

        public Issue(Kind kind, int count, List<String> names) {
            this.kind = kind;
            this.count = count;
            this.names = names == null ? Collections.emptyList() : names;
        }
    }

    public static final class TaskIssues {
        public final String title;
        public final List<Issue> issues;

        public TaskIssues(String title, List<Issue> issues) {
            this.title = title;
            this.issues = issues;
        }
    }

    public static final class Result {
        private final List<TaskIssues> tasks = new ArrayList<>();

        public List<TaskIssues> getTasks() {
            return tasks;
        }

        public boolean hasProblems() {
            return !tasks.isEmpty();
        }
    }

    private static final Set<String> KNOWN_TYPES = new HashSet<>();

    static {
        for (ActionType type : ActionType.values()) {
            if (type != null) KNOWN_TYPES.add(type.name());
        }
    }

    private TaskImportChecker() {
    }

    public static Result check(String json, TaskRecord record) {
        Result result = new Result();
        if (json == null || record == null) return result;

        List<RawTask> rawTasks = new ArrayList<>();
        try {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonObject()) return result;
            JsonArray tasks = array(root.getAsJsonObject(), "tasks");
            for (JsonElement element : tasks) {
                if (element.isJsonObject()) collect(element.getAsJsonObject(), rawTasks);
            }
        } catch (Exception e) {
            AppLog.e(e);
            return result;
        }
        if (rawTasks.isEmpty()) return result;

        Map<String, Task> byId = new HashMap<>();
        Map<String, Task> byTitle = new HashMap<>();
        for (Task task : record.tasks()) {
            index(task, byId, byTitle);
        }

        for (RawTask raw : rawTasks) {
            Task parsed = raw.id == null ? null : byId.get(raw.id);
            if (parsed == null && raw.title != null) parsed = byTitle.get(raw.title);

            List<Issue> issues = new ArrayList<>();

            int unknownCount = 0;
            List<String> unknownNames = new ArrayList<>();
            for (List<String> titles : raw.unknownTypes.values()) {
                unknownCount += titles.size();
                unknownNames.addAll(titles);
            }
            if (unknownCount > 0) issues.add(new Issue(Kind.UNKNOWN_TYPES, unknownCount, unknownNames));

            if (parsed == null) {
                issues.add(new Issue(Kind.TASK_MISSING, 1, Collections.emptyList()));
            } else {
                Set<String> parsedActionIds = new HashSet<>();
                List<Action> parsedActions = parsed.getActions();
                if (parsedActions != null) {
                    for (Action action : parsedActions) {
                        if (action != null && action.getId() != null) parsedActionIds.add(action.getId());
                    }
                }

                List<String> missingNames = new ArrayList<>();
                for (Map.Entry<String, String> entry : raw.actionNames.entrySet()) {
                    String id = entry.getKey();
                    String title = entry.getValue();
                    if (id == null || parsedActionIds.contains(id)) continue;
                    if (title != null && !title.isEmpty()) missingNames.add(title);
                }
                if (!missingNames.isEmpty()) {
                    issues.add(new Issue(Kind.MISSING_ACTIONS, missingNames.size(), missingNames));
                } else {
                    int parsedCount = parsedActions == null ? 0 : parsedActions.size();
                    int missing = raw.actionCount - parsedCount - unknownCount;
                    if (missing > 0) issues.add(new Issue(Kind.MISSING_ACTIONS, missing, Collections.emptyList()));
                }

                int brokenLinks = 0;
                Set<String> brokenNames = new LinkedHashSet<>();
                for (Link link : raw.links) {
                    if (link.targetId == null || link.targetId.isEmpty()) continue;
                    if (parsedActionIds.contains(link.targetId)) continue;
                    brokenLinks++;
                    if (link.sourceTitle != null && !link.sourceTitle.isEmpty()) {
                        brokenNames.add(link.sourceTitle);
                    }
                }
                if (brokenLinks > 0) {
                    issues.add(new Issue(Kind.BROKEN_LINKS, brokenLinks, new ArrayList<>(brokenNames)));
                }
            }

            if (!issues.isEmpty()) {
                result.tasks.add(new TaskIssues(raw.title == null ? "" : raw.title, issues));
            }
        }
        return result;
    }

    private static void collect(JsonObject taskJson, List<RawTask> out) {
        RawTask raw = new RawTask();
        raw.id = string(taskJson, "id");
        raw.title = string(taskJson, "title");

        JsonObject actionManager = object(taskJson, "actionManager");
        for (JsonElement element : array(actionManager, "actions")) {
            if (!element.isJsonObject()) continue;
            JsonObject actionJson = element.getAsJsonObject();
            String actionId = string(actionJson, "id");
            String type = string(actionJson, "type");
            String title = string(actionJson, "title");
            raw.actionCount++;
            if (actionId != null) raw.actionNames.put(actionId, title == null ? "" : title);
            if (type == null || !KNOWN_TYPES.contains(type)) {
                raw.unknownTypes.computeIfAbsent(type == null ? "" : type, t -> new ArrayList<>())
                        .add(title == null ? "" : title);
            }
            for (JsonElement pinElement : array(actionJson, "pins")) {
                if (!pinElement.isJsonObject()) continue;
                JsonObject links = object(pinElement.getAsJsonObject(), "links");
                for (Map.Entry<String, JsonElement> entry : links.entrySet()) {
                    JsonElement target = entry.getValue();
                    if (target == null || !target.isJsonPrimitive()) continue;
                    raw.links.add(new Link(target.getAsString(), title));
                }
            }
        }
        out.add(raw);

        JsonObject taskManager = object(taskJson, "taskManager");
        for (JsonElement element : array(taskManager, "tasks")) {
            if (element.isJsonObject()) collect(element.getAsJsonObject(), out);
        }
    }

    private static void index(Task task, Map<String, Task> byId, Map<String, Task> byTitle) {
        if (task == null) return;
        if (task.getId() != null) byId.put(task.getId(), task);
        if (task.getTitle() != null) byTitle.putIfAbsent(task.getTitle(), task);
        List<Task> children = task.getTasks();
        if (children != null) {
            for (Task child : children) {
                index(child, byId, byTitle);
            }
        }
    }

    private static String string(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : null;
    }

    private static JsonObject object(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : new JsonObject();
    }

    private static JsonArray array(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : new JsonArray();
    }

    private static final class RawTask {
        private String id;
        private String title;
        private int actionCount;
        private final Map<String, String> actionNames = new LinkedHashMap<>();
        private final Map<String, List<String>> unknownTypes = new LinkedHashMap<>();
        private final List<Link> links = new ArrayList<>();
    }

    private static final class Link {
        private final String targetId;
        private final String sourceTitle;

        private Link(String targetId, String sourceTitle) {
            this.targetId = targetId;
            this.sourceTitle = sourceTitle;
        }
    }
}
