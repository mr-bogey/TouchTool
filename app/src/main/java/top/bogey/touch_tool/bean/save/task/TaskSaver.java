package top.bogey.touch_tool.bean.save.task;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import com.tencent.mmkv.MMKV;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Timer;
import java.util.TimerTask;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.other.Usage;
import top.bogey.touch_tool.bean.save.TagSaver;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.ui.InstantActivity;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.callback.ResultCallback;

public class TaskSaver {
    private static TaskSaver instance;

    public static TaskSaver getInstance() {
        synchronized (TaskSaver.class) {
            if (instance == null) {
                instance = new TaskSaver();
            }
        }
        return instance;
    }

    private static final String EMPTY_TAG = MainApplication.getInstance().getString(R.string.tag_empty);

    public static boolean matchTag(String tag, List<String> tags) {
        boolean emptyTags = tags == null || tags.isEmpty();
        if (Objects.equals(tag, EMPTY_TAG) && emptyTags) {
            return true;
        }
        if (emptyTags) return false;
        return tags.contains(tag);
    }

    // 定时回收线程会遍历，任务线程会增删，必须用并发容器，否则会 ConcurrentModificationException
    private final Map<String, TaskSave> saves = new java.util.concurrent.ConcurrentHashMap<>();
    private final MMKV mmkv = MMKV.mmkvWithID("TASK_DB", MMKV.SINGLE_PROCESS_MODE);
    private final Set<TaskSaveListener> listeners = new HashSet<>();
    // 保存写盘线程：序列化 + 差分 + MMKV 写都在这里串行做，UI 线程只换内存对象
    private final ExecutorService saveExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "task-save");
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    // 列表只解析已挂载的卡片，限制并发并给蓝图入口保留原来的读取通道。
    private final ExecutorService listReadExecutor = Executors.newFixedThreadPool(2, runnable ->
            new Thread(runnable, "task-list-read"));
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    // 每个任务一个保存代数：连续保存只让最后一代通知列表与重建触发器
    private final Map<String, AtomicLong> saveGenerations = new java.util.concurrent.ConcurrentHashMap<>();

    private TaskSaver() {
        recycle();
        load();
        migrateSummaries();
    }

    private void load() {
        String[] keys = mmkv.allKeys();
        if (keys == null) return;

        for (String key : keys) {
            TaskSave taskSave = new TaskSave(mmkv, key);
            saves.put(key, taskSave);
        }
    }

    // 老数据补摘要：后台解析存档 JSON 树（不构造任务对象），补完刷一次列表
    private void migrateSummaries() {
        List<String> ids = new ArrayList<>(saves.keySet());
        TaskSummarySaver.getInstance().migrateAsync(ids, () -> {
            for (TaskSaveListener listener : listeners) {
                if (listener != null) listener.onMigrated();
            }
        });
    }

    // 有界 LRU 上限（8~12 取 10）：已解析且未 pin 的任务缓存超过上限时按访问时间淘汰
    private static final int MAX_RETAINED = 10;

    private void recycle() {
        Timer timer = new Timer();
        timer.schedule(new TimerTask() {
            @Override
            public void run() {
                saves.forEach((key, save) -> save.recycle());   // 先按时间回收（尊重 pin）

                // 再按访问时间淘汰未 pin 的已解析缓存，控制内存上限
                List<TaskSave> loaded = new ArrayList<>();
                for (TaskSave save : saves.values()) {
                    if (save.isLoaded() && !save.isPinned()) loaded.add(save);
                }
                if (loaded.size() > MAX_RETAINED) {
                    loaded.sort(Comparator.comparingLong(TaskSave::getLastAccessTime));
                    int evict = loaded.size() - MAX_RETAINED;
                    for (int i = 0; i < evict; i++) {
                        loaded.get(i).recycleForce();
                    }
                }
            }
        }, 0, 5 * 60 * 1000);
    }

    /** 蓝图会话存活期间 pin 住任务，禁止回收 */
    public void pin(String taskId) {
        TaskSave taskSave = saves.get(taskId);
        if (taskSave != null) taskSave.pin();
    }

    public void unpin(String taskId) {
        TaskSave taskSave = saves.get(taskId);
        if (taskSave != null) taskSave.unpin();
    }

    /** 后台解析任务，主线程回调 */
    public void loadAsync(String taskId, ResultCallback<Task> callback) {
        TaskSave taskSave = saves.get(taskId);
        if (taskSave == null) {
            callback.onResult(null);
            return;
        }
        taskSave.getTaskAsync(callback);
    }

    // 绑定列表时只查内存，冷任务交给后台补齐。
    public Task getCachedTask(String taskId) {
        TaskSave save = saves.get(taskId);
        return save == null ? null : save.getCachedTask();
    }

    // 始终异步回主线程，避免 RecyclerView 正在布局时收到更新。
    public java.util.concurrent.Future<?> loadListDetails(String taskId, ResultCallback<Task> callback) {
        TaskSave save = saves.get(taskId);
        if (save == null) {
            mainHandler.post(() -> callback.onResult(null));
            return null;
        }
        return listReadExecutor.submit(() -> {
            Task task = saves.get(taskId) == save ? save.getTask() : null;
            mainHandler.post(() -> callback.onResult(saves.get(taskId) == save ? task : null));
        });
    }

    public List<Task> getTasks() {
        List<Task> tasks = new ArrayList<>();
        saves.forEach((k, v) -> tasks.add(v.getTask()));
        return tasks;
    }

    /** 全部任务 id（不解析任务内容） */
    public List<String> getTaskIds() {
        return new ArrayList<>(saves.keySet());
    }

    /** 读某个任务的存档 JSON（摘要迁移/诊断用） */
    public String readTaskJson(String taskId) {
        TaskSave save = saves.get(taskId);
        return save == null ? null : save.readJson();
    }

    /**
     * 按标签取任务 id，顺序与列表页一致（中文标题排序 + 自定义拖动顺序）；只读摘要，不解析任务。
     * 列表页先用它出骨架，再逐条解析补内容。
     */
    public List<String> getTaskIds(String tag) {
        TaskSummarySaver summaries = TaskSummarySaver.getInstance();
        List<String> ids = new ArrayList<>();
        Map<String, String> titles = new HashMap<>();
        saves.forEach((id, save) -> {
            TaskSummary summary = summaries.getOrRead(id, () -> readTaskJson(id));
            if (summary != null) {
                if (!matchTag(tag, summary.getTags())) return;
                ids.add(id);
                titles.put(id, Objects.toString(summary.getTitle(), ""));
                return;
            }
            // 摘要还没补上：退回解析（老数据首启时的少量任务）
            Task task = save.getTask();
            if (task != null && matchTag(tag, task.getTags())) {
                ids.add(id);
                titles.put(id, Objects.toString(task.getTitle(), ""));
            }
        });
        java.text.Collator collator = java.text.Collator.getInstance(java.util.Locale.CHINA);
        ids.sort((left, right) -> collator.compare(titles.getOrDefault(left, ""), titles.getOrDefault(right, "")));
        List<String> order = TagSaver.getInstance().getTaskOrder(tag);
        if (order != null && !order.isEmpty()) {
            List<String> ordered = new ArrayList<>();
            for (String id : order) {
                if (ids.remove(id)) ordered.add(id);
            }
            ordered.addAll(ids);
            return ordered;
        }
        return ids;
    }

    public List<Task> getTasks(String tag) {
        List<Task> tasks = new ArrayList<>();
        saves.forEach((k, v) -> {
            Task task = v.getTask();
            if (matchTag(tag, task.getTags())) {
                tasks.add(task);
            }
        });
        return tasks;
    }

    /**
     * 按动作类型取任务：先查摘要里的根动作类型集合，摘要说不含该类动作就不解析这个任务。
     * 触发器重排（闹钟/广播/传感器/Logcat…）都走这里，避免为无关任务做整任务反序列化。
     */
    public List<Task> getTasks(Class<? extends Action> actionClass) {
        List<Task> tasks = new ArrayList<>();
        TaskSummarySaver summaries = TaskSummarySaver.getInstance();
        saves.forEach((k, v) -> {
            TaskSummary summary = summaries.get(k);
            if (summary != null && !summary.hasActionClass(actionClass)) return;   // 摘要判定不含，跳过解析
            Task task = v.getTask();
            if (task == null) return;
            List<Action> actions = task.getActions(actionClass);
            if (actions != null && !actions.isEmpty()) {
                tasks.add(task);
            }
        });
        return tasks;
    }

    public List<Task> getOrderTasks() {
        LinkedHashSet<Task> tasks = new LinkedHashSet<>();
        TagSaver tagSaver = TagSaver.getInstance();
        List<String> tags = new ArrayList<>(tagSaver.getTags());
        tags.add(EMPTY_TAG);
        for (String tag : tags) {
            List<Task> taskList = getTasks(tag);
            AppUtil.chineseSort(taskList, Task::getTitle);
            Map<String, Task> tagTasks = new LinkedHashMap<>();
            for (Task task : taskList) {
                tagTasks.put(task.getId(), task);
            }

            List<String> taskOrder = tagSaver.getTaskOrder(tag);
            if (taskOrder == null || taskOrder.isEmpty()) {
                tasks.addAll(tagTasks.values());
            } else {
                for (String taskId : taskOrder) {
                    Task task = tagTasks.remove(taskId);
                    if (task != null) {
                        tasks.add(task);
                    }
                }
                tasks.addAll(tagTasks.values());
            }
        }
        return new ArrayList<>(tasks);
    }

    public List<Task> getOrderTasks(Class<? extends Action> actionClass) {
        LinkedHashSet<Task> tasks = new LinkedHashSet<>();
        TagSaver tagSaver = TagSaver.getInstance();
        TaskSummarySaver summaries = TaskSummarySaver.getInstance();
        List<String> tags = new ArrayList<>(tagSaver.getTags());
        tags.add(EMPTY_TAG);
        for (String tag : tags) {
            // 先按摘要筛出「该标签下且含该类动作」的任务 id（不解析），再排序与解析
            final String currentTag = tag;
            List<String> ids = new ArrayList<>();
            final List<String> matchedIds = ids;            // lambda 里只用这个引用，外层 ids 之后可能被重排替换
            Map<String, String> titles = new HashMap<>();
            saves.forEach((id, save) -> {
                TaskSummary summary = summaries.get(id);
                if (summary != null) {
                    if (!matchTag(currentTag, summary.getTags())) return;
                    if (!summary.hasActionClass(actionClass)) return;
                    matchedIds.add(id);
                    titles.put(id, summary.getTitle());
                    return;
                }
                // 摘要还没补上的老数据：退回解析
                Task task = save.getTask();
                if (task == null) return;
                if (!matchTag(currentTag, task.getTags())) return;
                List<Action> actions = task.getActions(actionClass);
                if (actions == null || actions.isEmpty()) return;
                matchedIds.add(id);
                titles.put(id, task.getTitle());
            });
            java.text.Collator collator = java.text.Collator.getInstance(java.util.Locale.CHINA);
            ids.sort((left, right) -> collator.compare(titles.getOrDefault(left, ""), titles.getOrDefault(right, "")));

            List<String> taskOrder = tagSaver.getTaskOrder(tag);
            if (taskOrder != null && !taskOrder.isEmpty()) {
                List<String> ordered = new ArrayList<>();
                for (String taskId : taskOrder) {
                    if (ids.remove(taskId)) ordered.add(taskId);
                }
                ordered.addAll(ids);
                ids = ordered;
            }

            for (String taskId : ids) {
                Task task = getTask(taskId);
                if (task == null) continue;
                List<Action> actions = task.getActions(actionClass);
                if (actions != null && !actions.isEmpty()) tasks.add(task);
            }
        }
        return new ArrayList<>(tasks);
    }

    public List<Task> searchTasks(String searchText) {
        List<Task> tasks = new ArrayList<>();

        Uri uri = Uri.parse(searchText);
        if ("tt".equals(uri.getScheme()) && "do_action".equals(uri.getHost())) {
            String taskId = uri.getQueryParameter(InstantActivity.TASK_ID);
            if (taskId != null) {
                tasks.add(getTask(taskId));
                return tasks;
            }
        }

        try {
            UUID.fromString(searchText);
            tasks.add(getTask(searchText));
            return tasks;
        } catch (Exception ignored) {
        }

        // 先用摘要的 title-description 过滤，再只解析命中的任务
        TaskSummarySaver summaries = TaskSummarySaver.getInstance();
        for (Map.Entry<String, TaskSave> entry : saves.entrySet()) {
            String id = entry.getKey();
            TaskSummary summary = summaries.get(id);
            if (summary != null) {
                if (!AppUtil.isStringContainsWithPinyin(summary.getSearchText(), searchText)) continue;
            }
            Task task = entry.getValue().getTask();
            if (task == null) continue;
            // 摘要命中后仍以任务全文兜底（摘要缺失/未覆盖的内容按原逻辑判断）
            if (summary != null || AppUtil.isStringContainsWithPinyin(task.getFullDescription(), searchText)) {
                tasks.add(task);
            }
        }
        return tasks;
    }

    /** 搜索命中的任务 id（先摘要后解析，列表增量加载用） */
    public List<String> searchTaskIds(String searchText) {
        Uri uri = Uri.parse(searchText);
        if ("tt".equals(uri.getScheme()) && "do_action".equals(uri.getHost())) {
            String taskId = uri.getQueryParameter(InstantActivity.TASK_ID);
            return taskId == null ? List.of() : List.of(taskId);
        }
        try {
            UUID.fromString(searchText);
            return List.of(searchText);
        } catch (Exception ignored) {
        }

        TaskSummarySaver summaries = TaskSummarySaver.getInstance();
        List<String> ids = new ArrayList<>();
        saves.forEach((id, save) -> {
            TaskSummary summary = summaries.getOrRead(id, () -> readTaskJson(id));
            if (summary != null) {
                if (AppUtil.isStringContainsWithPinyin(summary.getSearchText(), searchText)) ids.add(id);
                return;
            }
            Task task = save.getTask();
            if (task != null && AppUtil.isStringContainsWithPinyin(task.getFullDescription(), searchText)) {
                ids.add(id);
            }
        });
        return ids;
    }

    public List<String> getTaskTags() {
        Set<String> tags = new HashSet<>();
        boolean emptyTag = false;
        TaskSummarySaver summaries = TaskSummarySaver.getInstance();
        for (Map.Entry<String, TaskSave> entry : saves.entrySet()) {
            String id = entry.getKey();
            TaskSummary summary = summaries.getOrRead(id, () -> readTaskJson(id));
            if (summary != null) {
                List<String> summaryTags = summary.getTags();
                if (!summaryTags.isEmpty()) tags.addAll(summaryTags);
                else emptyTag = true;
                continue;
            }
            // 摘要缺失的老数据：退回解析
            Task task = entry.getValue().getTask();
            if (task == null) continue;
            if (task.getTags() != null && !task.getTags().isEmpty()) {
                tags.addAll(task.getTags());
            } else {
                emptyTag = true;
            }
        }
        List<String> list = new ArrayList<>();
        for (String tag : TagSaver.getInstance().getTags()) {
            if (tags.contains(tag)) {
                list.add(tag);
                tags.remove(tag);
            }
        }
        list.addAll(tags);
        if (emptyTag || saves.isEmpty()) list.add(EMPTY_TAG);
        return list;
    }

    public Task getTask(String taskId) {
        if (taskId == null || taskId.isEmpty()) return null;
        TaskSave taskSave = saves.get(taskId);
        if (taskSave == null) return null;
        return taskSave.getTask();
    }

    public Task downFindTask(Task context, String taskId) {
        if (context == null) return getTask(taskId);
        Task task = context.downFindTask(taskId);
        if (task == null) task = getTask(taskId);
        return task;
    }

    public Task upFindTask(Task context, String taskId) {
        if (context == null) return getTask(taskId);
        Task task = context.upFindTask(taskId);
        if (task == null) task = getTask(taskId);
        return task;
    }

    public Task getOriginTask(String taskId) {
        TaskSave taskSave = saves.get(taskId);
        if (taskSave == null) return null;
        return taskSave.getOriginTask();
    }

    public void saveTask(Task task) {
        if (task == null) return;
        String id = task.getId();
        TaskSave taskSave = saves.get(id);
        boolean created = false;
        if (taskSave == null) {
            TaskSave addSave = new TaskSave(mmkv, id);      // 只登记 key，不解析、不写盘
            TaskSave exists = saves.putIfAbsent(id, addSave);
            if (exists == null) {
                taskSave = addSave;
                created = true;
            } else {
                taskSave = exists;
            }
        }
        // 内存先换成最新对象：列表/运行/条件读取立刻看到新内容，序列化与写盘去后台线程
        taskSave.setTaskInMemory(task);
        final TaskSave save = taskSave;
        final boolean isNew = created;
        final java.util.concurrent.atomic.AtomicLong generation =
                saveGenerations.computeIfAbsent(id, key -> new java.util.concurrent.atomic.AtomicLong());
        final long gen = generation.incrementAndGet();
        saveExecutor.execute(() -> {
            long start = System.nanoTime();
            boolean changed;
            try {
                // 任务已被删除/替换：这次写盘作废（避免删除后又被写回来）
                if (saves.get(id) != save) return;
                changed = save.writeIfChanged(task);
            } catch (Exception e) {
                // 后台序列化撞上 UI 线程改任务（并发修改）时丢弃这一次，下一次保存会带上最新内容
                AppLog.e(e);
                return;
            }
            if (changed) {
                TaskSummarySaver.getInstance().save(save, task);
                long ms = (System.nanoTime() - start) / 1_000_000;
                if (ms >= 50) AppLog.d("TaskSave", "serialize " + task.getTitle() + ": " + ms + " ms");
            }
            // 只有最新一代负责通知：连续编辑时列表只刷一次，触发器也只重建一次
            if (generation.get() != gen) return;
            final boolean triggers = save.isTriggerChanged();
            mainHandler.post(() -> {
                if (saves.get(id) != save) return;
                if (isNew) {
                    listeners.stream().filter(Objects::nonNull).forEach(v -> v.onCreate(task));
                } else if (changed) {
                    listeners.stream().filter(Objects::nonNull).forEach(v -> v.onUpdate(task));
                } else {
                    return;
                }
                // 卡片移动/普通改值不改触发器：跳过重建，避免为拿 origin 把整任务再解析一遍
                if (triggers) refreshTriggers(task);
            });
        });
    }

    // 触发器重排与倒立息屏归属检查：统一在保存完成后的主线程回调里做
    private void refreshTriggers(Task task) {
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service != null) {
            service.replaceAlarm(task);
            service.replaceBroadcast(task);
            service.replaceUdp(task);
            service.replaceHttp(task);
            service.replaceCountdown(task);
            service.replaceSunriseSunset(task);
            service.replaceCron(task);
            service.replaceMonitor(task);
            service.replaceLogcat(task);
        }
    }

    /** 等待在途保存写完（生命周期兜底；不要在 UI 线程长时间阻塞） */
    public boolean flush(long timeoutMs) {
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        saveExecutor.execute(latch::countDown);
        try {
            return latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public void removeTask(String id) {
        TaskSave taskSave = saves.get(id);
        if (taskSave == null) return;
        Task task = taskSave.getTask();
        // 先终止旧实例的写入，再释放按 ID 占用的槽位；页面通知不在锁内执行。
        synchronized (taskSave) {
            if (saves.get(id) != taskSave) return;
            taskSave.remove();
            saveGenerations.remove(id);
            TaskSummarySaver.getInstance().remove(id);
            saves.remove(id, taskSave);
        }
        top.bogey.touch_tool.runtime.engine.EngineOptions.invalidate(id);
        if (task != null) {
            task.setEnable(false);
            listeners.stream().filter(Objects::nonNull).forEach(v -> v.onRemove(task));
        }
        if (task == null) {
            LogSaver.getInstance().clearLog(id);
            return;
        }

        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service != null) {
            service.replaceAlarm(task);
            service.replaceBroadcast(task);
            service.replaceUdp(task);
            service.replaceHttp(task);
            service.replaceCountdown(task);
            service.replaceSunriseSunset(task);
            service.replaceCron(task);
            service.replaceMonitor(task);
            service.replaceLogcat(task);
        }

        LogSaver.getInstance().clearLog(id);
    }

    public List<Usage> getTaskUses(String id) {
        return getTaskUses(Set.of(id));
    }

    // 后台预检一次收集全部引用，待删除项预热供确认使用，其余冷任务不进入常驻缓存。
    public List<Usage> getTaskUses(Set<String> ids) {
        List<Usage> usages = new ArrayList<>();
        for (Map.Entry<String, TaskSave> entry : saves.entrySet()) {
            if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            TaskSave save = entry.getValue();
            Task task = ids.contains(entry.getKey()) ? save.getTask() : save.getCachedTask();
            if (task == null) {
                // 摘要不含子任务。完整存档连动作类型都没出现时才跳过解析。
                String json = save.readJson();
                if (json == null || !json.contains(ActionType.EXECUTE_TASK.name())) continue;
                task = GsonUtil.getAsObject(json, Task.class, null);
            }
            if (task != null) usages.addAll(task.getTaskUses(ids));
        }
        return usages;
    }

    // 复用尚未落盘的修改。冷任务只在当前迭代持有，避免整批源任务同时驻留。
    private Task readForBatch(TaskSave save) {
        if (save == null) return null;
        Task cached = save.getCachedTask();
        return cached != null ? cached : GsonUtil.getAsObject(save.readJson(), Task.class, null);
    }

    // 在保存队列逐个复制。上一份发布后才排下一份，普通保存仍可穿插执行。
    public void copyTasks(Set<String> ids, ResultCallback<Integer> done) {
        copyNext(new ArrayDeque<>(ids), 0, done);
    }

    // 单项失败继续处理其余项，完成后报告实际写入数。
    private void copyNext(ArrayDeque<String> pending, int copied, ResultCallback<Integer> done) {
        String sourceId = pending.poll();
        if (sourceId == null) {
            done.onResult(copied);
            return;
        }
        saveExecutor.execute(() -> {
            try {
                Task source = readForBatch(saves.get(sourceId));
                if (source != null) {
                    Task copy = source.newCopy();
                    copy.setTitle(MainApplication.getInstance().getString(R.string.copy_title, source.getTitle()));
                    TaskSave save = new TaskSave(mmkv, copy);
                    if (!mmkv.containsKey(copy.getId())) {
                        mainHandler.post(() -> copyNext(pending, copied, done));
                        return;
                    }
                    TaskSummarySaver.getInstance().save(save, copy);
                    mainHandler.post(() -> {
                        String id = copy.getId();
                        // 新副本已有摘要和存档，只有注册触发器时需要现成的原始快照。
                        saves.put(id, save.isTriggerChanged() ? save : new TaskSave(mmkv, id));
                        for (TaskSaveListener listener : listeners) {
                            if (listener != null) listener.onCreate(copy);
                        }
                        if (save.isTriggerChanged()) refreshTriggers(copy);
                        copyNext(pending, copied + 1, done);
                    });
                    return;
                }
            } catch (Exception e) {
                AppLog.e(e);
            }
            mainHandler.post(() -> copyNext(pending, copied, done));
        });
    }

    public void removeTasksTag(String tag) {
        saves.forEach((k, v) -> {
            Task task = v.getTask();
            task.removeInnerTag(tag);
            task.save();
        });
    }

    public void renameTasksTag(String oldTag, String newTag) {
        saves.forEach((k, v) -> {
            Task task = v.getTask();
            if (task.renameInnerTag(oldTag, newTag)) task.save();
        });
    }

    public void addListener(TaskSaveListener listener) {
        listeners.add(listener);
    }

    public void removeListener(TaskSaveListener listener) {
        listeners.remove(listener);
    }
}
