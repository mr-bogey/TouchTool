package top.bogey.touch_tool.utils.event;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

// 任务生命周期事件（G4）：验证 STARTED/FINISHED 参数形态与「按 runId 订阅释放」的使用方式。
// TaskRunnable 依赖 Android 与任务存档，无法在 JVM 里直接跑，这里在总线层模拟发射方与订阅方。
public class TaskLifecycleEventTest {
    // 发射方契约：STARTED(taskId, runId)、FINISHED(taskId, runId, interrupted)，参数按此顺序
    @Test
    public void taskEventsCarryTaskIdAndRunId() {
        List<Object[]> started = new ArrayList<>();
        List<Object[]> finished = new ArrayList<>();
        EventEmitter emitter = new EventEmitter();
        emitter.on(EventBus.EVENT_TASK_STARTED, (event, args) -> started.add(args));
        emitter.on(EventBus.EVENT_TASK_FINISHED, (event, args) -> finished.add(args));

        emitter.emit(EventBus.EVENT_TASK_STARTED, "task-1", "task-1#7");
        emitter.emit(EventBus.EVENT_TASK_FINISHED, "task-1", "task-1#7", true);

        assertEquals(1, started.size());
        assertEquals("task-1", started.get(0)[0]);
        assertEquals("task-1#7", started.get(0)[1]);
        assertEquals(1, finished.size());
        assertEquals("task-1", finished.get(0)[0]);
        assertEquals("task-1#7", finished.get(0)[1]);
        assertEquals(Boolean.TRUE, finished.get(0)[2]);
    }

    // 订阅方契约（WebSocketConnectAction 的使用方式）：按 runId 过滤，
    // 并发运行的其它运行结束不触发本订阅，命中后摘除监听器
    @Test
    public void runIdScopedFinishSubscriptionReleasesOnce() {
        EventEmitter emitter = new EventEmitter();
        int[] released = {0};
        String runId = "task-a#1";
        // 监听器在自己的回调里摘除自己，用数组持有引用避开 lambda 自引用未初始化
        EventEmitter.Listener[] holder = new EventEmitter.Listener[1];
        holder[0] = (event, args) -> {
            if (args.length >= 2 && runId.equals(args[1])) {
                released[0]++;
                emitter.off(EventBus.EVENT_TASK_FINISHED, holder[0]);
            }
        };
        emitter.on(EventBus.EVENT_TASK_FINISHED, holder[0]);

        // 其它运行的结束不命中
        emitter.emit(EventBus.EVENT_TASK_FINISHED, "task-b", "task-b#1", false);
        assertEquals(0, released[0]);

        // 自己的运行结束：释放一次并摘除
        emitter.emit(EventBus.EVENT_TASK_FINISHED, "task-a", runId, true);
        assertEquals(1, released[0]);
        assertEquals(0, emitter.listenerCount(EventBus.EVENT_TASK_FINISHED));

        // 摘除后不再重复触发
        emitter.emit(EventBus.EVENT_TASK_FINISHED, "task-a", runId, true);
        assertEquals(1, released[0]);
    }

    // 事件顺序契约：STARTED 必然先于 FINISHED（同一运行）
    @Test
    public void startedBeforeFinishedInOrder() {
        EventEmitter emitter = new EventEmitter();
        List<String> order = new ArrayList<>();
        emitter.on(EventBus.EVENT_TASK_STARTED, (event, args) -> order.add("started"));
        emitter.on(EventBus.EVENT_TASK_FINISHED, (event, args) -> order.add("finished"));

        emitter.emit(EventBus.EVENT_TASK_STARTED, "t", "t#1");
        emitter.emit(EventBus.EVENT_TASK_FINISHED, "t", "t#1", false);

        assertEquals(List.of("started", "finished"), order);
    }

    // 无订阅者时 emit 只是快速空跑，不会抛异常（G6 的「空订阅快路径」基准依赖这一点）
    @Test
    public void emitWithoutListenersIsCheapAndSafe() {
        EventEmitter emitter = new EventEmitter();
        long start = System.nanoTime();
        for (int i = 0; i < 1000; i++) {
            emitter.emit(EventBus.EVENT_SENSOR_CHANGED, i, new float[]{1f}, 3);
        }
        long perCallNs = (System.nanoTime() - start) / 1000;
        // 宽松上限：无订阅时单次派发应在微秒级，这里只挡明显回退
        assertTrue("无订阅者 emit 过慢：" + perCallNs + "ns", perCallNs < 100_000);
        assertFalse(emitter.emit(EventBus.EVENT_SENSOR_CHANGED));
    }

    // 传感器事件（G6）：参数为（类型序号、float[] 通道值、精度），
    // 同一事件的多个订阅者各自按谓词过滤，互不影响
    @Test
    public void sensorEventsReachAllSubscribersWithOwnPredicates() {
        EventEmitter emitter = new EventEmitter();
        List<Float> lowThreshold = new ArrayList<>();
        List<Float> highThreshold = new ArrayList<>();
        emitter.on(EventBus.EVENT_SENSOR_CHANGED, (event, args) -> {
            if ((int) args[0] != 0) return;
            float[] values = (float[]) args[1];
            for (float value : values) {
                if (Math.abs(value) >= 10f) lowThreshold.add(value);
            }
        });
        emitter.on(EventBus.EVENT_SENSOR_CHANGED, (event, args) -> {
            if ((int) args[0] != 0) return;
            float[] values = (float[]) args[1];
            for (float value : values) {
                if (Math.abs(value) >= 100f) highThreshold.add(value);
            }
        });

        emitter.emit(EventBus.EVENT_SENSOR_CHANGED, 0, new float[]{25f}, 3);
        emitter.emit(EventBus.EVENT_SENSOR_CHANGED, 0, new float[]{999f}, 2);
        // 类型不符的事件被两个订阅者各自的谓词过滤掉
        emitter.emit(EventBus.EVENT_SENSOR_CHANGED, 1, new float[]{9999f}, 2);

        // 阈值 10 的订阅者两次都收到；阈值 100 的只有第二次收到
        assertEquals(List.of(25f, 999f), lowThreshold);
        assertEquals(List.of(999f), highThreshold);
    }
}
