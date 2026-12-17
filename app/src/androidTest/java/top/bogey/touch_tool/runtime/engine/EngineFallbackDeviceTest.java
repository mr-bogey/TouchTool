package top.bogey.touch_tool.runtime.engine;

import org.junit.Test;

import java.util.EnumSet;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

public class EngineFallbackDeviceTest {
    // 仅关闭一个指令族，不影响其余任务。关闭上下文时轻量顺序计划改用 Java 根副本。
    @Test public void featureRollback() throws Exception {
        Bench.require("engine");
        Task chain = Bench.chain(2, false);
        Task loop = EngineComputeDeviceTest.program(1, 2, 1, new NumberAddAction());
        Task conditional = Bench.chain(0, false);
        IfConditionAction gate = new IfConditionAction();
        conditional.addAction(gate);
        ((ManualStartAction) conditional.getActions().get(0)).getExecutePin()
                .mutualAddLink(conditional, gate.getInPin());
        long baseline = RustCore.activeHandles();
        try {
            for (var disabled : EngineOptions.Feature.values()) {
                var enabled = EnumSet.allOf(EngineOptions.Feature.class);
                enabled.remove(disabled);
                EngineOptions.configure(enabled);
                boolean off = disabled == EngineOptions.Feature.RUST_DATA
                        || disabled == EngineOptions.Feature.RUST_COMPILER || disabled == EngineOptions.Feature.RUST_VM;
                boolean noContext = disabled == EngineOptions.Feature.RUST_CONTEXT;
                verify(chain, 2, off ? "JAVA" : "RUST_VM");
                verify(loop, 5, off ? "JAVA" : noContext || disabled == EngineOptions.Feature.RUST_COMPUTE
                        ? "JAVA_FALLBACK" : "RUST_COMPUTE");
                verify(conditional, 1, off ? "JAVA" : noContext || disabled == EngineOptions.Feature.RUST_COMPLEX_TASK
                        ? "JAVA_FALLBACK" : "RUST_FRAMES");
                if (off || disabled == EngineOptions.Feature.RUST_PLAN_CACHE) assertEquals(0, EngineOptions.cachedBytes());
            }
        } finally {
            EngineOptions.configure(false);
        }
        assertEquals(baseline, RustCore.activeHandles());
    }

    // 同一次启动只调用一次回调，所有路径都必须完成各自的工作量。
    private static void verify(Task task, int steps, String path) {
        ManualStartAction entry = (ManualStartAction) task.getActions().get(0);
        TaskRunnable run = new TaskRunnable(task, entry);
        run.setDebug(false);
        AtomicInteger calls = new AtomicInteger();
        task.execute(run, entry, ok -> {
            assertTrue(ok);
            calls.incrementAndGet();
        });
        assertEquals(1, calls.get());
        assertEquals(run.getExecutionFallback(), path, run.getExecutionPath());
        assertEquals(steps, run.getProgress());
    }

    // 即使已经请求 Rust，能力缺失也必须在首次业务前一次性转交完整 Java 路径。
    @Test public void unavailableAndDisabled() throws Exception {
        boolean enabled = RustCore.RUST_CORE;
        try {
            RustCore.RUST_CORE = false;
            Task task = Bench.chain(3, false);
            ManualStartAction entry = (ManualStartAction) task.getActions().get(0);
            for (boolean request : new boolean[]{true, false}) {
                EngineOptions.configure(request);
                var before = EngineDiagnostics.snapshot();
                TaskRunnable run = new TaskRunnable(task, entry);
                AtomicInteger calls = new AtomicInteger();
                task.execute(run, entry, success -> {
                    assertTrue(success);
                    calls.incrementAndGet();
                });
                assertEquals(1, calls.get());
                assertEquals(request ? "JAVA_FALLBACK" : "JAVA", run.getExecutionPath());
                assertEquals(!request, run.getExecutionFallback().isEmpty());
                assertEquals(3, run.getProgress());
                var after = EngineDiagnostics.snapshot();
                assertEquals(before.javaRuns() + 1, after.javaRuns());
                assertEquals(before.activeRuns(), after.activeRuns());
                assertEquals(before.fallbacks() + (request ? 1 : 0), after.fallbacks());
                assertEquals(before.nativeRuns(), after.nativeRuns());
                assertEquals(0, after.cachedBytes());
            }
        } finally {
            EngineOptions.configure(false);
            RustCore.RUST_CORE = enabled;
        }
    }
}
