package top.bogey.touch_tool.runtime.nativecore;

import android.os.Debug;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import top.bogey.touch_tool.perf.Bench;

import static org.junit.Assert.*;

/** 两种 APK 均可通过 instrumentation 状态流传回原始数据。 */
public class RustCoreDeviceTest {
    @Test public void contract() throws Exception {
        var inst = InstrumentationRegistry.getInstrumentation();
        var app = inst.getTargetContext();
        System.loadLibrary("native");
        boolean expectRust = !"false".equals(InstrumentationRegistry.getArguments().getString("expectRust"));
        long memory = Debug.getNativeHeapAllocatedSize(), start = System.nanoTime();
        assertEquals(expectRust, RustCore.isAvailable());
        long initNs = System.nanoTime() - start;
        JSONObject row = new JSONObject().put("kind", "r8").put("enabled", expectRust)
                .put("apkBytes", new File(app.getApplicationInfo().sourceDir).length())
                .put("pkg", app.getPackageName()).put("initNs", initNs)
                .put("nativeBefore", memory).put("nativeAfter", Debug.getNativeHeapAllocatedSize());
        if (expectRust) {
            assertEquals(1, RustCore.capabilities().version());
            RustContract.verify();
            long nanos = RustContract.million();
            row.put("calls", 1_000_000).put("pingNs", nanos).put("cycles", 10_000)
                    .put("live", RustCore.activeHandles());
            byte[] data = new byte[1024 * 1024];
            for (int i = 0; i < data.length; i++) data[i] = (byte)i;
            start = System.nanoTime();
            byte[] frame = RustBuffer.encode(data);
            long encoded = System.nanoTime();
            byte[] result = RustCore.decode(frame);
            long decoded = System.nanoTime();
            assertTrue(Arrays.equals(result, data));
            row.put("encodeNs", encoded - start).put("decodeJniNs", decoded - encoded)
                    .put("nativeEnd", Debug.getNativeHeapAllocatedSize());
        } else {
            assertEquals(0, RustCore.capabilities().features());
        }
        Bench.emit(row);
    }
}
