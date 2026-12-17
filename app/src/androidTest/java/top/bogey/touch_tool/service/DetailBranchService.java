package top.bogey.touch_tool.service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.task.Task;

/** 在测试进程代替系统服务提交任务，沿用生产分支日志的挂载和收尾。 */
public final class DetailBranchService extends MainAccessibilityService implements AutoCloseable {
    private final ExecutorService pool = Executors.newFixedThreadPool(2);
    private final List<TaskRunnable> pending = new ArrayList<>();

    @Override public TaskRunnable runTask(Task task, StartAction start, ITaskListener listener, TaskRunnable parent) {
        TaskRunnable branch = new TaskRunnable(task, start);
        branch.setRoot(parent);
        branch.addListener(listener);
        branch.prepareBranchLog(parent);
        pending.add(branch);
        branch.setFuture(pool.submit(branch));
        return branch;
    }

    // 确认所有异步日志完成后再读取。
    @Override public void close() throws Exception {
        pool.shutdown();
        if (!pool.awaitTermination(10, TimeUnit.SECONDS)) {
            pool.shutdownNow();
            throw new AssertionError("分支未退出");
        }
        if (pending.size() != 2) throw new AssertionError("提交分支数异常 " + pending.size());
        for (TaskRunnable branch : pending) {
            if (!branch.isFinished() || branch.isStopped()) throw new AssertionError("分支未正常完成");
        }
    }
}
