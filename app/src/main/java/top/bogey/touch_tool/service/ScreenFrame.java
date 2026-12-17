package top.bogey.touch_tool.service;

import android.graphics.Bitmap;
import android.os.SystemClock;

import java.util.concurrent.atomic.AtomicLong;

// 每个读者持有独立租约。主屏缓存和读者共用所有权，虚拟屏快照归调用者独占。
public final class ScreenFrame implements AutoCloseable {
    public enum Channel { EXTERNAL, ACCESSIBILITY, PROJECTION, VIRTUAL }
    private static final AtomicLong versions = new AtomicLong();
    private final Bitmap bitmap;
    private final Owner owner;
    private boolean closed;

    private ScreenFrame(Bitmap bitmap, Owner owner) {
        this.bitmap = bitmap;
        this.owner = owner;
    }

    // 针脚图片由外部持有，不参与回收。
    public static ScreenFrame borrowed(Bitmap bitmap) {
        return new ScreenFrame(bitmap, null);
    }

    // 虚拟屏返回的是独立副本。
    static ScreenFrame owned(Bitmap bitmap) {
        return bitmap == null ? borrowed(null) : new Owner(bitmap, Channel.VIRTUAL, SystemClock.uptimeMillis()).acquire();
    }

    // 缓存回退沿用原帧的时间和序号，不把再次借用视为刷新。
    public long version() { return owner == null ? 0 : owner.version; }
    public long startedAt() { return owner == null ? 0 : owner.startedAt; }
    public Channel channel() { return owner == null ? Channel.EXTERNAL : owner.channel; }

    public Bitmap bitmap() {
        return bitmap;
    }

    @Override public synchronized void close() {
        if (!closed && owner != null) owner.release();
        closed = true;
    }

    private static final class Owner {
        final Bitmap bitmap;
        int references;

        final long version = versions.incrementAndGet();
        final Channel channel;
        final long startedAt;

        Owner(Bitmap bitmap, Channel channel, long startedAt) {
            this.channel = channel;
            this.startedAt = startedAt;
            this.bitmap = bitmap;
        }

        synchronized ScreenFrame acquire() {
            references++;
            return new ScreenFrame(bitmap, this);
        }

        synchronized void release() {
            if (--references == 0 && !bitmap.isRecycled()) bitmap.recycle();
        }
    }

    // 更换缓存与取得新租约必须原子完成，避免并发回调在调用者拿到图片前就将它释放。
    public static final class Cache {
        private Owner current;
        private final Channel channel;

        public Cache() { this(Channel.EXTERNAL); }

        public Cache(Channel channel) { this.channel = channel; }

        public ScreenFrame publish(Bitmap bitmap) {
            return publish(bitmap, SystemClock.uptimeMillis());
        }

        // 并发请求晚返回时不能用较早的一帧覆盖较新的缓存。
        public synchronized ScreenFrame publish(Bitmap bitmap, long startedAt) {
            if (bitmap != null && current != null && current.bitmap != bitmap && current.startedAt > startedAt) {
                bitmap.recycle();
                return acquire();
            }
            if (bitmap != null && (current == null || current.bitmap != bitmap)) {
                clear();
                current = new Owner(bitmap, channel, startedAt);
                current.references = 1;
            }
            return acquire();
        }

        // 截图失败允许沿用仍然可用的上一帧。
        public synchronized ScreenFrame acquire() {
            if (current == null || current.bitmap.isRecycled()) return borrowed(null);
            return current.acquire();
        }

        public synchronized void clear() {
            if (current != null) current.release();
            current = null;
        }
    }
}
