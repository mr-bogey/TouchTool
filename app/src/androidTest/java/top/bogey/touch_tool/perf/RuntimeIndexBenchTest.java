package top.bogey.touch_tool.perf;

import static org.junit.Assert.*;

import android.os.SystemClock;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.util.List;

import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.RuntimeBindings;
import top.bogey.touch_tool.service.TaskRunnable;

/** R2 独立对照与固定计算负载。所有开关在测试结束恢复。 */
public class RuntimeIndexBenchTest {
    private final boolean cache = RuntimeBindings.DYNAMIC_INPUT_CACHE;
    private final boolean index = RuntimeBindings.JAVA_RUNTIME_INDEX;

    @After public void restore() {
        RuntimeBindings.DYNAMIC_INPUT_CACHE = cache;
        RuntimeBindings.JAVA_RUNTIME_INDEX = index;
    }

    // T05 同构的百输入加法卡，结果、固定输入、动态区间、添加按钮都走真实定义。
    static NumberAddAction addition() {
        NumberAddAction card = new NumberAddAction();
        for (int i = 2; i < 100; i++)
            card.addPin(card.getPins().size() - 1, new Pin(new PinDouble(), 0, false, true));
        List<Pin> inputs = card.getDynamicPins();
        for (int i = 0; i < inputs.size(); i++) inputs.get(i).setValue(new PinDouble(i + 1));
        return card;
    }

    private static long calculate(NumberAddAction card, TaskRunnable run, int count) {
        Pin result = card.getPins().get(2);
        long sum = 0;
        for (int i = 0; i < count; i++) sum += card.<PinDouble>getPinValue(run, result).doubleValue();
        assertEquals(count * 5050L, sum);
        return sum;
    }

    @Test public void steady() throws Exception {
        Bench.require("steady");
        Bench.foreground(true);
        Bench.environment();
        RuntimeBindings.DYNAMIC_INPUT_CACHE = RuntimeBindings.JAVA_RUNTIME_INDEX = true;
        NumberAddAction card = addition();
        Task task = new Task();
        task.addAction(card);
        TaskRunnable run = Bench.context(task);
        calculate(card, run, 10000);
        long start = SystemClock.elapsedRealtime(), sum = 0;
        for (int second = 0; second <= 1800; second++) {
            long target = start + second * 1000L;
            SystemClock.sleep(Math.max(0, target - SystemClock.elapsedRealtime()));
            if (second % 60 == 0) {
                long before = Bench.art("gc-count");
                Runtime.getRuntime().gc();
                SystemClock.sleep(150);
                long live = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
                assertTrue("未观测到回收", Bench.art("gc-count") > before);
                Bench.emit(Bench.resources().put("kind", "steady").put("targetSec", second)
                        .put("durationMs", SystemClock.elapsedRealtime() - start)
                        .put("calculations", second * 10000L).put("sum", sum).put("liveJavaBytes", live));
                assertEquals(second * 10000L * 5050, sum);
            }
            if (second < 1800) sum += calculate(card, run, 10000);
        }
        run.popStack();
    }
}
