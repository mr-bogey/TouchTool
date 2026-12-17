package top.bogey.touch_tool.perf;

import android.os.PowerManager;
import android.os.SystemClock;

import org.junit.Test;

import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;

/** T12 固定负载。每秒复制一个真实任务并累加 100 次，记录同一次运行的三个时间窗口。 */
public class EnduranceTest {
    @Test
    public void continuous() throws Exception {
        Bench.require("soak");
        Bench.foreground(true);
        Bench.environment();
        int seconds = Integer.parseInt(Bench.args.getString("seconds", "28800"));
        if (seconds < 1 || seconds > 28800) throw new IllegalArgumentException();
        PowerManager.WakeLock lock = Bench.app.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TouchTool:R0");
        lock.acquire((seconds + 120L) * 1000);
        try {
            Task task = new Task();
            task.setTitle("R0-T12");
            task.addAction(new NumberAddAction());
            long start = SystemClock.elapsedRealtime(), next = start, total = 0, active = 0;
            int cycles = 0;
            for (int until = 0; ; until = Math.min(seconds, until + 60)) {
                long limit = start + until * 1000L;
                while (SystemClock.elapsedRealtime() < limit) {
                    long now = SystemClock.elapsedRealtime();
                    if (now < next) {
                        SystemClock.sleep(Math.min(next, limit) - now);
                        continue;
                    }
                    long t = System.nanoTime();
                    Task copy = task.copy();
                    TaskRunnable run = Bench.context(copy);
                    total += Bench.sum(run, (NumberAddAction) copy.getActions().get(0), 100);
                    run.popStack();
                    active += System.nanoTime() - t;
                    cycles++;
                    next = Math.max(next + 1000, now + 1);
                }
                Bench.emit(Bench.resources().put("kind", "soak").put("targetSec", until)
                        .put("durationMs", SystemClock.elapsedRealtime() - start)
                        .put("cycles", cycles).put("sum", total).put("activeNs", active));
                if (cycles < until * 0.98) throw new AssertionError("长测检查点不足 " + cycles);
                if (until == seconds) break;
            }
            if (cycles < seconds * 0.98) throw new AssertionError("运行周期不足 " + cycles);
        } finally {
            if (lock.isHeld()) lock.release();
        }
    }
}
