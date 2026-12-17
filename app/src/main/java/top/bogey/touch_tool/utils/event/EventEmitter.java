package top.bogey.touch_tool.utils.event;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// 通用事件总线（Node 风格 on/once/off/emit/sticky），不依赖 Android，可在 JVM 单测里直接跑
public class EventEmitter {
    // 单个事件的监听器上限，超过时通过 warningHandler 报警（不抛异常）
    public final static int DEFAULT_MAX_LISTENERS = 10;

    public interface Listener {
        void onEvent(String event, Object[] args);
    }

    // 监听器超限告警，默认丢弃；接入方可以挂到应用日志上
    public interface WarningHandler {
        void onMaxListenersExceeded(String event, int count);
    }

    // 注册登记：once 的监听器在派发前先从列表摘掉，避免递归 emit 时重复触发
    private record Entry(Listener listener, boolean once) {
    }

    private final Map<String, List<Entry>> listeners = new LinkedHashMap<>();
    // sticky：最近一次发射的参数，供后续注册的监听器立刻收到
    private final Map<String, Object[]> stickyEvents = new LinkedHashMap<>();
    private final Object lock = new Object();

    private int maxListeners = DEFAULT_MAX_LISTENERS;
    private WarningHandler warningHandler = (event, count) -> {
    };

    public void setMaxListeners(int maxListeners) {
        synchronized (lock) {
            this.maxListeners = Math.max(maxListeners, 0);
        }
    }

    public int getMaxListeners() {
        synchronized (lock) {
            return maxListeners;
        }
    }

    public void setWarningHandler(WarningHandler handler) {
        synchronized (lock) {
            this.warningHandler = handler == null ? (event, count) -> {
            } : handler;
        }
    }

    public void on(String event, Listener listener) {
        add(event, listener, false, false);
    }

    // 与 on 等价，保留 Node 风格命名
    public void addListener(String event, Listener listener) {
        on(event, listener);
    }

    public void once(String event, Listener listener) {
        add(event, listener, true, false);
    }

    // 插到最前面：同一个事件上先于已有监听器触发
    public void prependListener(String event, Listener listener) {
        add(event, listener, false, true);
    }

    private void add(String event, Listener listener, boolean once, boolean prepend) {
        if (event == null || listener == null) return;
        Entry entry = new Entry(listener, once);

        int count;
        synchronized (lock) {
            List<Entry> list = listeners.computeIfAbsent(event, key -> new ArrayList<>());
            if (prepend) list.add(0, entry);
            else list.add(entry);
            count = list.size();
        }

        if (maxListeners > 0 && count > maxListeners) {
            warningHandler.onMaxListenersExceeded(event, count);
        }

        // sticky 的最近一次参数立刻回放给新监听器
        Object[] sticky;
        synchronized (lock) {
            sticky = stickyEvents.get(event);
        }
        if (sticky != null) {
            if (once) removeEntry(event, entry);
            listener.onEvent(event, sticky);
        }
    }

    // 移除指定监听器（同一监听器注册多次时全部移除）
    public void off(String event, Listener listener) {
        if (event == null) return;
        synchronized (lock) {
            List<Entry> list = listeners.get(event);
            if (list == null) return;
            list.removeIf(entry -> entry.listener() == listener);
            if (list.isEmpty()) listeners.remove(event);
        }
    }

    // 移除某个事件的全部监听器
    public void off(String event) {
        if (event == null) return;
        synchronized (lock) {
            listeners.remove(event);
        }
    }

    public void removeAllListeners() {
        synchronized (lock) {
            listeners.clear();
        }
    }

    // 普通发射：返回是否有监听器收到
    public boolean emit(String event, Object... args) {
        return dispatch(event, args, false);
    }

    // sticky 发射：同时记住参数，之后注册的监听器会立刻收到最近一次
    public boolean emitSticky(String event, Object... args) {
        return dispatch(event, args, true);
    }

    private boolean dispatch(String event, Object[] args, boolean sticky) {
        if (event == null) return false;
        Object[] payload = args == null ? new Object[0] : args;

        List<Entry> snapshot;
        synchronized (lock) {
            if (sticky) stickyEvents.put(event, payload);
            List<Entry> list = listeners.get(event);
            if (list == null || list.isEmpty()) return false;

            snapshot = new ArrayList<>(list);
            // 派发前先摘掉 once，递归 emit 时不会重复触发
            list.removeIf(Entry::once);
            if (list.isEmpty()) listeners.remove(event);
        }

        for (Entry entry : snapshot) {
            entry.listener().onEvent(event, payload);
        }
        return true;
    }

    private void removeEntry(String event, Entry entry) {
        synchronized (lock) {
            List<Entry> list = listeners.get(event);
            if (list == null) return;
            list.remove(entry);
            if (list.isEmpty()) listeners.remove(event);
        }
    }

    // 取某个事件的监听器副本：供调用方检查/调试，不影响注册表
    public List<Listener> listeners(String event) {
        synchronized (lock) {
            List<Entry> list = listeners.get(event);
            if (list == null) return new ArrayList<>();
            List<Listener> result = new ArrayList<>(list.size());
            for (Entry entry : list) result.add(entry.listener());
            return result;
        }
    }

    public int listenerCount(String event) {
        synchronized (lock) {
            List<Entry> list = listeners.get(event);
            return list == null ? 0 : list.size();
        }
    }

    public Set<String> eventNames() {
        synchronized (lock) {
            return new LinkedHashMap<>(listeners).keySet();
        }
    }

    // 当前 sticky 记录的参数（调试用）
    public Object[] getSticky(String event) {
        synchronized (lock) {
            return stickyEvents.get(event);
        }
    }

    public void clearSticky(String event) {
        synchronized (lock) {
            stickyEvents.remove(event);
        }
    }

    public void clearAllSticky() {
        synchronized (lock) {
            stickyEvents.clear();
        }
    }

    @Override
    public String toString() {
        synchronized (lock) {
            return "EventEmitter{listeners=" + listeners.keySet() + ", sticky=" + stickyEvents.keySet() + "}";
        }
    }

    // 便于调试时打印参数
    public static String argsToString(Object[] args) {
        return args == null ? "[]" : Arrays.toString(args);
    }
}
