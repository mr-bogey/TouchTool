package top.bogey.touch_tool.bean.other.log;

import android.content.Context;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.tree.ILazyTreeNodeData;

public class LogInfo implements ILazyTreeNodeData {
    private String uid;
    private final long time;
    private final Log log;
    // 子节点按插入顺序记录，运行期间由所属 LogSave 串行读写。
    private final List<String> children = new ArrayList<>();
    private transient LogInfo parent;

    private transient boolean fast;
    private transient String entered;

    public LogInfo(Log log) {
        this(log, false);
    }

    // 根记录在 LogSave 内取得顺序编号，只有子节点需要随机标识。
    public LogInfo(Log log, boolean fast) {
        this.fast = fast;
        if (!fast) uid = UUID.randomUUID().toString();
        time = System.currentTimeMillis();
        this.log = log;
    }

    public LogInfo(JsonObject jsonObject) {
        uid = GsonUtil.getAsString(jsonObject, "uid", "");
        time = GsonUtil.getAsLong(jsonObject, "time", 0);
        log = GsonUtil.getAsObject(jsonObject, "log", Log.class, new NormalLog(""));
        children.addAll(GsonUtil.getAsObject(jsonObject, "children", TypeToken.getParameterized(ArrayList.class, String.class).getType(), new ArrayList<>()));
    }

    public void syncLog(Log log) {
        if (this.log instanceof ActionLog actionLog && log instanceof ActionLog logLog) {
            actionLog.syncLog(logLog);
        }
    }

    public boolean isFast() { return fast; }

    public boolean hasChildren() { return !children.isEmpty(); }

    // 只在动作运行期间记住小型起始快照，用于跳过完全相同的终态写入。
    public void remember(String payload) {
        entered = payload != null && payload.length() <= 2048 ? payload : null;
    }

    public boolean unchanged(String payload) {
        boolean same = !hasChildren() && payload.equals(entered);
        entered = null;
        return same;
    }

    public String getUid() {
        if (uid == null) uid = UUID.randomUUID().toString();
        return uid;
    }

    public void setUid(String uid) {
        this.uid = uid;
    }

    public long getTime() {
        return time;
    }

    public String getTime(Context context) {
        return AppUtil.formatDateTime(context, time, true, false);
    }

    public String getLog() {
        return log.getLog();
    }

    public Log getLogObject() {
        return log;
    }

    // 只保留子节点编号，避免长循环把每次的针脚值和图片都留在内存。
    public void attachTo(LogInfo parent) {
        this.parent = parent;
        parent.children.add(uid);
    }

    public LogInfo getParent() {
        return parent;
    }

    // 运行中的节点按增量读取，结束时随整条日志持久化。
    public List<String> childrenFrom(int offset) {
        return new ArrayList<>(children.subList(Math.min(offset, children.size()), children.size()));
    }

    public void setChildren(List<String> children) {
        this.children.clear();
        this.children.addAll(children);
    }

    @Override
    public List<Object> getChildrenFlags() {
        return new ArrayList<>(children);
    }

    public static class LogInfoDeserialize implements JsonDeserializer<LogInfo> {
        @Override
        public LogInfo deserialize(JsonElement json, Type typeOfT, JsonDeserializationContext context) throws JsonParseException {
            return new LogInfo(json.getAsJsonObject());
        }
    }
}
