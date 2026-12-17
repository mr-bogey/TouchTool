package top.bogey.touch_tool.service.super_user.root;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Base64;

import androidx.annotation.Keep;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.service.display.DisplayBootstrap;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.IRootDisplayService;
import top.bogey.touch_tool.service.display.RootDisplayProtocol;
import top.bogey.touch_tool.service.display.RootDisplayServer;
import top.bogey.touch_tool.service.display.RootDisplayService;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.shell.CommandShellSession;
import top.bogey.touch_tool.service.super_user.shell.ProcessShellStream;
import top.bogey.touch_tool.service.super_user.shell.ShellStream;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;

public class RootSuperUser implements ISuperUser {
    // 常驻 root 显示助手等待 Binder 的时间；超时后 root 仍可用，只是虚拟屏不可用
    private static final int DISPLAY_HELPER_TIMEOUT_SECONDS = 5;

    // 串行建会话，退出只作废在途结果，不等待授权或命令探测。
    private final Object openLock = new Object();
    private final Object sessionLock = new Object();
    private volatile long sessionGeneration;
    private volatile CommandShellSession commandShellSession;

    private volatile RootDisplayService displayService;
    private java.lang.Process helperProcess;
    private BroadcastReceiver binderReceiver;
    private String helperNonce;
    private volatile CountDownLatch binderLatch = new CountDownLatch(0);

    @Keep
    public RootSuperUser() {

    }

