package top.bogey.touch_tool.bean.save;

import com.google.gson.reflect.TypeToken;
import com.tencent.mmkv.MMKV;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.save.variable.VariableSaver;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.ThreadUtil;

public class TagSaver {
    private static TagSaver instance;

    public static TagSaver getInstance() {
        synchronized (TagSaver.class) {
            if (instance == null) {
                instance = new TagSaver();
            }
        }
        return instance;
    }

    private static final String TAG_DB = "TAG_DB";

    private final MMKV mmkv = MMKV.mmkvWithID(TAG_DB, MMKV.SINGLE_PROCESS_MODE);
    private List<String> tags;
    private final Map<String, List<String>> taskOrder = new HashMap<>();

    private TagSaver() {
        String[] keys = mmkv.allKeys();
        if (keys == null) {
            tags = new ArrayList<>();
            return;
        }
        List<String> loaded = GsonUtil.getAsObject(mmkv.decodeString(TAG_DB, "[]"), TypeToken.getParameterized(ArrayList.class, String.class).getType(), new ArrayList<>());
        // 历史版本允许重名，读取时去重并回写一次，避免管理弹窗出现两个同名芯片
        List<String> distinct = new ArrayList<>(new LinkedHashSet<>(loaded));
        if (distinct.size() != loaded.size()) {
            mmkv.encode(TAG_DB, GsonUtil.toJson(distinct));
        }
        tags = distinct;
        for (String key : keys) {
            if (TAG_DB.equals(key)) continue;
            taskOrder.put(key, GsonUtil.getAsObject(mmkv.decodeString(key, "[]"), TypeToken.getParameterized(ArrayList.class, String.class).getType(), new ArrayList<>()));
        }
    }

    // 返回是否真的新增：重名不再进列表（存量重复项在构造时已清理）
    public boolean addTag(String tag) {
        if (tags.contains(tag)) return false;
        tags.add(tag);
        mmkv.encode(TAG_DB, GsonUtil.toJson(tags));
        return true;
    }

    public synchronized void removeTag(String tag) {
        tags.remove(tag);
        mmkv.encode(TAG_DB, GsonUtil.toJson(tags));

        ThreadUtil.execute(() -> {
            TaskSaver.getInstance().removeTasksTag(tag);
            VariableSaver.getInstance().removeVariablesTag(tag);
        });
    }

    // 标签改名：任务、子任务、变量里的标签一起改，任务排序按标签名做键也跟着搬
    public synchronized void renameTag(String oldTag, String newTag) {
        int index = tags.indexOf(oldTag);
        if (index < 0 || oldTag.equals(newTag)) return;

        // 目标标签已存在时按合并处理，旧标签从列表里去掉，保留目标标签的位置
        boolean merged = tags.contains(newTag);
        if (merged) {
            tags.remove(index);
        } else {
            tags.set(index, newTag);
        }
        mmkv.encode(TAG_DB, GsonUtil.toJson(tags));

        List<String> order = taskOrder.remove(oldTag);
        if (order != null) {
            // 目标标签还没有自定义排序时才沿用旧标签的顺序，否则以目标的为准
            if (taskOrder.get(newTag) == null) {
                taskOrder.put(newTag, order);
                mmkv.encode(newTag, GsonUtil.toJson(order));
            }
            mmkv.removeValueForKey(oldTag);
        }

        ThreadUtil.execute(() -> {
            TaskSaver.getInstance().renameTasksTag(oldTag, newTag);
            VariableSaver.getInstance().renameVariablesTag(oldTag, newTag);
        });
    }

    public List<String> getTags() {
        return tags;
    }

    public void setTags(List<String> tags) {
        this.tags = tags;
        mmkv.encode(TAG_DB, GsonUtil.toJson(tags));
    }

    public void setTaskOrder(String tag, List<String> order) {
        taskOrder.put(tag, order);
        mmkv.encode(tag, GsonUtil.toJson(order));
    }

    public List<String> getTaskOrder(String tag) {
        return taskOrder.get(tag);
    }
}
