package top.bogey.touch_tool.runtime.nativecore;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** ART 与桌面 JVM 复用相同 JNI 竞态测试。每组调用在同一个闸门放行，并受超时保护。 */
final class RustLifecycleContract {
    private static final int WORKERS = 8;
    private static final long[] FORK = {0, RustFrames.PARALLEL, 2, -1, 1,
            0, RustFrames.ACTION, 1, -1};

    private RustLifecycleContract() { }

    private static void check(boolean valid) {
        if (!valid) throw new AssertionError("JNI 实例或请求隔离失败");
    }

    private static void expect(int code, String operation, Runnable job) {
        try {
            job.run();
            throw new AssertionError("请求未被拒绝 " + operation);
        } catch (RustError error) {
            check(error.code() == code && error.getMessage().contains(operation));
        }
    }

    // 一张票据只有一个赢家，正在消费时可报忙，消费结束后必须拒绝重复请求。
    private static void race(ExecutorService pool, Callable<Boolean> task) throws Exception {
        CountDownLatch ready = new CountDownLatch(WORKERS), release = new CountDownLatch(1);
        List<Future<Boolean>> workers = new ArrayList<>();
        for (int i = 0; i < WORKERS; i++) workers.add(pool.submit(() -> {
            ready.countDown();
            check(release.await(10, TimeUnit.SECONDS));
            try {
                return task.call();
            } catch (RustError error) {
                if (error.code() != RustError.STALE && error.code() != RustError.BUSY) throw error;
                return false;
            }
        }));
        check(ready.await(10, TimeUnit.SECONDS));
        release.countDown();
        int accepted = 0;
        for (Future<Boolean> worker : workers) if (worker.get(10, TimeUnit.SECONDS)) accepted++;
        check(accepted == 1);
    }

    // 同动作 ID、不同常量。关闭计划不会释放运行中快照，关闭旧实例后同槽位的代次必须已更新。
    private static void versions(byte[] before, byte[] after) {
        RustHandle old;
        try (RustHandle plan = RustCompiler.compile(before)) {
            old = RustVm.start(plan, 0);
        }
        long stale = old.key();
        try (old; RustHandle plan = RustCompiler.compile(after); RustHandle newer = RustVm.start(plan, 0)) {
            RustVm.Event first = RustVm.advance(old, 1), next = RustVm.advance(newer, 1);
            check(first.status() == RustVm.WAIT && first.value() == 4 && first.steps() == 1);
            check(next.status() == RustVm.WAIT && next.value() == 7 && next.steps() == 1);
            RustVm.signal(old, RustVm.STOP);
            expect(RustError.STALE, "resumeChecked", () -> RustVm.resume(old, first.steps(), -1));
            check(RustVm.advance(old, 1).status() == RustVm.STOPPED);
            RustVm.resume(newer, next.steps(), -1);
            check(RustVm.advance(newer, 1).status() == RustVm.END);
        }
        try (RustHandle plan = RustCompiler.compile(after); RustHandle run = RustVm.start(plan, 0)) {
            check(RustVm.advance(run, 1).status() == RustVm.WAIT && run.key() != stale);
            check(RustBridge.resumeChecked(stale, 1, -1) == RustError.STALE);
            check(RustBridge.signal(stale, RustVm.STOP) == RustError.STALE);
            check(RustBridge.close(stale) == RustError.STALE);
            RustVm.resume(run, 1, -1);
            check(RustVm.advance(run, 1).status() == RustVm.END);
        }
    }

    private static void callbacks(ExecutorService pool, RustHandle plan) throws Exception {
        try (RustHandle run = RustVm.start(plan, 0)) {
            check(RustVm.advance(run, 1).status() == RustVm.WAIT);
            expect(RustError.BUSY, "touch-runtime/advance", () -> RustVm.advance(run, 1));
            expect(RustError.INVALID, "touch-runtime/resumeChecked", () -> RustVm.resume(run, 1, 1));
            expect(RustError.STALE, "resumeChecked", () -> RustVm.resume(run, 1L + (1L << 32), -1));
            race(pool, () -> {
                RustVm.resume(run, 1, -1);
                return true;
            });
            expect(RustError.STALE, "resumeChecked", () -> RustVm.resume(run, 1, -1));
            RustVm.Event done = RustVm.advance(run, 1);
            check(done.status() == RustVm.END && done.steps() == 1);
            expect(RustError.STALE, "advance", () -> RustVm.advance(run, 1));
        }
    }

    private static void branches(ExecutorService pool) throws Exception {
        try (RustHandle parent = RustFrames.open(FORK, 0)) {
            long ticket = RustFrames.dispatch(parent, 0, 0).ticket();
            race(pool, () -> {
                try (RustHandle child = RustFrames.fork(parent, ticket, 1)) {
                    RustFrames.Event e = RustFrames.dispatch(child, 0, 0);
                    check(e.pc() == 1 && e.steps() == 1 && e.kind() == RustFrames.ACTION);
                    check(RustFrames.dispatch(child, e.ticket(), 0).kind() == RustFrames.DONE);
                }
                return true;
            });
            check(RustFrames.dispatch(parent, ticket, 0).kind() == RustFrames.DONE);
            expect(RustError.STALE, "frames/fork", () -> RustFrames.fork(parent, ticket, 1));
            expect(RustError.STALE, "frames/dispatch", () -> RustFrames.dispatch(parent, ticket, 0));
        }
    }

    // 输入为入口加一张固定延时，两个版本的延时分别为 4 和 7。错误版本的快照不能创建计划。
    static void verify(byte[] original, byte[] changed, int rounds) throws Exception {
        long baseline = RustCore.activeHandles();
        byte[] broken = original.clone();
        broken[3] ^= 1;
        expect(RustError.PROTOCOL, "编译", () -> RustCompiler.compile(broken));
        versions(original, changed);
        ExecutorService pool = Executors.newFixedThreadPool(WORKERS);
        try (RustHandle plan = RustCompiler.compile(original)) {
            for (int i = 0; i < rounds; i++) {
                callbacks(pool, plan);
                branches(pool);
                check(RustCore.activeHandles() == baseline + 1);
            }
        } finally {
            pool.shutdownNow();
            check(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
        check(RustCore.activeHandles() == baseline);
    }
}
