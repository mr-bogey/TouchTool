package top.bogey.touch_tool.service;

import android.graphics.Bitmap;
import android.hardware.display.DisplayManager;
import android.os.SystemClock;

import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.service.display.DisplaySession;

// 单屏单生产者。匹配线程只取最新的一个待处理帧，消费中的租约不受换帧影响。
public final class VisionPipeline implements AutoCloseable {
    public record Frame(ScreenFrame lease, int display, int session, int rotation,
                        long version, long startedAt, long captureNs) implements AutoCloseable {
        public Bitmap bitmap() { return lease.bitmap(); }
        public long ageMs() { return Math.max(0, SystemClock.uptimeMillis()-startedAt); }
        @Override public void close() { lease.close(); }
    }

    private final MainAccessibilityService service;
    private final DisplaySession virtual;
    private final ScreenFrame.Channel channel;
    private final int display;
    private final Thread producer;
    private final int interval;
    private Frame latest;
    private boolean closed;
    private long epoch, dropped;
    private long afterTime = -1, afterVersion = -1;
    private RuntimeException failure;

    // 每个实例绑定创建时的服务或虚拟屏，服务退出时不能切换到其他通道。
    private VisionPipeline(MainAccessibilityService service, DisplaySession virtual, ScreenFrame.Channel channel,
                           int intervalMs) {
        this.service = service;
        this.virtual = virtual;
        this.channel = channel;
        this.display = virtual == null ? 0 : virtual.getDisplayId();
        interval = Math.max(1, intervalMs);
        producer = new Thread(this::produce, "Vision-" + channel);
        producer.start();
    }

    public static VisionPipeline main(MainAccessibilityService service, boolean projection, int intervalMs) {
        return new VisionPipeline(service, null, projection ? ScreenFrame.Channel.PROJECTION :
                ScreenFrame.Channel.ACCESSIBILITY, intervalMs);
    }

    public static VisionPipeline virtual(DisplaySession session, int intervalMs) {
        return new VisionPipeline(null, session, ScreenFrame.Channel.VIRTUAL, intervalMs);
    }

    // 交互前排空已到达的帧。在途帧归旧代，静止页面不会因重复复制取得新帧号。
    public synchronized void beforeInteraction() {
        ++epoch;
        afterVersion = virtual == null ? -1 : virtual.takeoverFrameVersion();
        afterTime = SystemClock.uptimeMillis();
        discard();
    }

    public synchronized long dropped() { return dropped; }

    private void discard() {
        if (latest != null) {
            latest.close();
            latest = null;
            dropped++;
        }
    }

    // 帧号与时间来自原始帧，取出缓存不刷新它们。
    private Frame acquire() {
        long start = SystemClock.elapsedRealtimeNanos();
        if (virtual != null) {
            var snapshot = virtual.awaitTaskFrame(250);
            if (snapshot == null) return null;
            var info = snapshot.info();
            var lease = ScreenFrame.owned(snapshot.bitmap());
            if (info == null || info.displayId() != display || info.rotation() != virtual.getDisplayRotation()) {
                lease.close();
                return null;
            }
            return new Frame(lease, display, info.sessionId(), info.rotation(), info.version(),
                    info.uptimeMillis(), SystemClock.elapsedRealtimeNanos()-start);
        }
        if (!service.isEnabled() || channel == ScreenFrame.Channel.PROJECTION && !service.isCaptureEnabled())
            return null;
        var lease = channel == ScreenFrame.Channel.ACCESSIBILITY ?
                service.acquireAccessibilityFrame() : service.acquireScreenFrame();
        if (lease.channel() != channel || lease.bitmap() == null) {
            lease.close();
            return null;
        }
        var manager = service.getSystemService(DisplayManager.class);
        var screen = manager == null ? null : manager.getDisplay(display);
        return new Frame(lease, display, System.identityHashCode(service),
                screen == null ? -1 : screen.getRotation(), lease.version(), lease.startedAt(),
                SystemClock.elapsedRealtimeNanos()-start);
    }

    private void produce() {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                long generation, buffered;
                synchronized (this) {
                    if (closed) break;
                    generation = epoch;
                    buffered = latest == null ? afterVersion : latest.version();
                }
                long start = SystemClock.uptimeMillis();
                // 静止副屏已有一张待取快照时只检查帧号，不反复分配整屏副本。
                boolean unchanged = virtual != null && buffered >= 0 &&
                        virtual.takeoverFrameVersion() == buffered;
                var frame = unchanged ? null : acquire();
                synchronized (this) {
                    if (frame != null) {
                        if (closed || generation != epoch || frame.version <= afterVersion || frame.startedAt <= afterTime) {
                            frame.close();
                            dropped++;
                        } else {
                            discard();
                            latest = frame;
                            notifyAll();
                        }
                    }
                    if (closed) break;
                }
                long wait = start + interval - SystemClock.uptimeMillis();
                if (wait > 0) Thread.sleep(wait);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            synchronized (this) {
                failure = e;
                notifyAll();
            }
        }
    }

    // 消费者接手租约，超时没有新帧时返回空，禁止跨屏或用旧代画面兜底。
    public synchronized Frame next(long timeoutMs) throws InterruptedException {
        long end = SystemClock.uptimeMillis() + timeoutMs;
        while (!closed && failure == null) {
            if (latest != null) {
                if (virtual == null || virtual.isUsable() && virtual.getDisplayId() == display &&
                        virtual.getDisplayRotation() == latest.rotation()) break;
                discard();
            }
            long remaining = end - SystemClock.uptimeMillis();
            if (remaining <= 0) return null;
            wait(remaining);
        }
        if (failure != null) throw failure;
        Frame result = latest;
        latest = null;
        return result;
    }

    // 唤醒等待方，并在调用方释放显示会话前等待取帧退出。
    @Override public void close() {
        synchronized (this) {
            closed = true;
            discard();
            notifyAll();
        }
        producer.interrupt();
        try {
            producer.join(TimeUnit.SECONDS.toMillis(5));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
