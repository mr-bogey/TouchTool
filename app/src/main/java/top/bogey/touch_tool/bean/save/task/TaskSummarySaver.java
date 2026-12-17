package top.bogey.touch_tool.bean.save.task;

import com.tencent.mmkv.MMKV;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.ThreadUtil;

/**
 * 任务摘要存储：单独一个 MMKV（TASK_SUMMARY_DB），随保存路径写入；老数据在后台补摘要。
 * 读不到摘要时返回 null，调用方退回「解析整任务」，不会因为摘要缺失而丢功能。
 */
public class TaskSummarySaver {
    private static TaskSummarySaver instance;

    public static TaskSummarySaver getInstance() {
        synchronized (TaskSummarySaver.class) {
            if (instance == null) instance = new TaskSummarySaver();
        }
        return instance;
    }

    private final MMKV mmkv = MMKV.mmkvWithID("TASK_SUMMARY_DB", MMKV.SINGLE_PROCESS_MODE);
    private final Map<String, TaskSummary> cache = new ConcurrentHashMap<>();
    private final AtomicBoolean migrating = new AtomicBoolean(false);

    // 摘要结构版本：字段解释变化时加一，旧摘要整体清空后由迁移重新生成
    private static final String VERSION_KEY = "__schema";
    private static final int VERSION = 2;

    private TaskSummarySaver() {
        try {
            if (mmkv.decodeInt(VERSION_KEY, 0) != VERSION) {
                mmkv.clearAll();
                mmkv.encode(VERSION_KEY, VERSION);
            }
        } catch (Exception e) {
            AppLog.e(e);
        }
    }

    // 内存优先；未命中读 MMKV。返回 null 表示该任务还没有摘要（老数据/刚导入）
    public TaskSummary get(String taskId) {
        if (taskId == null) return null;
        return cache.computeIfAbsent(taskId, this::readStoredSummary);
    }

    // 标签页和迁移共用同一次旧存档读取，按任务 id 协调缓存与落盘。
    TaskSummary getOrRead(String taskId, Supplier<String> source) {
        return cache.computeIfAbsent(taskId, id -> {
            TaskSummary summary = readStoredSummary(id);
            if (summary != null) return summary;
            summary = TaskSummary.fromJson(source.get());
            if (summary != null && id.equals(summary.getId())) {
                mmkv.encode(id, GsonUtil.toJson(summary));
                return summary;
            }
            return null;
        });
    }

    private TaskSummary readStoredSummary(String taskId) {
        try {
            String json = mmkv.decodeString(taskId);
            return json == null ? null : GsonUtil.getAsObject(json, TaskSummary.class, null);
        } catch (Exception e) {
            AppLog.e(e);
            return null;
        }
    }

    // 保存路径调用：内存任务对象已在后台线程串行化完，这里再生成摘要
    public void save(TaskSave save, Task task) {
        if (task == null) return;
        try {
            TaskSummary summary = TaskSummary.from(task);
            put(save, summary);
        } catch (Exception e) {
            AppLog.e(e);
        }
    }

    private void put(TaskSave save, TaskSummary summary) {
        if (summary == null || summary.getId() == null) return;
        cache.compute(summary.getId(), (id, old) -> {
            // 删除可能发生在生成摘要期间。保留同 ID 新存档已经提交的摘要。
            if (save.isRemoved()) return old;
            mmkv.encode(id, GsonUtil.toJson(summary));
            return summary;
        });
    }

    public void remove(String taskId) {
        if (taskId == null) return;
        cache.compute(taskId, (id, old) -> {
            mmkv.remove(id);
            return null;
        });
    }

    /**
     * 老数据补摘要：后台逐条读存档 JSON 解析（只解析 JSON 树，不构造 Task/Action），
     * 补完后通知监听器。列表可以同时按需补齐正在读取的摘要。
     */
    public void migrateAsync(List<String> taskIds, Runnable onDone) {
        if (taskIds == null || taskIds.isEmpty()) return;
        if (!migrating.compareAndSet(false, true)) return;
        ThreadUtil.execute(() -> {
            List<String> migrated = new ArrayList<>();
            try {
                for (String taskId : taskIds) {
                    if (get(taskId) != null) continue;
                    TaskSummary summary = getOrRead(taskId, () -> TaskSaver.getInstance().readTaskJson(taskId));
                    if (summary == null) continue;
                    migrated.add(taskId);
                }
            } finally {
                migrating.set(false);
            }
            if (migrated.isEmpty()) return;
            AppLog.d("TaskSummary", "migrate " + migrated.size() + " tasks");
            if (onDone != null) AppUtilRunOnUi(onDone);
        });
    }

    private static void AppUtilRunOnUi(Runnable runnable) {
        top.bogey.touch_tool.utils.AppUtil.runOnUiThread(runnable);
    }
}
