package top.bogey.touch_tool.service.display;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Keep;

import java.io.File;

// su 拉起的常驻 root 助手：建屏/注入在 root 进程里执行，Binder 通过显式广播交给 App
@Keep
public final class RootDisplayServer {
    private static final String TAG = "RootDisplay";
    private static final long BROADCAST_INTERVAL_MS = 1000;
    private static final int BROADCAST_TIMES = 20;

    private RootDisplayServer() {
    }

    public static void main(String[] args) {
        if (args.length < 5) {
            System.out.println("args: nonce appUid appPid appPackage action");
            return;
        }
        String nonce = args[0];
        int appUid;
        int appPid;
        try {
            appUid = Integer.parseInt(args[1]);
            appPid = Integer.parseInt(args[2]);
        } catch (Throwable e) {
            System.out.println("bad args");
            return;
        }
        String appPackage = args[3];
        String action = args[4];

        try {
            org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("L");
            Looper.prepare();
            Context context = systemContext();
            if (context == null) {
                System.out.println("no context");
                return;
            }
            RootDisplayBinder binder = new RootDisplayBinder(context, appUid);
            Runtime.getRuntime().addShutdownHook(new Thread(binder::shutdown, "root-display-shutdown"));
            startBroadcast(context, action, appPackage, nonce, binder);
            startWatchdog(binder, appPid);
            Log.i(TAG, "root helper ready uid=" + android.os.Process.myUid() + " appPid=" + appPid);
            Looper.loop();
        } catch (Throwable e) {
            Log.e(TAG, "root helper failed", e);
            System.out.println("FAILED " + e);
        }
    }

    // app_process 里没有 App 的 Application，按系统进程拿 Context（已验证可建屏）
    private static Context systemContext() throws Exception {
        Class<?> activityThread = Class.forName("android.app.ActivityThread");
        Object thread = activityThread.getMethod("systemMain").invoke(null);
        Object context = activityThread.getMethod("getSystemContext").invoke(thread);
        return context instanceof Context ? (Context) context : null;
    }

    // Binder 走广播交付：App 不需要在 SELinux 里 find 自定义服务
    private static void startBroadcast(Context context, String action, String appPackage,
                                       String nonce, IBinder binder) {
        Thread thread = new Thread(() -> {
            for (int i = 0; i < BROADCAST_TIMES; i++) {
                try {
                    Bundle extras = new Bundle();
                    extras.putBinder(RootDisplayProtocol.EXTRA_BINDER, binder);
                    extras.putString(RootDisplayProtocol.EXTRA_NONCE, nonce);
                    Intent intent = new Intent(action);
                    intent.setPackage(appPackage);
                    intent.putExtras(extras);
                    context.sendBroadcast(intent);
                    Thread.sleep(BROADCAST_INTERVAL_MS);
                } catch (Throwable e) {
                    Log.w(TAG, "broadcast binder failed", e);
                    return;
                }
            }
        }, "root-display-broadcast");
        thread.setDaemon(true);
        thread.start();
    }

    // App 进程消失就释放屏并退出，避免 root 进程和虚拟屏泄漏
    private static void startWatchdog(RootDisplayBinder binder, int appPid) {
        Thread thread = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    return;
                }
                File process = new File("/proc/" + appPid);
                if (!process.exists()) {
                    Log.i(TAG, "app process gone, release all and exit");
                    binder.shutdown();
                    System.exit(0);
                }
            }
        }, "root-display-watchdog");
        thread.setDaemon(true);
        thread.start();
    }
}
