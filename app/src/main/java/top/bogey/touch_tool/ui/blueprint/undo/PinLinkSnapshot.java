package top.bogey.touch_tool.ui.blueprint.undo;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.task.Task;

// 连线快照：pinKey(动作id|针脚id) -> 该针脚的 links 拷贝。
// 恢复时先清空涉及的全部针脚，再按快照 mutualAddLink 重建，避免单链语义留下旧链。
public final class PinLinkSnapshot {
    private PinLinkSnapshot() {
    }

    public static String key(Pin pin) {
        if (pin == null || pin.getOwnerId() == null || pin.getId() == null) return null;
        return key(pin.getOwnerId(), pin.getId());
    }

    public static String key(String ownerId, String pinId) {
        if (ownerId == null || pinId == null) return null;
        return ownerId + "|" + pinId;
    }

    public static Pin resolve(Task task, String key) {
        if (task == null || key == null) return null;
        int index = key.lastIndexOf('|');
        if (index <= 0 || index >= key.length() - 1) return null;
        Action action = task.getAction(key.substring(0, index));
        if (action == null) return null;
        return action.getPinById(key.substring(index + 1));
    }

    public static Map<String, Map<String, String>> capture(Task task, Collection<Pin> pins) {
        Map<String, Map<String, String>> result = new LinkedHashMap<>();
        if (pins == null) return result;
        for (Pin pin : pins) {
            String key = key(pin);
            if (key == null) continue;
            result.put(key, new HashMap<>(pin.getLinks()));
        }
        return result;
    }

    // 两个快照的键集对齐（缺失的补空 map），方便直接比较与“先清后加”
    public static void normalize(Map<String, Map<String, String>> before, Map<String, Map<String, String>> after) {
        for (String key : after.keySet()) {
            before.computeIfAbsent(key, k -> new HashMap<>());
        }
        for (String key : before.keySet()) {
            after.computeIfAbsent(key, k -> new HashMap<>());
        }
    }

    public static Map<String, Map<String, String>> copy(Map<String, Map<String, String>> source) {
        Map<String, Map<String, String>> result = new LinkedHashMap<>();
        if (source == null) return result;
        source.forEach((key, links) -> result.put(key, new HashMap<>(links)));
        return result;
    }

    public static void clear(Task task, Set<String> keys) {
        if (task == null || keys == null) return;
        for (String key : new HashSet<>(keys)) {
            Pin pin = resolve(task, key);
            if (pin != null) pin.clearLinks(task);
        }
    }

    public static void restore(Task task, Map<String, Map<String, String>> links) {
        if (task == null || links == null) return;
        for (Map.Entry<String, Map<String, String>> entry : links.entrySet()) {
            Pin pin = resolve(task, entry.getKey());
            if (pin == null) continue;
            for (Map.Entry<String, String> link : entry.getValue().entrySet()) {
                Pin opposite = resolve(task, key(link.getValue(), link.getKey()));
                if (opposite == null) continue;
                pin.mutualAddLink(task, opposite);
            }
        }
    }
}
