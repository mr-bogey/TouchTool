package top.bogey.touch_tool.service.display;

import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.audio.AppMuter;

// 音频权限按应用生效，所有屏共用串行队列，最后一块后台屏放手时才能恢复声音。
final class DisplayAudio {
    private static final Map<String, Integer> MUTED = new HashMap<>();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(
            runnable -> new Thread(runnable, "display-audio"));
    private final Set<String> packages = new HashSet<>();
    private boolean running;
    private boolean previewing;

    // 只在 WORKER 中增减引用，避免同一应用的其他屏提前解除静音。
    private static void changeMute(String name, boolean mute) {
        int count = MUTED.getOrDefault(name, 0);
        if (mute) {
            MUTED.put(name, count + 1);
            if (count == 0) AppMuter.mute(name);
        } else if (count == 1) {
            MUTED.remove(name);
            AppMuter.restore(name);
        } else if (count > 1) {
            MUTED.put(name, count - 1);
        }
    }

    // 只在任务持有控制权期间接管声音，留池的空闲屏不接管。
    synchronized void begin() {
        running = true;
    }

    // 启动前等待静音落地，避免自动播放先漏出一段声音。
    boolean prepare(String name) {
        Future<?> command;
        synchronized (this) {
            if (!running || name == null || name.isEmpty() || !packages.add(name)) return false;
            if (previewing) return true;
            command = WORKER.submit(() -> changeMute(name, true));
        }
        try {
            command.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException e) {
            AppLog.e("虚拟屏", "启动前设置声音失败", e);
        }
        return true;
    }

    // 屏内跳转或迁移完成后接管新包，重复窗口事件不累加引用。
    synchronized void track(String name) {
        if (running && name != null && !name.isEmpty() && packages.add(name) && !previewing) {
            WORKER.execute(() -> changeMute(name, true));
        }
    }

    // 包已返回主屏，后续关闭预览也不能再次静音它。
    synchronized void forget(String name) {
        if (packages.remove(name) && !previewing) WORKER.execute(() -> changeMute(name, false));
    }

    // 只在首个预览打开、最后一个预览关闭时切换。
    synchronized void preview(boolean visible) {
        if (previewing == visible) return;
        previewing = visible;
        for (String name : packages) {
            WORKER.execute(() -> changeMute(name, !visible));
        }
    }

    // 归还、作废与销毁可以重复发生。
    synchronized void end() {
        running = false;
        if (!previewing) {
            for (String name : packages) WORKER.execute(() -> changeMute(name, false));
        }
        packages.clear();
    }
}