    @Override
    public void init(BooleanResultCallback callback) {
        // 服务重连可能与蓝图首屏同时发生，建会话和等待显示助手都留在工作线程。
        long generation = sessionGeneration;
        Handler main = new Handler(Looper.getMainLooper());
        try {
            ThreadUtil.getExecutorService().execute(() -> {
                openRootSession(generation);
                if (generation == sessionGeneration && isValid()) startDisplayHelper();
                main.post(() -> callback.onResult(generation == sessionGeneration && isValid()));
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            main.post(() -> callback.onResult(false));
        }
    }

    @Override
    public void exit() {
        synchronized (sessionLock) {
            sessionGeneration++;
        }
        // 屏还在被任务/悬浮窗使用时保留显示助手：无障碍服务重启（HyperOS 会周期性重绑）
        // 不该把正在跑的虚拟屏一起带走，否则表现就是「屏用着用着突然没了」
        if (top.bogey.touch_tool.service.display.DisplaySessionPool.getInstance().hasLiveLease()) {
            AppLog.d("RootDisplay", "服务退出但虚拟屏仍在使用，保留显示助手");
        } else {
            stopDisplayHelper();
        }
        closeRootSession();
    }

    // 只关 root 命令会话，不动显示助手（显示助手不该被 Shell 指令的会话恢复顺带杀掉）
    private void closeRootSession() {
        CommandShellSession previous;
        synchronized (sessionLock) {
            previous = commandShellSession;
            commandShellSession = null;
        }
        if (previous != null) previous.close();
    }

    @Override
    public boolean isValid() {
        CommandShellSession session = commandShellSession;
        return session != null && session.isValid();
    }

    @Override
    public CmdResult runCommand(String cmd) {
        return runCommand(cmd, CommandShellSession.DEFAULT_TIMEOUT_SECONDS);
    }

    @Override
    public CmdResult runCommand(String cmd, int timeoutSeconds) {
        // 会话被超时清理或 su 进程退出后，这里顺手重开一次，调用方不用关心恢复
        if (!isValid()) openRootSession();
        CommandShellSession session = commandShellSession;
        return session == null ? null : session.runCommand(cmd, timeoutSeconds);
    }

    // Root 模式也提供显示能力：Binder 来自 su 拉起的常驻 app_process 助手
    @Override
    public RootDisplayService getDisplayService() {
        // 显示助手有自己的 Binder 死亡回调；root 命令会话超时不应连带让虚拟屏判定失效
        return displayService;
    }

    @Override
    public CmdResult connectBluetooth(String target, int timeoutSeconds) {
        return runConnectHelper(timeoutSeconds, "bt", encode(target), String.valueOf(timeoutSeconds));
    }

    @Override
    public CmdResult connectWifi(String ssid, String password, int securityIndex, int timeoutSeconds) {
        return runConnectHelper(timeoutSeconds, "wifi", encode(ssid), encode(password),
                String.valueOf(securityIndex), String.valueOf(timeoutSeconds));
    }

    // Root 连接跑在独立 app_process 辅助进程里：root 进程先降权到 shell，再走系统隐藏 Binder
    private CmdResult runConnectHelper(int timeoutSeconds, String... args) {
        if (!isValid()) return null;
        try {
            String codePath = MainApplication.getInstance().getPackageCodePath();
            // 命令会被 CommandShellSession 再包一层 sh -c '…'，这里不能出现单引号；
            // APK 路径和 Base64 参数都不含空格/引号，直接拼接即可
            StringBuilder command = new StringBuilder("CLASSPATH=")
                    .append(codePath)
                    .append(" /system/bin/app_process /system/bin ")
                    .append(RootConnectHelper.class.getName());
            for (String arg : args) {
                command.append(' ').append(arg);
            }
            CmdResult result = runCommand(command.toString(), Math.min(timeoutSeconds + 15, 90));
            if (result == null) return new CmdResult(false, "Root 通道无响应");
            String output = result.getOutput();
            if (output != null) {
                for (String line : output.split("\n")) {
                    if (line.startsWith("RESULT:OK:")) {
                        return new CmdResult(true, line.substring("RESULT:OK:".length()).trim());
                    }
                    if (line.startsWith("RESULT:ERR:")) {
                        return new CmdResult(false, line.substring("RESULT:ERR:".length()).trim());
                    }
                }
            }
            String detail = output == null || output.trim().isEmpty() ? "辅助进程没有返回结果" : output.trim();
            return new CmdResult(false, detail.length() > 300 ? detail.substring(0, 300) : detail);
        } catch (Throwable e) {
            AppLog.e(e);
            return new CmdResult(false, "Root 连接辅助进程异常：" + e);
        }
    }

    private String encode(String value) {
        if (value == null || value.isEmpty()) return "-";
        return Base64.encodeToString(value.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    @Override
    public ShellStream runStream(String cmd, ShellStream.Listener listener) {
        try {
            // 流式通道走独立 su 进程，stdout/stderr 天然分开；
            // Android 的 Process 没有 pid，让子 shell 自己把 $$ 写进临时文件供杀树用
            File pidFile = new File("/data/local/tmp", "tt_stream_" + System.nanoTime() + ".pid");
            String script = "echo $$ > " + pidFile.getAbsolutePath() + "; " + cmd;
            return new ProcessShellStream(new String[]{"su", "-c", script}, null, this::runDetachedScript, pidFile, listener);
        } catch (Exception e) {
            AppLog.e(e);
            return null;
        }
    }

    public void openRootSession() {
        openRootSession(sessionGeneration);
    }

    // 初始化与任务首次使用可能并发，只有探测成功且未退出的会话才能对外可见。
    private void openRootSession(long generation) {
        synchronized (openLock) {
            if (generation != sessionGeneration || isValid()) return;
            closeRootSession();
            CommandShellSession candidate = null;
            try {
                candidate = new CommandShellSession("su", this::runDetachedScript);
                CmdResult result = candidate.runCommand("echo root");
                if (result == null || !result.getResult()) return;
                synchronized (sessionLock) {
                    if (generation != sessionGeneration) return;
                    commandShellSession = candidate;
                    candidate = null;
                }
            } catch (Exception e) {
                AppLog.e(e);
            } finally {
                if (candidate != null) candidate.close();
            }
        }
    }

    // 超时清理走独立 su 进程：持久会话此刻正卡在挂起的命令上，不能再往里写
    private void runDetachedScript(String script) {
        try {
            ProcessBuilder builder = new ProcessBuilder("su", "-c", script);
            builder.redirectErrorStream(true);
            java.lang.Process process = builder.start();
            // 读完输出即代表脚本结束，避免残留僵尸进程
            byte[] buffer = new byte[1024];
            while (process.getInputStream().read(buffer) != -1) {
                // 丢弃输出
            }
        } catch (Exception e) {
            AppLog.e(e);
        }
    }

    // 常驻 root 显示助手 -------------------------------------------------------------

    private void startDisplayHelper() {
        synchronized (this) {
            if (displayService != null || !isValid()) return;
            // 上次助手没连上或已死：先清掉再重开
            stopDisplayHelper();
            Context context = MainApplication.getInstance();
            registerBinderReceiver(context);
            helperNonce = UUID.randomUUID().toString().replace("-", "");
            binderLatch = new CountDownLatch(1);
            // 清掉旧助手（版本升级/重复 init 可能留下多个 root app_process）
            try {
                commandShellSession.runCommand("pkill -f " + RootDisplayServer.class.getName(), 5);
            } catch (Throwable ignored) {
            }
            String command = "CLASSPATH=" + context.getPackageCodePath()
                    + " /system/bin/app_process /system/bin " + RootDisplayServer.class.getName()
                    + " " + helperNonce
                    + " " + android.os.Process.myUid()
                    + " " + android.os.Process.myPid()
                    + " " + context.getPackageName()
                    + " " + RootDisplayProtocol.ACTION;
            try {
                helperProcess = new ProcessBuilder("su", "-c", command)
                        .redirectErrorStream(true)
                        .start();
                ThreadUtil.execute(() -> readHelperOutput(helperProcess));
                boolean ready = binderLatch.await(DISPLAY_HELPER_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                AppLog.d("RootDisplay", ready ? "root 显示助手已连接" : "root 显示助手等待 Binder 超时");
            } catch (Throwable e) {
                AppLog.e("RootDisplay", "启动 root 显示助手失败", e);
            }
        }
    }

    private void registerBinderReceiver(Context context) {
        if (binderReceiver != null) return;
        binderReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context receiverContext, Intent intent) {
                try {
                    if (helperNonce == null
                            || !helperNonce.equals(intent.getStringExtra(RootDisplayProtocol.EXTRA_NONCE))) return;
                    Bundle extras = intent.getExtras();
                    IBinder binder = extras == null ? null : extras.getBinder(RootDisplayProtocol.EXTRA_BINDER);
                    if (binder == null || !binder.pingBinder()) return;
                    IRootDisplayService service = IRootDisplayService.Stub.asInterface(binder);
                    if (displayService != null) {
                        binderLatch.countDown();
                        return;
                    }
                    binder.linkToDeath(() -> {
                        displayService = null;
                        DisplaySession.invalidateAll();
                        DisplayBootstrap.onChannelLost();
                        AppLog.e("RootDisplay", "root 显示助手已断开");
                    }, 0);
                    displayService = new RootDisplayService(() -> service, cmd -> runCommand(cmd));
                    DisplayBootstrap.onChannelConnected(displayService);
                    binderLatch.countDown();
                } catch (Throwable e) {
                    AppLog.e("RootDisplay", "接收 root 显示助手失败", e);
                }
            }
        };
        IntentFilter filter = new IntentFilter(RootDisplayProtocol.ACTION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(binderReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            context.registerReceiver(binderReceiver, filter);
        }
    }

    private void readHelperOutput(java.lang.Process process) {
        if (process == null) return;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                AppLog.d("RootDisplay", line);
            }
        } catch (Throwable e) {
            AppLog.e("RootDisplay", "读取 root 助手输出失败", e);
        } finally {
            if (process == helperProcess) {
                displayService = null;
                DisplaySession.invalidateAll();
                DisplayBootstrap.onChannelLost();
            }
        }
    }

    private void stopDisplayHelper() {
        synchronized (this) {
            if (displayService != null) {
                try {
                    displayService.releaseAllDisplays();
                } catch (Throwable ignored) {
                }
            }
            displayService = null;
            DisplayBootstrap.onChannelLost();
            // su 进程销毁不一定带走 app_process 子进程：按类名显式清理一次
            try {
                if (commandShellSession != null && commandShellSession.isValid()) {
                    commandShellSession.runCommand("pkill -f " + RootDisplayServer.class.getName(), 5);
                }
            } catch (Throwable ignored) {
            }
            if (binderReceiver != null) {
                try {
                    MainApplication.getInstance().unregisterReceiver(binderReceiver);
                } catch (Throwable ignored) {
                }
                binderReceiver = null;
            }
            if (helperProcess != null) {
                try {
                    helperProcess.destroy();
                } catch (Throwable ignored) {
                }
                helperProcess = null;
            }
            helperNonce = null;
        }
    }
}
