package top.bogey.touch_tool.service;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.utils.AppLog;

// 进程被回收后由系统提供一次执行机会，不依赖应用内线程或打开界面。
public class A11yRecoveryJob extends JobService {
    static final int JOB_ID = 7311;
    private static final long INTERVAL_MS = TimeUnit.MINUTES.toMillis(15);
    private final Handler main = new Handler(Looper.getMainLooper());
    private JobParameters running;

    // 只在状态变化时登记或撤销；重复登记同一 ID 会推迟下次检查并打断当前任务。
    static void sync(Context context, boolean enabled) {
        try {
            JobScheduler scheduler = context.getSystemService(JobScheduler.class);
            if (scheduler == null) return;
            JobInfo current = scheduler.getPendingJob(JOB_ID);
            if (!enabled) {
                if (current != null) scheduler.cancel(JOB_ID);
                return;
            }
            if (current != null) return;
            JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(context, A11yRecoveryJob.class))
                    .setPeriodic(INTERVAL_MS)
                    .build();
            if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) {
                AppLog.e("无障碍服务", "系统未接受后台连接检查");
            }
        } catch (RuntimeException e) {
            AppLog.e("无障碍服务", "更新后台连接检查失败", e);
        }
    }

    // 冷启动时 Application 可能已发起恢复，等同一轮检查完成再归还执行时间。
    @Override
    public boolean onStartJob(JobParameters params) {
        CompletableFuture<Void> check = A11yServiceController.scheduleRestart(this);
        if (check.isDone()) return false;
        running = params;
        check.whenComplete((unused, error) -> main.post(() -> {
            if (running != params) return;
            running = null;
            jobFinished(params, false);
        }));
        return true;
    }

    // 系统中止后不再回调 jobFinished，下一轮仍由系统调度。
    @Override
    public boolean onStopJob(JobParameters params) {
        running = null;
        return false;
    }
}
