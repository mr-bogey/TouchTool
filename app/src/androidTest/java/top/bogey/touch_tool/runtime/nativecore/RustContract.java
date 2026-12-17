package top.bogey.touch_tool.runtime.nativecore;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/** 桌面 JVM 与 Android ART 共用原生契约。该类仅打入测试包。 */
public final class RustContract {
    private RustContract() {}

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Rust JNI 契约不符");
    }

    private static void stale(Runnable action) {
        try {
            action.run();
            throw new AssertionError("过期句柄被接受");
        } catch (RustError error) {
            check(error.code() == RustError.STALE);
        }
    }

    // 核对 Java 与原生两层检查，特意绕开一次 Java 封包校验。
    public static void verify() throws Exception {
        check(RustCore.isAvailable());
        check(!RustCore.load("touch_core_does_not_exist").supports(0));
        check(!new RustCapabilities(2, 7).supports(1));
        long before = RustCore.activeHandles();
        for (int i = 0; i < 10_000; i++) {
            try (RustHandle handle = RustCore.open(i)) { check(handle.seed() == i); }
        }
        RustHandle handle = RustCore.open(77);
        long id = handle.key();
        CountDownLatch started = new CountDownLatch(1);
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread reader = new Thread(() -> {
            try {
                check(RustBridge.read(id) == 77);
                started.countDown();
                for (int i = 0; i < 100_000; i++) {
                    long value = RustBridge.read(id);
                    check(value == RustError.STALE || value == 77);
                }
            } catch (Throwable failure) {
                error.set(failure);
            } finally {
                started.countDown();
            }
        });
        reader.start();
        started.await();
        handle.close();
        stale(handle::close);
        stale(handle::seed);
        try (RustHandle newer = RustCore.open(88)) {
            check(newer.key() != id && newer.seed() == 88);
            check(RustBridge.read(id) == RustError.STALE);
            check(RustBridge.close(id) == RustError.STALE);
            reader.join();
        }
        if (error.get() != null) throw new AssertionError(error.get());
        check(RustCore.activeHandles() == before);
        check(RustBridge.create(-1) == RustError.INVALID);
        check(RustBridge.copyFrame(null, new byte[0]) == RustError.BOUNDS);
        check(RustBridge.copyLongs(new long[1], new long[0]) == RustError.BOUNDS);
        byte[] malformed = RustBuffer.encode(new byte[]{1, 2});
        ByteBuffer header = ByteBuffer.wrap(malformed).order(ByteOrder.LITTLE_ENDIAN);
        for (int field : new int[]{8,12}) {
            int valid = header.getInt(field);
            for (int n : new int[]{Integer.MIN_VALUE, -1, 0, 1, Integer.MAX_VALUE}) {
                header.putInt(field, n);
                check(RustBridge.copyFrame(malformed, new byte[2]) == RustError.BOUNDS);
            }
            header.putInt(field, valid);
        }
        header.putInt(4, 2);
        check(RustBridge.copyFrame(malformed, new byte[2]) == RustError.PROTOCOL);
        check(RustCore.echo(null) == null && RustCore.copy(null) == null);
        for (String text : new String[]{"", "触控\u0000工具", "🧭蓝图✈️"}) check(text.equals(RustCore.echo(text)));
        long[] bounds = {Long.MIN_VALUE, Long.MAX_VALUE, 0, -1, Double.doubleToRawLongBits(Double.NaN),
                Double.doubleToRawLongBits(Double.POSITIVE_INFINITY), Double.doubleToRawLongBits(-0d)};
        check(Arrays.equals(bounds, RustCore.copy(bounds)));
        check(RustCore.copy(new long[0]).length == 0);
        try (RustHandle opened = RustCore.open(11)) {
            RustCore.RUST_CORE = false;
            check(!RustCore.isAvailable() && opened.seed() == 11);
        } finally {
            RustCore.RUST_CORE = true;
        }
        check(RustCore.activeHandles() == before);
        RustCore.Allocations initial = RustCore.allocations();
        if (RustCore.capabilities().supports(RustCapabilities.ALLOCATIONS)) {
            check(RustCore.copy(new long[8192]).length == 8192);
            RustCore.Allocations after = RustCore.allocations();
            check(after.allocatedBytes() - initial.allocatedBytes() >= 65536);
            check(after.freedBytes() - initial.freedBytes() >= 65536);
            check(after.peakBytes() >= initial.liveBytes() + 65536);
            check(after.liveBytes() == initial.liveBytes());
            check(after.liveBytes() == after.allocatedBytes() - after.freedBytes());
            check(after.allocs() > initial.allocs());
        } else {
            check(initial.liveBytes() == -1 && initial.peakBytes() == -1);
        }
    }

    // 校验每次调用的返回位，防止消除循环。
    public static long million() {
        long start = System.nanoTime();
        for (int i = 0; i < 1_000_000; i++) check(RustBridge.ping(i) == (Long.rotateLeft(i, 11) ^ 0x544352));
        return System.nanoTime() - start;
    }

    public static void main(String[] args) throws Exception {
        verify();
        System.out.println("JNI 1000000 次 " + million() + " ns, live=" + RustCore.activeHandles());
    }
}
