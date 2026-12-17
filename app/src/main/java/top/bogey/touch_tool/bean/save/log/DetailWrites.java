package top.bogey.touch_tool.bean.save.log;

import java.util.LinkedHashMap;
import java.util.Map;

/** 每个根任务独立持有。访问都在 LogSave 的监视器内，写入者负责在退出前同步排空。 */
final class DetailWrites {
    static final int MAX_RECORDS = 64;
    static final int MAX_BYTES = 256 * 1024;

    interface Store {
        boolean save(String uid, String json, int count);
    }

    private record Record(long generation, long version, Object owner, String json, int count) {}
    private final LinkedHashMap<String, Record> pending = new LinkedHashMap<>();
    private final Store store;
    private long generation, version;
    private int count, bytes;
    private int highRecords, highBytes;
    private long failures, lost, drains, drainNs, skipped;

    DetailWrites(Store store) {
        this.store = store;
    }

    // JSON 已冻结，同一对象的新版本可替代尚未提交的旧版本并保留原编号。
    void offer(String key, Object owner, String json, int index) {
        Record old = pending.get(key);
        if (old != null && old.owner != owner) throw new IllegalStateException("日志编号冲突");
        int size = json.length() * 2;
        int credit = old == null ? 0 : old.json.length() * 2;
        if ((old == null && pending.size() == MAX_RECORDS) || size > MAX_BYTES - bytes + credit) {
            drain();
            old = null;
            credit = 0;
        }
        // 单个大对象由调用线程同步写入，不挤占队列或裁剪记录。
        if (size > MAX_BYTES) {
            persist(key, json, index);
            return;
        }
        int root = old == null ? index : old.count;
        pending.put(key, new Record(generation, ++version, owner, json, root));
        count = Math.max(root, count);
        bytes += size - credit;
        highRecords = Math.max(highRecords, pending.size());
        highBytes = Math.max(highBytes, bytes);
    }

    // 只能在与清空互斥的提交点持锁调用，不在后台重新读取针脚。
    void drain() {
        if (pending.isEmpty()) return;
        long start = System.nanoTime();
        for (Map.Entry<String, Record> e : pending.entrySet()) {
            Record r = e.getValue();
            Record latest = pending.get(e.getKey());
            if (generation == r.generation && latest.owner == r.owner && latest.version == r.version) {
                persist(e.getKey(), r.json, r.count);
            }
        }
        pending.clear();
        count = bytes = 0;
        drains++;
        drainNs += System.nanoTime() - start;
    }

    // 仅重试同一编号和不可变载荷，绝不重新派发业务动作。
    boolean persist(String key, String json, int index) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                if (store.save(key, json, index)) return true;
            } catch (RuntimeException ignored) {
                // 同一载荷再试一次，失败可由累计指标和错误日志定位。
            }
            failures++;
        }
        lost++;
        return false;
    }

    // 清空主动撤销旧代次的待写记录。
    void clear() {
        generation++;
        pending.clear();
        bytes = count = 0;
    }

    String get(String key) {
        Record r = pending.get(key);
        return r == null ? null : r.json;
    }

    int count() { return count; }
    void unchanged() { skipped++; }

    // 只在诊断查询时分配，统计值按根任务累计。
    long[] stats() {
        return new long[]{pending.size(), bytes, highRecords, highBytes, drains, drainNs, failures, lost, skipped};
    }
}
