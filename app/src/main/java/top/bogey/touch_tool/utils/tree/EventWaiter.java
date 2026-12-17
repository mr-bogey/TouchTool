package top.bogey.touch_tool.utils.tree;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import top.bogey.touch_tool.utils.event.EventBus;
import top.bogey.touch_tool.utils.event.EventEmitter;

// 事件驱动等待（G8）：订阅 EVENT_A11Y_EVENT，总线的回调线程只把事件塞进有界信箱（丢最旧），
// 用户谓词放在独立单线程执行，绝不在无障碍回调线程里跑用户条件；事件静默时按间隔兜底采样
public class EventWaiter {
    // 事件样本：类型、包名、系统事件时间
    public record A11yEvent(int type, String packageName, long eventTime) {
    }

    // 有界信箱上限：超出丢最旧，避免事件洪泛把内存打满
    private final static int MAILBOX_CAPACITY = 256;
    // 谓词专用单线程：多个等待者共用，一个慢谓词不会阻塞任务线程
    private final static ExecutorService PREDICATE_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "tt-event-predicate");
        thread.setDaemon(true);
        return thread;
    });
    // 单次轮询等待上限：期间仍能及时响应中断标记
    private final static long MAX_POLL_MS = 500;

    private final BlockingQueue<A11yEvent> mailbox;
    private final Predicate<A11yEvent> predicate;
    private final BooleanSupplier interrupted;
    private final long timeoutMs;
    private final long idleIntervalMs;
    private final BooleanSupplier idleSample;
    private final EventEmitter.Listener busListener;

    // 订阅总线；predicate 判定「事件到达时是否达成」，idleSample 是事件静默时的兜底采样（返回是否达成）
    public static EventWaiter subscribe(long timeoutMs, long idleIntervalMs, Predicate<A11yEvent> predicate, BooleanSupplier interrupted, BooleanSupplier idleSample) {
        return new EventWaiter(timeoutMs, idleIntervalMs, predicate, interrupted, idleSample);
    }

    private EventWaiter(long timeoutMs, long idleIntervalMs, Predicate<A11yEvent> predicate, BooleanSupplier interrupted, BooleanSupplier idleSample) {
        this.mailbox = new ArrayBlockingQueue<>(MAILBOX_CAPACITY);
        this.predicate = predicate;
        this.interrupted = interrupted == null ? () -> false : interrupted;
        this.timeoutMs = Math.max(timeoutMs, 0);
        this.idleIntervalMs = Math.max(idleIntervalMs, 50);
        this.idleSample = idleSample == null ? () -> false : idleSample;
        // 回调线程（无障碍事件线程）只做入队，溢出丢最旧，不执行任何用户代码
        this.busListener = (name, args) -> {
            if (args.length < 3) return;
            A11yEvent a11yEvent;
            try {
                a11yEvent = new A11yEvent((int) args[0], (String) args[1], (long) args[2]);
            } catch (Throwable ignored) {
                return;
            }
            if (!mailbox.offer(a11yEvent)) {
                mailbox.poll();
                mailbox.offer(a11yEvent);
            }
        };
        EventBus.get().on(EventBus.EVENT_A11Y_EVENT, busListener);
    }

    // 阻塞等待：达成返回 true，超时/中断返回 false；用完后必须 close() 注销订阅
    public boolean await() {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            if (interrupted.getAsBoolean()) return false;
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) return false;

            long wait = Math.min(idleIntervalMs, Math.min(remaining, MAX_POLL_MS));
            A11yEvent sample;
            try {
                sample = mailbox.poll(wait, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }

            if (sample == null) {
                // 事件静默超过间隔：按间隔兜底采样一次
                try {
                    if (idleSample.getAsBoolean()) return true;
                } catch (Throwable ignored) {
                }
                continue;
            }

            if (matches(sample, deadline)) return true;
        }
    }

    // 谓词在独立单线程执行，带剩余时间上限，防止慢谓词拖垮等待循环
    private boolean matches(A11yEvent sample, long deadline) {
        long remaining = deadline - System.currentTimeMillis();
        if (remaining <= 0) return false;
        Future<Boolean> future;
        try {
            future = PREDICATE_EXECUTOR.submit(() -> predicate.test(sample));
        } catch (Throwable e) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(future.get(remaining, TimeUnit.MILLISECONDS));
        } catch (Throwable e) {
            return false;
        }
    }

    // 注销总线订阅：任务停止、等待结束都必须调用，避免监听器残留
    public void close() {
        EventBus.get().off(EventBus.EVENT_A11Y_EVENT, busListener);
        mailbox.clear();
    }
}
