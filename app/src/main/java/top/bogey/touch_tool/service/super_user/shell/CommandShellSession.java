package top.bogey.touch_tool.service.super_user.shell;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.ProcessTreeUtil;

public class CommandShellSession extends ShellSession {
    // 单条命令输出上限：日志/进程列表这类命令可能瞬间刷出几十 MB，不能无限堆进 StringBuilder
    private final static int MAX_OUTPUT_CHARS = 1024 * 1024;
    // 默认超时：命令挂起时必须让任务线程拿到失败结果，不能无限等待
    public final static int DEFAULT_TIMEOUT_SECONDS = 30;

    // 超时后执行杀进程脚本的独立通道
    private final ShellKiller killer;
    // 子命令能否用 setsid 单独成组：能成组就可以按组一次性杀掉
    private boolean setsidSupported = false;
    private boolean probed = false;
    // 会话被超时作废后不再复用，调用方需要重开
    private volatile boolean broken = false;

    public CommandShellSession(String cmd, ShellKiller killer) throws Exception {
        super(cmd);
        this.killer = killer;
    }

    public CmdResult runCommand(String cmd) {
        return runCommand(cmd, DEFAULT_TIMEOUT_SECONDS);
    }

    public synchronized CmdResult runCommand(String cmd, int timeoutSeconds) {
        if (broken || !isAlive()) {
            broken = true;
            return new CmdResult(false, "命令通道已失效");
        }

        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        // 子命令独立进程组 + 重定向 stdin：既方便超时整组清理，也避免子命令抢走会话输入
        String prefix = (supportSetsid() ? "setsid sh -c '" : "sh -c '") + escape(cmd) + "'";

        try {
            writeLine("export __TT_MARK=" + id);
            writeLine(prefix + " </dev/null &");
            // 记下子进程 pid 后再 wait；$? 紧跟 wait 取子进程退出码
            writeLine("__tt_pid=$!; echo __TT_PID:" + id + ":$__tt_pid; wait $__tt_pid; __tt_rc=$?; unset __TT_MARK; echo __TT_EXIT:" + id + ":$__tt_rc");
        } catch (Exception e) {
            AppLog.e(e);
            broken = true;
            return new CmdResult(false, e.getMessage());
        }

        // 输出在独立线程读取，主线程按超时等待
        AtomicInteger childPid = new AtomicInteger(-1);
        CompletableFuture<CmdResult> future = new CompletableFuture<>();
        Thread reader = new Thread(() -> readResult(id, childPid, future), "tt-shell-reader");
        reader.setDaemon(true);
        reader.start();

        try {
            return future.get(Math.max(timeoutSeconds, 1), TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            int pid = childPid.get();
            AppLog.e("Shell", "命令超时（" + timeoutSeconds + " 秒），开始清理进程树，pid = " + pid);
            // 先杀树再做废会话：杀树要走独立通道，会话这时已经不可用
            if (pid > 0 && killer != null) killer.kill(ProcessTreeUtil.buildKillScript(pid, setsidSupported));
            broken = true;
            close();
            return new CmdResult(false, "命令执行超时（" + timeoutSeconds + " 秒），已结束进程树");
        } catch (Exception e) {
            AppLog.e(e);
            broken = true;
            close();
            return new CmdResult(false, e.getMessage());
        }
    }

    // 读取命令输出直到本命令的退出标记
    private void readResult(String id, AtomicInteger childPid, CompletableFuture<CmdResult> future) {
        StringBuilder output = new StringBuilder();
        boolean truncated = false;
        try {
            String line;
            while ((line = outputReader.readLine()) != null) {
                // 标记带本次命令 id，避免命令自身输出里出现同名前缀时误判
                if (line.startsWith("__TT_PID:" + id + ":")) {
                    try {
                        childPid.set(Integer.parseInt(line.substring(("__TT_PID:" + id + ":").length())));
                    } catch (NumberFormatException ignored) {
                    }
                    continue;
                }
                if (line.startsWith("__TT_EXIT:" + id + ":")) {
                    int exitCode = Integer.parseInt(line.substring(("__TT_EXIT:" + id + ":").length()));
                    future.complete(new CmdResult(exitCode == 0, truncated ? output + "\n[输出已截断]" : output.toString().trim()));
                    return;
                }
                if (output.length() < MAX_OUTPUT_CHARS) {
                    int remain = MAX_OUTPUT_CHARS - output.length();
                    if (line.length() <= remain) {
                        output.append(line);
                    } else {
                        output.append(line, 0, remain);
                        truncated = true;
                    }
                    if (output.length() < MAX_OUTPUT_CHARS) output.append('\n');
                } else {
                    truncated = true;
                }
            }
            future.complete(new CmdResult(false, ""));
        } catch (Exception e) {
            future.complete(new CmdResult(false, e.getMessage() == null ? "" : e.getMessage()));
        }
    }

    // 单引号转义，保证命令原样交给子 shell
    private static String escape(String cmd) {
        return cmd.replace("'", "'\\''");
    }

    // 探测 setsid 是否可用（一次会话只探一次）
    private boolean supportSetsid() {
        if (probed) return setsidSupported;
        probed = true;
        try {
            writeLine("command -v setsid >/dev/null 2>&1 && echo __TT_SETSID:1 || echo __TT_SETSID:0");
            String line;
            while ((line = outputReader.readLine()) != null) {
                if (line.startsWith("__TT_SETSID:")) {
                    setsidSupported = line.endsWith(":1");
                    break;
                }
            }
        } catch (Exception e) {
            AppLog.e(e);
        }
        return setsidSupported;
    }

    // 会话是否仍可复用
    public boolean isValid() {
        return !broken && isAlive();
    }
}
