package top.bogey.touch_tool.perf;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.service.RuntimeBindings;
import top.bogey.touch_tool.service.TaskRunnable;

/** 同一 Release 轮换四组开关。建卡、建索引、校验和序列化都放在计时区外。 */
public class RuntimeCompareTest {
    private final boolean cache = RuntimeBindings.DYNAMIC_INPUT_CACHE;
    private final boolean index = RuntimeBindings.JAVA_RUNTIME_INDEX;

    @After public void restore() {
        RuntimeBindings.DYNAMIC_INPUT_CACHE = cache;
        RuntimeBindings.JAVA_RUNTIME_INDEX = index;
    }

    private static final class Fixture {
        final NumberAddAction card = RuntimeIndexBenchTest.addition();
        final Task task = new Task();
        final TaskRunnable run;
        final Pin output = card.getPins().get(2);
        final Pin last = card.getDynamicPins().get(99);
        final Pin source = new Pin(new PinDouble());
        final Variable variable = new Variable(new PinDouble(7));
        final String id = last.getId(), uid = last.getUid(), varId = variable.getId();

        Fixture() {
            task.addAction(card);
            source.directAddLink(last);
            Task parent = new Task();
            parent.addTask(task);
            for (int i = 0; i < 99; i++) parent.addVariable(new Variable(new PinDouble(i)));
            parent.addVariable(variable);
            run = Bench.context(task);
            assertSame(last, card.getPinByUid(uid));
        }

        // 每次真实计算输出针脚，校验所有输入和输出的累计值。
        long dynamic(int n) {
            long sum = 0;
            for (int i = 0; i < n; i++) sum += card.<PinDouble>getPinValue(run, output).doubleValue();
            return sum;
        }

        // 运行时重复查询大卡片、父级变量及已连线的目标。
        long lookup(int n) {
            long hits = 0;
            for (int i = 0; i < n; i++) {
                if (card.getPinById(id) == last) hits++;
                if (card.getPinByUid(uid) == last) hits++;
                if (task.upFindVariable(varId) == variable) hits++;
                if (run.resolveLink(source) == last) hits++;
            }
            return hits;
        }

        void batch(boolean dynamic, int round, int mask) throws Exception {
            int n = dynamic ? 1000 : 5000;
            long gc = Bench.art("gc-count"), bytes = Bench.art("bytes-allocated");
            long start = System.nanoTime();
            long result = dynamic ? dynamic(n) : lookup(n);
            long ns = System.nanoTime() - start;
            long allocated = Bench.art("bytes-allocated") - bytes;
            long collections = Bench.art("gc-count") - gc;
            assertTrue(bytes >= 0 && gc >= 0);
            assertEquals(n * (dynamic ? 5050L : 4L), result);
            Bench.emit(new JSONObject().put("kind", "compare").put("case", dynamic ? "dynamic" : "lookup")
                    .put("round", round).put("mask", mask).put("n", n).put("result", result)
                    .put("ns", ns).put("bytes", allocated).put("gc", collections)
                    .put("resources", Bench.resources()));
        }
    }

    @Test public void compare() throws Exception {
        Bench.require("compare");
        Bench.foreground(true);
        Bench.environment();
        Fixture sample = new Fixture();
        // 两个负载分组，避免上一批线性查找改变下一批纯计算的调频状态。
        // 四轮内各组在各位置各出现一次，且每种有序前后组合各出现一次。
        int[] order = {0, 1, 3, 2};
        for (boolean dynamic : new boolean[]{true, false}) {
            for (int round = -1; round < 30; round++) {
                for (int pos : order) {
                    int mask = (round + pos + 1) % 4;
                    RuntimeBindings.DYNAMIC_INPUT_CACHE = (mask & 1) != 0;
                    RuntimeBindings.JAVA_RUNTIME_INDEX = (mask & 2) != 0;
                    if (dynamic) assertEquals(505000L, sample.dynamic(100));
                    else assertEquals(400L, sample.lookup(100));
                    sample.batch(dynamic, round, mask);
                }
            }
        }
        sample.run.popStack();
    }
}
