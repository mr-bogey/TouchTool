package top.bogey.touch_tool.script.api;

import android.os.Handler;
import android.os.Looper;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.save.variable.VariableSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.HttpUtil;
import top.bogey.touch_tool.utils.tree.NodeFilter;
import top.bogey.touch_tool.utils.tree.NodeFilters;
import top.bogey.touch_tool.utils.tree.NodeSearchUtil;

// 脚本 API（C2 白名单内的宿主能力）：读写变量、执行任务、日志、HTTP、只读节点查询、可中断等待。
// 所有方法只暴露基础类型，脚本侧拿不到 TaskRunnable 等宿主对象；等待与执行都受截止时间约束。
// 试运行用只读模式：日志进回调、不允许写变量/执行任务/POST，避免编辑期产生副作用
public class ScriptApi {
    private final TaskRunnable runnable;
    private final long deadline;
    private final BooleanSupplier stopped;
    private final Consumer<String> logger;
    private final boolean readOnly;

    public ScriptApi(TaskRunnable runnable, long deadline, BooleanSupplier stopped) {
        this(runnable, deadline, stopped, null, false);
    }

    public ScriptApi(TaskRunnable runnable, long deadline, BooleanSupplier stopped, Consumer<String> logger, boolean readOnly) {
        this.runnable = runnable;
        this.deadline = deadline;
        this.stopped = stopped;
        this.logger = logger;
        this.readOnly = readOnly;
    }

    // 编辑器「试运行」用：无任务运行时、只读、日志走回调
    public static ScriptApi preview(long timeoutMs, Consumer<String> logger) {
        return new ScriptApi(null, System.currentTimeMillis() + Math.max(timeoutMs, 1), null, logger, true);
    }

    // 中止检查：超时或被停止时抛 Error，由 ScriptEngineHost 转成错误结果
    private void checkStop() {
        if (stopped != null && stopped.getAsBoolean()) throw new Error("脚本执行被停止");
        if (deadline > 0 && System.currentTimeMillis() > deadline) throw new Error("脚本执行超时");
    }

    // 可中断等待：受同一截止时间约束，50ms 粒度响应停止。
    // 方法名不能用 wait：Rhino 会把它解析到 Object.wait(long) 而抛 IllegalMonitorStateException
    public void sleep(int millis) {
        long target = System.currentTimeMillis() + Math.max(millis, 0);
        while (true) {
            checkStop();
            long remaining = target - System.currentTimeMillis();
            if (remaining <= 0) return;
            try {
                Thread.sleep(Math.min(remaining, 50));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Error("脚本等待被中断");
            }
        }
    }

    // 写日志：优先给试运行回调；正式运行时写任务日志；JVM 场景两者都没有时忽略
    public void log(String text) {
        if (text == null) return;
        if (logger != null) logger.accept(text);
        else if (runnable != null) runnable.addLog(text);
    }

    // 读全局变量：按 id 或名字找，返回字符串形式；找不到返回 null
    public String getVariable(String key) {
        Variable variable = findVariable(key);
        if (variable == null) return null;
        return String.valueOf(variable.getValue());
    }

    // 写全局变量：按 id 或名字找，值按变量类型转换；找不到返回 false
    public boolean setVariable(String key, String value) {
        if (readOnly) {
            log("试运行只读：不允许写变量");
            return false;
        }
        Variable variable = findVariable(key);
        if (variable == null || value == null) return false;
        PinObject pinValue = variable.getValue();
        if (!pinValue.cast(value)) return false;
        variable.save();
        return true;
    }

    private Variable findVariable(String key) {
        if (key == null || key.isEmpty()) return null;
        VariableSaver saver = VariableSaver.getInstance();
        Variable variable = saver.getVar(key);
        if (variable != null) return variable;
        for (Variable candidate : saver.getVars()) {
            if (key.equals(candidate.getTitle())) return candidate;
        }
        return null;
    }

