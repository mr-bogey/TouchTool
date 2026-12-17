package top.bogey.touch_tool.service.super_user.shizuku;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;

import androidx.annotation.Keep;

import java.util.concurrent.atomic.AtomicReference;

import rikka.shizuku.Shizuku;
import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.display.DisplayBootstrap;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.service.display.ShizukuDisplayService;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.shell.ShellStream;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;

public class ShizukuSuperUser implements ISuperUser {
    private final static int SHIZUKU_CODE = 16777114;
    private final static String SHIZUKU_SUFFIX = "UserService";

    private volatile IShizukuService shizukuService = null;
    private Shizuku.UserServiceArgs ARGS;
    // 当前 APK 的 versionCode：与运行中的 UserService 版本不一致时强制换新服务
    private int versionCode = -1;

    // 显示能力通道：只在已绑定 UserService 时可用，内部每次取当前服务引用
    private final IDisplayService displayService = new ShizukuDisplayService(() -> shizukuService);

    private BooleanResultCallback callback;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private int rebindAttempt = 0;
    private boolean rebindScheduled = false;

    private final ServiceConnection USER_SERVICE_CONNECTION = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            // 强制重绑时可能先收到旧服务的死 binder，忽略它，等新服务回调
            if (service == null || !service.pingBinder()) {
                AppLog.d("Shizuku", "忽略已失效的 UserService binder");
                return;
            }
            shizukuService = IShizukuService.Stub.asInterface(service);
            rebindAttempt = 0;
            rebindScheduled = false;
            AppLog.d("Shizuku", "UserService 已连接");
            // App 进程重启后 UserService 可能仍持有上一次的虚拟屏：连上就在后台对账清理，
            // 不阻塞主线程；任务建屏前也会再兜一次 ensureClean
            DisplayBootstrap.onChannelConnected(displayService);
            if (callback != null) callback.onResult(true);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            shizukuService = null;
            // 屏随服务进程一起失效：只给会话打失效标记，不在回调里做 Binder 释放
            DisplaySession.invalidateAll();
            DisplayBootstrap.onChannelLost();
            scheduleRebind();
        }
    };

    // 特权通道持久化：UserService 被系统/ROM 杀掉后自动重连，按 1s/2s/4s… 退避（封顶 30s）
    private void scheduleRebind() {
        if (rebindScheduled) return;
        if (SettingSaver.PERMISSION_SUPER_USER.get() != 1) return;
        if (!existShizuku()) return;
        rebindScheduled = true;
        int delay = Math.min(1000 << Math.min(rebindAttempt, 5), 30_000);
        AppLog.d("Shizuku", "UserService 断开，" + delay + "ms 后重连");
        mainHandler.postDelayed(() -> {
            rebindScheduled = false;
            if (shizukuService != null) return;
            if (SettingSaver.PERMISSION_SUPER_USER.get() != 1) return;
            if (!existShizuku()) return;
            rebindAttempt++;
            try {
                if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    bindShizukuService();
                } else {
                    AppLog.e("Shizuku", "重连跳过：Shizuku 权限已被撤销");
                }
            } catch (Throwable e) {
                AppLog.e("Shizuku", "UserService 重连失败", e);
                scheduleRebind();
            }
        }, delay);
    }

    @Keep
    public ShizukuSuperUser() {
        Context context = MainApplication.getInstance();
        PackageManager packageManager = context.getPackageManager();
        try {
            PackageInfo packageInfo = packageManager.getPackageInfo(context.getPackageName(), 0);
            versionCode = packageInfo.versionCode;
            ARGS = new Shizuku.UserServiceArgs(new ComponentName(context.getPackageName(), ShizukuService.class.getName()))
                    .processNameSuffix(SHIZUKU_SUFFIX)
                    .debuggable(!AppUtil.isRelease(context))
                    .version(packageInfo.versionCode);
        } catch (PackageManager.NameNotFoundException e) {
            AppLog.e(e);
        }
    }

    @Override
    public void init(BooleanResultCallback callback) {
        if (isValid()) {
            callback.onResult(true);
        } else if (!existShizuku()) {
            // Shizuku 没运行时要明确回报失败，否则调用方一直等不到回调
            callback.onResult(false);
        } else {
            requestShizukuPermission(result -> {
                if (result) {
                    this.callback = callback;
                    bindShizukuService();
                } else {
                    callback.onResult(false);
                }
            });
        }
    }

    @Override
    public void exit() {
        rebindScheduled = false;
        mainHandler.removeCallbacksAndMessages(null);
        if (existShizuku()) {
            try {
                Shizuku.unbindUserService(ARGS, USER_SERVICE_CONNECTION, true);
            } catch (Exception ignored) {
            }
        }
        shizukuService = null;
        DisplayBootstrap.onChannelLost();
    }

    @Override
    public boolean isValid() {
        IShizukuService service = shizukuService;
        return service != null && service.asBinder().isBinderAlive();
    }

    @Override
    public IDisplayService getDisplayService() {
        return isValid() ? displayService : null;
    }

    @Override
    public CmdResult runCommand(String cmd) {
        if (shizukuService != null) {
            try {
                return shizukuService.runCommand(cmd);
            } catch (RemoteException e) {
                throw new RuntimeException(e);
            }
        }
        return null;
    }

    @Override
    public CmdResult runCommand(String cmd, int timeoutSeconds) {
        if (shizukuService != null) {
            try {
                return shizukuService.runCommandWithTimeout(cmd, timeoutSeconds);
            } catch (RemoteException e) {
                throw new RuntimeException(e);
            }
        }
        return null;
    }

    @Override
    public CmdResult connectBluetooth(String target, int timeoutSeconds) {
        if (shizukuService == null) return null;
        try {
            return shizukuService.connectBluetooth(target, timeoutSeconds);
        } catch (RemoteException e) {
            AppLog.e(e);
            return new CmdResult(false, "Shizuku 服务连接中断");
        }
    }

    @Override
    public CmdResult connectWifi(String ssid, String password, int securityIndex, int timeoutSeconds) {
        if (shizukuService == null) return null;
        try {
            return shizukuService.connectWifi(ssid, password, securityIndex, timeoutSeconds);
        } catch (RemoteException e) {
            AppLog.e(e);
            return new CmdResult(false, "Shizuku 服务连接中断");
        }
    }

    @Override
    public ShellStream runStream(String cmd, ShellStream.Listener listener) {
        if (shizukuService == null) return null;

        // 流式输出由服务进程推回，客户端只保留 id 与结束标记
        RemoteShellStream stream = new RemoteShellStream(listener);
        IStreamCallback.Stub callback = new IStreamCallback.Stub() {
            @Override
            public void onLine(boolean error, String line) {
                if (listener != null) listener.onLine(error, line);
            }

            @Override
            public void onExit(int exitCode) {
                stream.setExitCode(exitCode);
                if (listener != null) listener.onExit(exitCode);
            }
        };

        try {
            stream.id = shizukuService.startStream(cmd, callback);
            stream.service = shizukuService;
        } catch (RemoteException e) {
            AppLog.e(e);
            return null;
        }
        if (stream.id < 0) return null;
        return stream;
    }

    // 服务侧流式进程的客户端句柄：只能停止/写 stdin，pid 拿不到
    private static class RemoteShellStream extends ShellStream {
        private IShizukuService service;
        private int id = -1;
        private final Listener listener;
        private volatile int exitCode = -1;

        RemoteShellStream(Listener listener) {
            this.listener = listener;
        }

        void setExitCode(int code) {
            exitCode = code;
        }

        @Override
        public boolean write(String text) {
            if (service == null || id < 0) return false;
            try {
                return service.writeStream(id, text == null ? "" : text);
            } catch (RemoteException e) {
                return false;
            }
        }

        @Override
        public long getPid() {
            return -1;
        }

        @Override
        public void kill() {
            if (service == null || id < 0) return;
            try {
                service.stopStream(id);
            } catch (RemoteException e) {
                AppLog.e(e);
            }
        }

        @Override
        public boolean waitFor(long timeoutMs) {
            long deadline = System.currentTimeMillis() + Math.max(timeoutMs, 0);
            while (System.currentTimeMillis() < deadline) {
                if (exitCode >= 0) return true;
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return exitCode >= 0;
                }
            }
            return exitCode >= 0;
        }

        @Override
        public boolean isAlive() {
            return exitCode < 0;
        }

        @Override
        public int getExitCode() {
            return exitCode;
        }
    }

    private void bindShizukuService() {
        if (shizukuService != null || ARGS == null) return;
        if (Shizuku.getVersion() < 12) {
            Shizuku.bindUserService(ARGS, USER_SERVICE_CONNECTION);
            return;
        }
        // 方案 2.7 的版本缓存坑：运行中的 UserService 可能是旧 APK 的代码（versionCode 不变时尤其明显），
        // 版本不一致就先移除旧服务再重绑，强制用当前 APK 重新拉起
        int runningVersion = -1;
        try {
            runningVersion = Shizuku.peekUserService(ARGS, USER_SERVICE_CONNECTION);
        } catch (Throwable e) {
            AppLog.e("Shizuku", "读取 UserService 版本失败", e);
        }
        if (runningVersion != -1 && versionCode > 0 && runningVersion != versionCode) {
            AppLog.d("Shizuku", "UserService 版本不一致（运行中 " + runningVersion + "，当前 " + versionCode + "），强制重绑");
            try {
                Shizuku.unbindUserService(ARGS, USER_SERVICE_CONNECTION, true);
            } catch (Throwable e) {
                AppLog.e("Shizuku", "解绑旧 UserService 失败", e);
            }
            // 旧服务需要先退出（remove=true 会杀进程），稍等再绑，避免复用正在移除的记录
            ThreadUtil.execute(() -> {
                try {
                    Thread.sleep(800);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                try {
                    Shizuku.bindUserService(ARGS, USER_SERVICE_CONNECTION);
                } catch (Throwable e) {
                    AppLog.e("Shizuku", "重绑 UserService 失败", e);
                }
            });
            return;
        }
        Shizuku.bindUserService(ARGS, USER_SERVICE_CONNECTION);
    }

    private void requestShizukuPermission(BooleanResultCallback callback) {
        if (!isValid()) {
            AtomicReference<Shizuku.OnRequestPermissionResultListener> listener = new AtomicReference<>();
            listener.set((requestCode, grantResult) -> {
                Shizuku.removeRequestPermissionResultListener(listener.get());
                callback.onResult(grantResult == PackageManager.PERMISSION_GRANTED);
            });
            Shizuku.addRequestPermissionResultListener(listener.get());
            Shizuku.requestPermission(SHIZUKU_CODE);
        }
    }

    public static boolean existShizuku() {
        return Shizuku.pingBinder();
    }
}
