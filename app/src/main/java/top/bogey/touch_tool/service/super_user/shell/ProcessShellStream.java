package top.bogey.touch_tool.service.super_user.shell;

import android.os.Build;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.ProcessTreeUtil;

// 在应用进程里直接起的流式进程（root 通道用 su -c，shizuku 服务侧用 sh -c）
public class ProcessShellStream extends ShellStream {
    private final Process process;
    private final BufferedWriter stdin;
    private final ShellKiller killer;
    private final Listener listener;
    // root 通道拿不到 Process.pid（Android 的 Process 没有 pid），由命令自己把 pid 写进这个文件
    private final File pidFile;
    private final AtomicBoolean exited = new AtomicBoolean(false);
    private volatile int exitCode = -1;

    public ProcessShellStream(String[] command, String workDir, ShellKiller killer, File pidFile, Listener listener) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command);
        // stderr 单独读，不能合并，否则分不出错误输出
        builder.redirectErrorStream(false);
        if (workDir != null && !workDir.isEmpty()) builder.directory(new File(workDir));

        this.listener = listener;
        this.killer = killer;
        this.pidFile = pidFile;
        process = builder.start();
        stdin = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));

        startReader(process.getInputStream(), false);
        startReader(process.getErrorStream(), true);
        startWaiter();
    }

    private void startReader(InputStream inputStream, boolean error) {
        Thread thread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.length() > MAX_LINE_LENGTH) line = line.substring(0, MAX_LINE_LENGTH) + "…";
                    if (listener != null) listener.onLine(error, line);
                }
            } catch (Exception ignored) {
                // 进程被杀时管道会抛异常，属正常收场
            }
        }, error ? "tt-shell-err" : "tt-shell-out");
        thread.setDaemon(true);
        thread.start();
    }

    private void startWaiter() {
        Thread thread = new Thread(() -> {
            int code;
            try {
                code = process.waitFor();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                code = -1;
            }
            exitCode = code;
            if (exited.compareAndSet(false, true) && listener != null) listener.onExit(code);
        }, "tt-shell-wait");
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public boolean write(String text) {
        try {
            stdin.write(text == null ? "" : text);
            stdin.write("\n");
            stdin.flush();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public long getPid() {
        if (pidFile == null) return -1;
        try {
            if (!pidFile.exists()) return -1;
            byte[] buffer = new byte[64];
            int length;
            try (java.io.FileInputStream input = new java.io.FileInputStream(pidFile)) {
                length = input.read(buffer);
            }
            if (length <= 0) return -1;
            return Long.parseLong(new String(buffer, 0, length, StandardCharsets.UTF_8).trim());
        } catch (Exception e) {
            return -1;
        }
    }

    @Override
    public void kill() {
        // 先按 pid 清子孙进程（root/shell 身份的子进程应用杀不掉），再杀本体
        long pid = getPid();
        if (killer != null && pid > 0) {
            try {
                killer.kill(ProcessTreeUtil.buildKillScript((int) pid, false));
            } catch (Exception e) {
                AppLog.e(e);
            }
        }
        try {
            // destroyForcibly 从 API 26 起才有，低版本退回 destroy
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) process.destroyForcibly();
            else process.destroy();
        } catch (Throwable e) {
            try {
                process.destroy();
            } catch (Throwable ignored) {
            }
        }
        if (pidFile != null) {
            // pid 文件是临时产物，杀完就删
            //noinspection ResultOfMethodCallIgnored
            pidFile.delete();
        }
    }

    @Override
    public boolean waitFor(long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(timeoutMs, 0);
        while (System.currentTimeMillis() < deadline) {
            if (!isAlive()) return true;
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return !isAlive();
            }
        }
        return !isAlive();
    }

    @Override
    public boolean isAlive() {
        try {
            process.exitValue();
            return false;
        } catch (IllegalThreadStateException e) {
            return true;
        }
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }
}