    // 执行任务：按 id 或标题找手动执行入口，主线程启动；返回是否已启动
    public boolean runTask(String key) {
        if (readOnly) {
            log("试运行只读：不允许执行任务");
            return false;
        }
        Task task = findManualTask(key);
        if (task == null) return false;
        ManualStartAction startAction = null;
        for (top.bogey.touch_tool.bean.action.Action action : task.getActions(ManualStartAction.class)) {
            ManualStartAction candidate = (ManualStartAction) action;
            if (candidate.isEnable()) {
                startAction = candidate;
                break;
            }
            if (startAction == null) startAction = candidate;
        }
        if (startAction == null) return false;

        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null || !service.isEnabled()) return false;

        AtomicBoolean started = new AtomicBoolean(false);
        CountDownLatch latch = new CountDownLatch(1);
        Task finalTask = task;
        ManualStartAction finalStartAction = startAction;
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                started.set(service.runTask(finalTask, finalStartAction, (top.bogey.touch_tool.service.ITaskListener) null) != null);
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return started.get();
    }

    private Task findManualTask(String key) {
        if (key == null || key.isEmpty()) return null;
        TaskSaver saver = TaskSaver.getInstance();
        Task task = saver.getTask(key);
        if (task != null) return task;
        for (Task candidate : saver.getTasks()) {
            if (key.equals(candidate.getTitle())) return candidate;
        }
        return null;
    }

    // HTTP GET：返回响应体文本；失败返回 null 并把错误写日志
    public String httpGet(String url) {
        return http("GET", url, null);
    }

    // HTTP POST：请求体按 application/json 发出，返回响应体文本
    public String httpPost(String url, String body) {
        return http("POST", url, body);
    }

    private String http(String method, String url, String body) {
        checkStop();
        if (readOnly && "POST".equals(method)) {
            log("试运行只读：不允许 POST");
            return null;
        }
        if (url == null || url.isEmpty()) {
            log("脚本 HTTP 失败：地址为空");
            return null;
        }
        // 网络超时不能超过卡片剩余时间，否则脚本会等满宿主默认的 30 秒
        int timeoutSec = 30;
        if (deadline > 0) {
            long remainMs = deadline - System.currentTimeMillis();
            if (remainMs <= 0) {
                log("脚本 HTTP 失败：执行已超时");
                return null;
            }
            timeoutSec = (int) Math.max(1, Math.min(30, remainMs / 1000));
        }
        HttpUtil.HttpResponse response = HttpUtil.request(method, url, body, null, timeoutSec, false, true, null);
        checkStop();
        if (response == null || response.error != null) {
            log("脚本 HTTP 失败：" + (response == null ? "无响应" : response.error));
            return null;
        }
        return response.body;
    }

    // 只读节点查询：按文本正则找节点，返回 [{text,desc,id,clazz}] 的 JSON 文本（最多 limit 条）
    public String queryNodesByText(String pattern, int limit) {
        return queryNodes(NodeFilters.text(pattern), limit);
    }

    // 只读节点查询：按 ID 正则找节点
    public String queryNodesById(String pattern, int limit) {
        return queryNodes(NodeFilters.id(pattern), limit);
    }

    private String queryNodes(NodeFilter filter, int limit) {
        checkStop();
        if (filter == null) return "[]";
        int max = Math.max(Math.min(limit, 50), 1);
        java.util.List<NodeInfo> found = NodeSearchUtil.searchWindows(filter, false, 0, max);
        if (found == null || found.isEmpty()) return "[]";

        StringBuilder builder = new StringBuilder("[");
        for (int i = 0; i < found.size(); i++) {
            if (i > 0) builder.append(',');
            NodeInfo node = found.get(i);
            Map<String, String> fields = new HashMap<>();
            fields.put("text", node.text == null ? "" : node.text);
            fields.put("desc", node.desc == null ? "" : node.desc);
            fields.put("id", node.id == null ? "" : node.id);
            fields.put("clazz", node.clazz == null ? "" : node.clazz);
            builder.append(new com.google.gson.Gson().toJson(fields));
        }
        return builder.append(']').toString();
    }
}
