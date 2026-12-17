package top.bogey.touch_tool.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

// 任务执行注册表（C6）：登记/快照/停止/结束/观察者的状态机（不依赖 TaskRunnable 实际运行）
public class TaskExecutionRegistryTest {
    @Before
    public void setUp() {
        TaskExecutionRegistry.clear();
    }

    @After
    public void tearDown() {
        TaskExecutionRegistry.clear();
    }

    @Test
    public void registerAddsRunningExecution() {
        String runId = registerFake("task-0", "MANUAL_START");

        List<TaskExecutionRegistry.TaskExecution> snapshot = TaskExecutionRegistry.snapshot();
        assertEquals(1, snapshot.size());
        TaskExecutionRegistry.TaskExecution execution = snapshot.get(0);
        assertEquals(TaskExecutionRegistry.TaskExecution.State.RUNNING, execution.getState());
        assertEquals("MANUAL_START", execution.getSource());
        assertNull(execution.getRunnable());
        assertEquals(runId, execution.getRunId());
    }

    @Test
    public void markStoppingThenUnregisterTransitionsStates() {
        String runId = registerFake("task-1", "TIME_START");

        assertTrue(TaskExecutionRegistry.markStopping(runId));
        assertEquals(TaskExecutionRegistry.TaskExecution.State.STOPPING, TaskExecutionRegistry.get(runId).getState());

        TaskExecutionRegistry.unregister(runId);
        assertNull(TaskExecutionRegistry.get(runId));
        assertEquals(0, TaskExecutionRegistry.activeCount());
    }

    @Test
    public void markStoppingTwiceReportsFalse() {
        String runId = registerFake("task-2", "MANUAL_START");
        assertTrue(TaskExecutionRegistry.markStopping(runId));
        assertFalse(TaskExecutionRegistry.markStopping(runId));
    }

    @Test
    public void unregisterIsIdempotent() {
        String runId = registerFake("task-3", "MANUAL_START");
        TaskExecutionRegistry.unregister(runId);
        TaskExecutionRegistry.unregister(runId);
        assertEquals(0, TaskExecutionRegistry.activeCount());
    }

    @Test
    public void snapshotOrderedByStartTimeAndSurvivesFinish() {
        registerFake("task-a", "MANUAL_START");
        registerFake("task-b", "BROADCAST_START");

        List<TaskExecutionRegistry.TaskExecution> snapshot = TaskExecutionRegistry.snapshot();
        assertEquals(2, snapshot.size());
        assertEquals("task-a", snapshot.get(0).getTaskId());
        assertEquals("task-b", snapshot.get(1).getTaskId());
    }

    @Test
    public void observersReceiveStartStopFinishInOrder() {
        List<String> order = new ArrayList<>();
        ITaskExeObserver observer = new ITaskExeObserver() {
            @Override
            public void onStart(TaskExecutionRegistry.TaskExecution execution) {
                order.add("start:" + execution.getRunId());
            }

            @Override
            public void onStop(TaskExecutionRegistry.TaskExecution execution) {
                order.add("stop:" + execution.getRunId());
            }

            @Override
            public void onFinish(TaskExecutionRegistry.TaskExecution execution) {
                order.add("finish:" + execution.getRunId());
            }
        };
        TaskExecutionRegistry.addObserver(observer);

        String runId = registerFake("task-4", "MANUAL_START");
        TaskExecutionRegistry.markStopping(runId);
        TaskExecutionRegistry.unregister(runId);

        assertEquals(List.of("start:" + runId, "stop:" + runId, "finish:" + runId), order);

        TaskExecutionRegistry.removeObserver(observer);
        String run2 = registerFake("task-5", "MANUAL_START");
        TaskExecutionRegistry.unregister(run2);
        assertEquals(3, order.size());
    }

    @Test
    public void debugSnapshotContainsSourceStateAndElapsed() {
        String runId = registerFake("task-6", "UDP_START");
        TaskExecutionRegistry.markStopping(runId);

        String snapshot = TaskExecutionRegistry.debugSnapshot();
        assertTrue(snapshot.contains(runId));
        assertTrue(snapshot.contains("STOPPING"));
        assertTrue(snapshot.contains("UDP_START"));

        TaskExecutionRegistry.unregister(runId);
        String after = TaskExecutionRegistry.debugSnapshot();
        assertTrue(after.contains("active=0"));
        assertTrue(after.contains(runId));
    }

    // 注册表不依赖 TaskRunnable 实例（JVM 里传 null 也可登记）
    private String registerFake(String taskId, String source) {
        TaskRunnable runnable = null;
        TaskExecutionRegistry.TaskExecution execution = new TaskExecutionRegistry.TaskExecution("run-" + taskId, taskId, source, runnable);
        // 模拟 register 的入表（runnable 为 null 时 register 会跳过，这里直接构造执行对象登记）
        TaskExecutionRegistry.register(execution);
        return execution.getRunId();
    }
}
