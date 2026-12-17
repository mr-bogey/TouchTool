package top.bogey.touch_tool.perf;

import static org.junit.Assert.*;

import android.app.Activity;
import android.os.SystemClock;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.other.log.NormalLog;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.tool.log.LogFloatView;

/** 只在隔离包执行。测量发布事件到目标行进入真实绘制遍历的延迟。 */
public final class DetailStabilityTest {
    private static final class Pending {
        final CountDownLatch drawn = new CountDownLatch(1);
        final int count;
        final long start;
        long elapsed;

        Pending(int count) {
            this.count = count;
            this.start = System.nanoTime();
        }
    }

    // 统计新日志的首次实际绘制，列表刷新回调时尚未布局的行不计作可见。
    @Test public void visibility() throws Exception {
        Bench.require("visibility");
        Activity activity = Bench.foreground(true);
        Bench.environment();
        var inst = InstrumentationRegistry.getInstrumentation();
        var logs = LogSaver.getInstance();
        Task task = new Task();
        var ref = new AtomicReference<LogFloatView>();
        var waiting = new AtomicReference<Pending>();
        inst.runOnMainSync(() -> {
            var window = new LogFloatView(activity, task);
            ref.set(window);
            activity.addContentView(window, new ViewGroup.LayoutParams(-1, -1));
            RecyclerView list = window.findViewById(R.id.recyclerView);
            list.getViewTreeObserver().addOnDrawListener(new ViewTreeObserver.OnDrawListener() {
                @Override public void onDraw() {
                    Pending p = waiting.get();
                    if (p == null || list.getAdapter().getItemCount() != p.count) return;
                    var row = list.findViewHolderForAdapterPosition(p.count - 1);
                    if (row == null || !row.itemView.isShown() || row.itemView.getAlpha() <= 0
                            || row.itemView.getTop() >= list.getHeight() || row.itemView.getBottom() <= 0) return;
                    if (waiting.compareAndSet(p, null)) {
                        p.elapsed = System.nanoTime() - p.start;
                        p.drawn.countDown();
                    }
                }
            });
        });
        try {
            inst.waitForIdleSync();
            for (int i = -2; i < 60; i++) {
                Pending p = new Pending(i + 3);
                waiting.set(p);
                logs.append(task.getId(), new LogInfo(new NormalLog("visible " + i), true), null, false);
                assertTrue("日志行未绘制 " + p.count, p.drawn.await(3, TimeUnit.SECONDS));
                Bench.emit(new JSONObject().put("kind", "visibility").put("case", "visible")
                        .put("round", i).put("ns", p.elapsed));
                Thread.sleep(150);
            }
        } finally {
            inst.runOnMainSync(() -> ((ViewGroup) ref.get().getParent()).removeView(ref.get()));
            logs.clearLog(task.getId());
        }
    }

    // 同一进程每秒交错执行 50 步与含真实等待的 1000 步链，按分钟检查已提交记录。
    @Test public void continuous() throws Exception {
        Bench.require("logsoak");
        Bench.foreground(true);
        Bench.environment();
        int seconds = Integer.parseInt(Bench.args.getString("seconds", "1800"));
        assertTrue(seconds >= 1 && seconds <= 28800);
        var worker = Executors.newSingleThreadExecutor(job -> new Thread(null, job, "log-soak", 16L * 1024 * 1024));
        var saver = LogSaver.getInstance();
        saver.configureFastDetail(true, true);
        try {
            worker.submit(() -> {
                Task shortTask = Bench.chain(50, false), longTask = Bench.chain(1000, false);
                ((DelayAction) longTask.getActions().get(500)).getDelay().setValue(new PinValueArea(20, 20));
                long start = SystemClock.elapsedRealtime(), active = 0, waits = 0, records = 0;
                int runs = 0;
                try {
                    for (int until = 0; ; until = Math.min(seconds, until + 60)) {
                        while (runs < until) {
                            long next = start + 1000L * runs;
                            long delay = next - SystemClock.elapsedRealtime();
                            if (delay > 0) SystemClock.sleep(delay);
                            Task task = runs % 10 == 9 ? longTask : shortTask;
                            int n = task == longTask ? 1000 : 50;
                            saver.clearLog(task.getId());
                            long[] wait = {0};
                            long begin = System.nanoTime();
                            var run = new TaskRunnable(task, (ManualStartAction) task.getActions().get(0)) {
                                @Override public void sleep(long ms) {
                                    if (ms <= 0) {
                                        super.sleep(ms);
                                        return;
                                    }
                                    long t = System.nanoTime();
                                    super.sleep(ms);
                                    wait[0] += System.nanoTime() - t;
                                }
                            };
                            run.setDebug(true);
                            run.run();
                            active += System.nanoTime() - begin;
                            waits += wait[0];
                            assertTrue(run.isFinished() && !run.isStopped());
                            assertEquals(n, run.getProgress());
                            var save = saver.getLogSave(task.getId());
                            assertEquals(n + 2, save.getLogCount());
                            assertTrue(save.livePath().isEmpty());
                            for (int id = 1; id <= n + 2; id++) {
                                String key = Integer.toString(id);
                                assertEquals(key, save.getLog(key).getUid());
                            }
                            records += n + 2;
                            runs++;
                        }
                        long remaining = start + 1000L * until - SystemClock.elapsedRealtime();
                        if (remaining > 0) SystemClock.sleep(remaining);
                        long[] a = saver.getLogSave(shortTask.getId()).detailStats();
                        long[] b = saver.getLogSave(longTask.getId()).detailStats();
                        assertEquals(0, a[0] + b[0] + a[1] + b[1] + a[6] + b[6] + a[7] + b[7]);
                        Bench.emit(Bench.resources().put("kind", "logsoak").put("targetSec", until)
                                .put("elapsedMs", SystemClock.elapsedRealtime() - start).put("runs", runs)
                                .put("activeNs", active).put("waitNs", waits).put("records", records)
                                .put("highCount", Math.max(a[2], b[2])).put("highBytes", Math.max(a[3], b[3]))
                                .put("pending", a[0] + b[0]).put("drainNs", a[5] + b[5])
                                .put("errors", a[6] + b[6]).put("lost", a[7] + b[7]));
                        if (until == seconds) break;
                    }
                } finally {
                    saver.clearLog(shortTask.getId());
                    saver.clearLog(longTask.getId());
                }
                return null;
            }).get();
        } finally {
            saver.configureFastDetail(false, false);
            worker.shutdownNow();
            assertTrue(worker.awaitTermination(10, TimeUnit.SECONDS));
        }
    }
}
