package top.bogey.touch_tool.perf;

import static org.junit.Assert.*;

import android.graphics.Rect;
import android.os.Debug;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import top.bogey.touch_tool.bean.pin.pin_objects.*;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.*;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.GsonUtil;

/** 同进程 AB/BA 对照，保留结果至计时结束，防止编译器消除分配。 */
public class CopyBenchTest {
    private static final int COUNT = 1000;
    private final PinBase[] results = new PinBase[COUNT];

    private static PinBase[] inputs() {
        PinPoint point = new PinPoint();
        point.setRatio(-0.375f, 1.625f);
        PinArea area = new PinArea(new Rect(-11, 20, 345, 810));
        area.setScreen(911);
        area.setAnchor(EAnchor.CENTER);
        return new PinBase[]{new PinInteger(-777), new PinLong(1L << 42), new PinFloat(-1.5f),
                new PinDouble(7), new PinBoolean(true), new PinString("R1 复制 <测试>"),
                new PinValueArea(23, -4), point, area};
    }

    @Test public void compare() throws Exception {
        Bench.require("copy");
        Bench.foreground(true);
        Bench.environment();
        boolean initial = PinBase.FAST_PIN_COPY;
        try {
            PinBase[] pins = inputs();
            for (boolean reset : new boolean[]{false, true}) {
                for (PinBase pin : pins) {
                    PinBase.FAST_PIN_COPY = false;
                    String expected = GsonUtil.toJson(reset ? pin.newCopy() : pin.copy());
                    for (int round = -1; round < 30; round++) {
                        for (int side = 0; side < 2; side++) {
                            boolean fast = ((round + side) & 1) == 1;
                            PinBase.FAST_PIN_COPY = fast;
                            long gc = Bench.art("gc-count");
                            long alloc = Bench.art("bytes-allocated");
                            long t = System.nanoTime();
                            for (int i = 0; i < COUNT; i++) results[i] = reset ? pin.newCopy() : pin.copy();
                            long elapsed = System.nanoTime() - t;
                            long bytes = Bench.art("bytes-allocated") - alloc;
                            long collections = Bench.art("gc-count") - gc;
                            for (int i = 0; i < COUNT; i++) {
                                assertNotSame(pin, results[i]);
                                assertSame(pin.getClass(), results[i].getClass());
                                if (i > 0) assertNotSame(results[i - 1], results[i]);
                            }
                            assertEquals(expected, GsonUtil.toJson(results[0]));
                            assertEquals(expected, GsonUtil.toJson(results[COUNT - 1]));
                            assertTrue(alloc >= 0 && bytes >= 0);
                            Bench.emit(new JSONObject().put("kind", "copy").put("case", pin.getClass().getSimpleName())
                                    .put("reset", reset).put("fast", fast).put("n", COUNT).put("round", round)
                                    .put("ns", elapsed).put("bytes", bytes).put("gc", collections));
                        }
                    }
                }
            }
            // 单独跟踪，不将插桩耗时混入正式数据。旧路径必须先证明跟踪器能检测到 Gson。
            for (boolean fast : new boolean[]{false, true}) trace(pins, fast);
            Bench.emit(Bench.resources().put("kind", "copy").put("case", "resources"));
        } finally {
            PinBase.FAST_PIN_COPY = initial;
        }
    }

    private void trace(PinBase[] pins, boolean fast) throws Exception {
        PinBase.FAST_PIN_COPY = fast;
        File file = new File(Bench.app.getCacheDir(), "r1-copy.trace");
        try {
            Debug.startMethodTracing(file.getAbsolutePath(), 8 * 1024 * 1024);
            try {
                for (int i = 0; i < pins.length; i++) {
                    results[i * 2] = pins[i].copy();
                    results[i * 2 + 1] = pins[i].newCopy();
                }
            } finally {
                Debug.stopMethodTracing();
            }
            String trace = new String(Files.readAllBytes(file.toPath()), StandardCharsets.ISO_8859_1);
            boolean gson = trace.contains("com/google/gson/Gson") || trace.contains("com.google.gson.Gson");
            boolean copier = trace.contains("FastPinCopy");
            Bench.emit(new JSONObject().put("kind", "copy").put("case", "trace").put("fast", fast)
                    .put("gson", gson).put("copier", copier).put("length", file.length())
                    .put("pinBase", trace.contains("PinBase")));
            assertTrue(trace.contains("PinBase"));
            assertEquals(fast, copier);
            assertEquals(!fast, gson);
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }
}
