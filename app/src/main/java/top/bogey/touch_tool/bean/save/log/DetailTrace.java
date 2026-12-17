package top.bogey.touch_tool.bean.save.log;

import java.util.concurrent.atomic.AtomicLong;

/** 仅在独立诊断轮安装，正式计时轮不读取时钟、不创建计数对象。 */
public final class DetailTrace {
    public static volatile DetailTrace active;
    public final AtomicLong snapshot = new AtomicLong();
    public final AtomicLong thumbnail = new AtomicLong();
    public final AtomicLong serialize = new AtomicLong();
    public final AtomicLong lock = new AtomicLong();
    public final AtomicLong write = new AtomicLong();
    public final AtomicLong notifyUi = new AtomicLong();
    public final AtomicLong records = new AtomicLong();

    // 在分支共用的计数器上累计各段时间，缩略图时间包含在快照内。
    public void add(AtomicLong counter, long start) {
        counter.addAndGet(System.nanoTime() - start);
    }
}
