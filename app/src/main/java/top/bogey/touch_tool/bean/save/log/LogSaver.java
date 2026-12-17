package top.bogey.touch_tool.bean.save.log;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.other.log.NormalLog;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;

public class LogSaver {
    // 两个引擎分别验收，用户的详细日志设置不受影响。
    public static volatile boolean FAST_DETAIL_LOG;
    public static volatile boolean FAST_RUST_DETAIL_LOG;

    private static LogSaver instance;

    public static LogSaver getInstance() {
        synchronized (LogSaver.class) {
            if (instance == null) {
                instance = new LogSaver();
            }
        }
        return instance;
    }

    private final static String LOG_DIR = MainApplication.getInstance().getCacheDir().getAbsolutePath() + "/" + AppUtil.LOG_DIR_NAME;
    private final Map<String, LogSave> saves = new ConcurrentHashMap<>();
    // 新日志可能由分支线程写入，监听集合要并发安全
    private final Set<LogSaveListener> listeners = Collections.newSetFromMap(new ConcurrentHashMap<>());

    public LogSave getLogSave(String key) {
        return saves.computeIfAbsent(key, k -> new LogSave(key, LOG_DIR));
    }

    // 预定触发等服务消息独立显示在根层。
    public void addMessage(String key, String message) {
        append(key, new LogInfo(new NormalLog(message)), null, false);
    }

    // 普通日志、计算结果和动作开始共用一个追加入口。
    public void append(String key, LogInfo log, LogInfo parent, boolean executing) {
        LogSave save = getLogSave(key);
        try {
            save.append(log, parent, executing);
            notifyChanged(save);
        } catch (RuntimeException e) {
            // 针脚快照异常不能阻断当前动作或分支提交。
            AppLog.e("任务日志", "追加日志失败", e);
        }
    }

    public void finish(String key, LogInfo log) {
        LogSave save = getLogSave(key);
        try {
            if (!save.finish(log)) return;
        } catch (RuntimeException e) {
            // 即使最终快照写入失败，也要刷新执行状态并继续分支收尾。
            AppLog.e("任务日志", "更新日志失败", e);
        }
        notifyChanged(save);
    }

    public void clearLog(String key) {
        LogSave save = getLogSave(key);
        save.clearLog();
        notifyChanged(save);
    }

    // 切换实现前排空已接收记录。运行中节点仍按入栈时的格式完成。
    public void configureFastDetail(boolean java, boolean rust) {
        FAST_DETAIL_LOG = java;
        FAST_RUST_DETAIL_LOG = rust;
        for (LogSave save : saves.values()) save.drain();
    }

    // 只通知数据变化，悬浮窗按批读取当前快照。
    private void notifyChanged(LogSave save) {
        DetailTrace trace = DetailTrace.active;
        long start = trace == null ? 0 : System.nanoTime();
        for (LogSaveListener listener : listeners) listener.onLogsChanged(save);
        if (trace != null) trace.add(trace.notifyUi, start);
    }

    public void addListener(LogSaveListener listener) {
        listeners.add(listener);
    }

    public void removeListener(LogSaveListener listener) {
        listeners.remove(listener);
    }
}
