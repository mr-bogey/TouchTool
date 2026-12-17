package top.bogey.touch_tool.runtime.engine;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

public class DelayContextDeviceTest {
    private static final class Probe extends TaskRunnable {
        final List<String> events = new ArrayList<>();

        Probe(Task task) { super(task, (ManualStartAction) task.getActions().get(0)); }
        @Override public void addDebugLog(Action action, int option) { events.add(action.getId() + "/" + option); }
        @Override public void sleep(long time) { events.add("wait " + time); }
    }

    // 新旧上下文使用同一份业务输入。每个实例的可写对象、链接和状态必须独立。
    @Test public void isolatedAndCompatible() throws Exception {
        Task task = Bench.chain(5, false);
        task.addTag("one");
        Probe legacy = new Probe(task), run = new Probe(task);
        String entry = run.getStartAction().getId();
        DelayGraph graph = DelayGraph.inspect(task, entry);
        DelayContext ctx = DelayContext.prepare(run, task, graph, true);
        task.execute(legacy, legacy.getStartAction(), success -> legacy.events.add("start " + success));
        assertEquals(task.getCreateTime(), ctx.task.getCreateTime());
        assertEquals(task.getTags(), ctx.task.getTags());
        ctx.task.addTag("two");
        assertEquals(1, task.getTags().size());
        assertTrue(TaskSnapshot.capture(task.copy()).sameProgram(TaskSnapshot.capture(ctx.task)));
        DelayAction source = (DelayAction) task.getActions().get(2);
        DelayAction action = (DelayAction) ctx.task.getActions().get(2);
        assertNotSame(source.getDelay().getValue(), action.getDelay().getValue());
        assertNotSame(source.getOutPin().getLinks(), action.getOutPin().getLinks());
        source.getOutPin().clearLinks(task);
        source.getDelay().getValue(PinValueArea.class).setMax(8);
        assertTrue(action.getOutPin().isLinked());
        assertEquals(0, action.getDelay().getValue(PinValueArea.class).packedEndpoints());
        run.getStartAction().getPins().get(2).setValue(new PinBoolean(true));
        ctx.begin(success -> run.events.add("start " + success));
        DelayDispatch dispatch = graph.bind(ctx);
        dispatch.accept(DelayDispatch.Kind.END, -1, 0, 5, 7, ctx.budget());
        assertEquals(legacy.events, run.events);
        assertEquals(5, run.getProgress());
        assertFalse(run.isStopped());
    }

    // 停止条件触发的当步仍执行，之后不再取下一个动作。
    @Test public void stopAtFirstAction() throws Exception {
        Task task = Bench.chain(3, false);
        Probe run = new Probe(task);
        run.getStartAction().getPins().get(2).setValue(new PinBoolean(true));
        DelayGraph graph = DelayGraph.inspect(task, run.getStartAction().getId());
        DelayContext ctx = DelayContext.prepare(run, task, graph, true);
        ctx.begin(success -> assertTrue(success));
        DelayDispatch dispatch = graph.bind(ctx);
        run.addListener(new ITaskListener() { });
        assertEquals(1, ctx.budget());
        dispatch.accept(DelayDispatch.Kind.YIELD, 1, 0, 1, 2, ctx.budget());
        assertTrue(dispatch.closed());
        assertTrue(run.isStopped());
        assertEquals(1, run.getProgress());
        assertEquals(1, dispatch.steps());
        assertEquals("wait 0", run.events.get(3));
    }

    // 非线程池入口没有 Future，停止后仍须按等待分片主动退出。
    @Test public void stopDuringDelayWithoutFuture() throws Exception {
        Task task = Bench.chain(1, false);
        TaskRunnable run = new TaskRunnable(task, (ManualStartAction) task.getActions().get(0));
        CountDownLatch entered = new CountDownLatch(1);
        Thread worker = new Thread(() -> {
            entered.countDown();
            run.sleep(60000);
        });
        worker.start();
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            run.stop();
            worker.join(2000);
            assertFalse(worker.isAlive());
        } finally {
            worker.interrupt();
            worker.join(2000);
        }
    }
}
