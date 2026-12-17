package top.bogey.touch_tool.bean.save.task;

import android.os.Handler;
import android.os.Looper;
import android.os.Trace;

import com.google.gson.JsonElement;
import com.tencent.mmkv.MMKV;

import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.callback.ResultCallback;

public class TaskSave {
    private final MMKV mmkv;
    private final String key;
    private final Object readLock = new Object();

    private volatile Task task;
    private volatile long time = System.currentTimeMillis();
    // 上次落盘的 JSON：保存时先比对，相同则跳过写盘（对齐 APK wm1.e 的差分保存）
    private volatile String savedJson;
    // 上次落盘的触发器签名：保存后只有签名变了才需要重建触发器（否则每条卡操作都会触发整任务解析）
    private volatile String triggerSignature;
    private volatile boolean triggerChanged = false;
    // origin 解析缓存：触发器重建会对同一任务连续取多次 origin，JSON 没变就复用上一次的解析结果
    private record Origin(String json, Task task) {}
    private volatile Origin origin;
    // 蓝图会话存活期间 pin 住，禁止回收（避免编辑中回收后 parse 出新实例互相覆盖）
    private volatile boolean pinned = false;
    private volatile boolean removed;

    public TaskSave(MMKV mmkv, String key) {
        this.mmkv = mmkv;
        this.key = key;
    }

    public TaskSave(MMKV mmkv, Task task) {
        this.mmkv = mmkv;
        this.key = task.getId();
        setTask(task);
    }

    public Task getTask() {
        if (removed) return null;
        Task cached = getCachedTask();
        if (cached != null) return cached;
        synchronized (readLock) {
            cached = getCachedTask();
            return cached == null ? readTask() : cached;
        }
    }

    // 列表和蓝图同时读同一存档时共用解析结果，提交期间到达的新任务对象优先。
    private Task readTask() {
        long start = System.nanoTime();
        Trace.beginSection("task.read");
        try {
            String json = mmkv.decodeString(key);
            JsonElement tree = GsonUtil.gson.fromJson(json, JsonElement.class);
            String signature = triggerSignature == null
                    ? (json == null || json.isEmpty() ? "" : TaskSummary.triggerSignatureFromTree(tree)) : null;
            Task parsed = GsonUtil.gson.fromJson(tree, Task.class);
            synchronized (this) {
                if (removed) return null;
                if (task == null) {
                    savedJson = json;
                    if (triggerSignature == null) triggerSignature = signature;
                    task = parsed;
                }
            }
        } catch (Exception e) {
            AppLog.e(e);
        } finally {
            Trace.endSection();
        }
        long ms = (System.nanoTime() - start) / 1_000_000;
        if (ms >= 50) AppLog.d("TaskParse", "parse " + key + ": " + ms + " ms");
        return getCachedTask();
    }

    Task getCachedTask() {
        Task cached = task;
        if (cached != null) time = System.currentTimeMillis();
        return cached;
    }

    // 后台解析：MMKV.decodeString + Gson 放线程池，回调切主线程
    public void getTaskAsync(ResultCallback<Task> callback) {
        Task cached = getCachedTask();
        if (cached != null) {
            callback.onResult(cached);
            return;
        }
        ThreadUtil.execute(() -> {
            Task result = getTask();
            new Handler(Looper.getMainLooper()).post(() -> callback.onResult(result));
        });
    }

    public void pin() {
        pinned = true;
    }

    public void unpin() {
        pinned = false;
    }

    public boolean isPinned() {
        return pinned;
    }

    public boolean isLoaded() {
        return task != null;
    }

    public long getLastAccessTime() {
        return time;
    }

    // 同一存档的多类触发器共用一个快照。保存线程已经持有落盘文本，主线程无需重复解码 MMKV。
    public Task getOriginTask() {
        if (removed) return null;
        try {
            String json = savedJson;
            if (json == null) json = mmkv.decodeString(key);
            if (json == null) return null;
            Origin cached = origin;
            if (cached != null && json.equals(cached.json())) return cached.task();
            Task parsed = GsonUtil.getAsObject(json, Task.class, null);
            if (parsed != null) origin = new Origin(json, parsed);
            return parsed;
        } catch (Exception e) {
            AppLog.e(e);
        }
        return null;
    }

    /**
     * 写入任务：先序列化并与上次落盘 JSON 比对，相同则跳过写盘。
     * 对齐 APK wm1.e —— 返回 true 表示内容确有变化，调用方据此决定是否通知与重建触发器。
     */
    public boolean setTask(Task task) {
        if (task == null) return false;
        setTaskInMemory(task);
        return writeIfChanged(task);
    }

    // 异步保存路径：只把内存任务换成最新对象（列表/运行立刻读到新内容），序列化与写盘在后台线程做
    public synchronized void setTaskInMemory(Task task) {
        if (removed) return;
        this.task = task;
        this.time = System.currentTimeMillis();
    }

    /**
     * 序列化 + 差分比较 + 写盘，供后台保存线程调用。
     * 返回 true 表示内容确有变化（相同则不写盘）。
     * 同时算出「触发器签名是否变化」，没变就不用为主线程重建触发器去解析整任务。
     */
    public boolean writeIfChanged(Task target) {
        if (target == null || removed) return false;
        String json = GsonUtil.toJson(target);
        String saved = savedJson;
        if (saved == null) saved = mmkv.decodeString(key);
        boolean same = json.equals(saved);
        String newSignature = same ? null : TaskSummary.triggerSignature(json);
        // 重活留在锁外。删除与最后一次写入互斥，旧实例不能复活或覆盖同 ID 的新任务。
        synchronized (this) {
            if (removed) return false;
            if (same) {
                savedJson = saved;
                triggerChanged = false;
                return false;
            }
            // 首次写入且没有开始动作时无需重建触发器。
            triggerChanged = !(saved == null && "".equals(newSignature))
                    && (triggerSignature == null || !java.util.Objects.equals(triggerSignature, newSignature));
            triggerSignature = newSignature;
            mmkv.encode(key, json);
            savedJson = json;
            origin = null;
        }
        // 触发器有变化时，主线程马上要拿 origin 做差量重建：在保存线程先解析好放进缓存，
        // 否则主线程会被整任务反序列化打断（上千张卡的任务能卡好几秒）
        if (triggerChanged) {
            try {
                getOriginTask();
            } catch (Exception e) {
                AppLog.e(e);
            }
        }
        return true;
    }

    // 上次写盘是否改动了触发器（开始动作集合/参数）；调用方据此决定是否重建闹钟/广播等
    public boolean isTriggerChanged() {
        return triggerChanged;
    }

    // 上次落盘的内容（后台写完后供摘要/调试读取）
    public String getSavedJson() {
        return savedJson;
    }

    // 直接读存档 JSON（摘要迁移用；不解析任务对象）
    public String readJson() {
        try {
            return mmkv.decodeString(key);
        } catch (Exception e) {
            return null;
        }
    }

    // 大于10分钟没使用回收内存；pin 住的任务不回收
    public void recycle() {
        if (pinned) return;
        long current = System.currentTimeMillis();
        if (current - time > 10 * 60 * 1000) {
            task = null;
        }
    }

    // 有界 LRU 淘汰时强制回收（调用方已过滤 pin 态）
    public void recycleForce() {
        task = null;
    }

    boolean isRemoved() {
        return removed;
    }

    public synchronized void remove() {
        removed = true;
        task = null;
        savedJson = null;
        origin = null;
        mmkv.remove(key);
    }
}
