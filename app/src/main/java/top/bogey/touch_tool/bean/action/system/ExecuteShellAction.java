package top.bogey.touch_tool.bean.action.system;

import com.google.gson.JsonObject;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.service.super_user.shell.CommandShellSession;
import top.bogey.touch_tool.service.super_user.shell.ShellStream;
import top.bogey.touch_tool.utils.event.EventBus;

public class ExecuteShellAction extends ExecuteAction {
    // 流式输出累积上限，与持久会话命令的截断上限一致
    private final static int MAX_OUTPUT_CHARS = 1024 * 1024;
    // 每次日志批量的行数上限，聊天式输出不会把日志刷爆
    private final static int MAX_BATCH_LINES = 50;

    private final transient Pin cmdPin = new Pin(new PinString(), R.string.execute_shell_action_cmd);
    private final transient Pin timeoutPin = new Pin(new PinInteger(CommandShellSession.DEFAULT_TIMEOUT_SECONDS), R.string.execute_shell_action_timeout, false, false, true);
    private final transient Pin streamPin = new Pin(new PinBoolean(false), R.string.execute_shell_action_stream, false, false, true);
    private final transient Pin outputPin = new Pin(new PinString(), R.string.execute_shell_action_output, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.execute_shell_action_else, true);

    public ExecuteShellAction() {
        super(ActionType.SHELL);
        addPins(cmdPin, timeoutPin, streamPin, outputPin, elsePin);
    }

    public ExecuteShellAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(cmdPin, timeoutPin, streamPin, outputPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinObject cmd = getPinValue(runnable, cmdPin);
        PinInteger timeout = getPinValue(runnable, timeoutPin);
        PinBoolean stream = getPinValue(runnable, streamPin);

        ISuperUser superUser = SuperUser.getInstance();
        if (!superUser.isValid()) {
            superUser.init(result -> {
            });
            executeNext(runnable, elsePin);
            return;
        }

        String command = cmd.toString();
        // 流式输出：stdout/stderr 分开，按行实时写任务日志；普通模式仍是整条命令一次性返回
        CmdResult cmdResult = stream.getValue()
                ? runStream(runnable, superUser, command, timeout.intValue())
                : superUser.runCommand(command, timeout.intValue());

        if (cmdResult != null) {
            outputPin.getValue(PinString.class).setValue(cmdResult.getOutput());
        }
        if (cmdResult != null && cmdResult.getResult()) {
            executeNext(runnable, outPin);
        } else {
            executeNext(runnable, elsePin);
        }
    }

    // 流式执行：轮询管道队列，按批写日志并累积输出；超时或任务停止时强杀进程树
    private CmdResult runStream(TaskRunnable runnable, ISuperUser superUser, String command, int timeoutSeconds) {
        OutputBuffer output = new OutputBuffer();
        Queue<String> lines = new ConcurrentLinkedQueue<>();
        String streamId = String.valueOf(System.identityHashCode(runnable));

        ShellStream process = superUser.runStream(command, new ShellStream.Listener() {
            @Override
            public void onLine(boolean error, String line) {
                lines.add((error ? "[ERR] " : "") + line);
                EventBus.emit(EventBus.EVENT_SHELL_OUTPUT, streamId, error, line);
            }

            @Override
            public void onExit(int exitCode) {
                EventBus.emit(EventBus.EVENT_SHELL_EXIT, streamId, exitCode);
            }
        });
        if (process == null) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.execute_shell_action_stream_unsupported));
            return null;
        }

        long timeoutMs = Math.max(timeoutSeconds, 0) * 1000L;
        long deadline = System.currentTimeMillis() + timeoutMs;
        boolean timedOut = false;

        while (true) {
            drainLines(runnable, lines, output);
            if (runnable.isCurrentInterrupt()) {
                process.kill();
                return new CmdResult(false, output.finish());
            }
            if (!process.isAlive()) break;
            if (System.currentTimeMillis() >= deadline) {
                timedOut = true;
                process.kill();
                break;
            }
            runnable.sleep(100);
        }

        // 收尾：给读线程留一点时间把管道里的残留行推完
        process.waitFor(500);
        drainLines(runnable, lines, output);

        if (timedOut) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.execute_shell_action_timeout_error, timeoutSeconds));
            return new CmdResult(false, output.finish());
        }
        return new CmdResult(process.getExitCode() == 0, output.finish());
    }

    // 把队列里的行按批写进任务日志与输出
    private void drainLines(TaskRunnable runnable, Queue<String> lines, OutputBuffer output) {
        StringBuilder batch = new StringBuilder();
        int count = 0;
        String line;
        while ((line = lines.poll()) != null) {
            output.append(line);
            if (count > 0) batch.append('\n');
            batch.append(line);
            count++;
            if (count >= MAX_BATCH_LINES) break;
        }
        if (count > 0) runnable.addLog(batch.toString());
    }

    // 流式输出的累积缓冲：超过上限后只标记截断，不再增长
    private static class OutputBuffer {
        private final StringBuilder text = new StringBuilder();
        private boolean truncated = false;

        void append(String line) {
            if (text.length() >= MAX_OUTPUT_CHARS) {
                truncated = true;
                return;
            }
            int remain = MAX_OUTPUT_CHARS - text.length();
            if (line.length() <= remain) {
                text.append(line).append('\n');
            } else {
                text.append(line, 0, remain);
                truncated = true;
            }
        }

        String finish() {
            if (!truncated) return text.toString().trim();
            return text.toString().trim() + "\n[输出已截断]";
        }
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        if (!SuperUser.getInstance().isValid()) {
            result.addResult(ActionCheckResult.ResultType.ERROR, R.string.check_need_super_user_error);
        }
    }
}
