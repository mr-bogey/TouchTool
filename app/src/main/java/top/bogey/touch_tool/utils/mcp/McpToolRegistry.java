package top.bogey.touch_tool.utils.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;

// MCP 工具注册表：每个可手动执行的任务对应一个工具，工具名 task_<任务id 去横线>
public class McpToolRegistry {
    public record ToolInfo(String name, Task task) {
    }

    private McpToolRegistry() {
    }

    public static String toolName(String taskId) {
        return "task_" + taskId.replace("-", "");
    }

    public static List<ToolInfo> tools() {
        List<ToolInfo> list = new ArrayList<>();
        for (Task task : TaskSaver.getInstance().getTasks(ManualStartAction.class)) {
            if (task == null) continue;
            if (findStartAction(task) == null) continue;
            list.add(new ToolInfo(toolName(task.getId()), task));
        }
        return list;
    }

    public static Task find(String name) {
        if (name == null) return null;
        for (ToolInfo info : tools()) {
            if (info.name().equals(name)) return info.task();
        }
        return null;
    }

    // tools/list 的 JSON：工具名 + 标题描述 + 入参 schema（waitMs 等待结果、resultVariable 指定回传变量）
    public static JsonArray buildToolList() {
        JsonArray array = new JsonArray();
        for (ToolInfo info : tools()) {
            JsonObject tool = new JsonObject();
            tool.addProperty("name", info.name());

            String title = info.task().getTitle();
            String description = info.task().getDescription();
            StringBuilder builder = new StringBuilder(title == null ? "" : title);
            if (description != null && !description.isEmpty()) builder.append("：").append(description);
            tool.addProperty("description", builder.toString());

            JsonObject waitMs = new JsonObject();
            waitMs.addProperty("type", "integer");
            waitMs.addProperty("minimum", 0);
            waitMs.addProperty("maximum", 30000);
            waitMs.addProperty("description", "等待任务结束的毫秒数（0 表示只启动不等结果）");
            JsonObject resultVariable = new JsonObject();
            resultVariable.addProperty("type", "string");
            resultVariable.addProperty("description", "任务结束后回传的变量名或 id（配合 waitMs 使用）");

            JsonObject properties = new JsonObject();
            properties.add("waitMs", waitMs);
            properties.add("resultVariable", resultVariable);

            JsonObject schema = new JsonObject();
            schema.addProperty("type", "object");
            schema.add("properties", properties);
            schema.addProperty("additionalProperties", false);
            tool.add("inputSchema", schema);
            array.add(tool);
        }
        return array;
    }

    // 任务的手动执行入口：优先已启用的，其次任意一个
    public static ManualStartAction findStartAction(Task task) {
        if (task == null) return null;
        ManualStartAction fallback = null;
        for (Action action : task.getActions(ManualStartAction.class)) {
            ManualStartAction startAction = (ManualStartAction) action;
            if (startAction.isEnable()) return startAction;
            if (fallback == null) fallback = startAction;
        }
        return fallback;
    }

    // 调试用：工具数量
    public static int size() {
        return tools().size();
    }

    // 服务端标识（initialize 的 serverInfo）
    public static JsonObject serverInfo() {
        JsonObject info = new JsonObject();
        info.addProperty("name", "TouchTool");
        info.addProperty("version", String.valueOf(MainApplication.getInstance().getPackageName()));
        return info;
    }
}
