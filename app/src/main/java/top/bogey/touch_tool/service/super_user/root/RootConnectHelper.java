package top.bogey.touch_tool.service.super_user.root;

import android.util.Base64;

import java.nio.charset.StandardCharsets;

import top.bogey.touch_tool.service.super_user.CmdResult;

/**
 * Root 连接辅助进程入口：由 RootSuperUser 通过 su + app_process 启动。
 * 参数全部用 Base64 传，避免设备名/SSID/密码里的空格和引号破坏 shell 命令。
 */
public class RootConnectHelper {
    public static void main(String[] args) {
        try {
            RootBinderConnector.dropToShell();
            if (args.length < 2) {
                print(false, "参数不足");
                return;
            }
            String mode = args[0];
            CmdResult result;
            if ("bt".equals(mode) && args.length >= 3) {
                String target = decode(args[1]);
                int timeout = parseInt(args[2], 15);
                result = RootBinderConnector.connectBluetooth(target, timeout);
            } else if ("wifi".equals(mode) && args.length >= 5) {
                String ssid = decode(args[1]);
                String password = decode(args[2]);
                int security = parseInt(args[3], 1);
                int timeout = parseInt(args[4], 20);
                result = RootBinderConnector.connectWifi(ssid, password, security, timeout);
            } else {
                result = new CmdResult(false, "未知连接类型");
            }
            print(result.getResult(), result.getOutput());
        } catch (Throwable e) {
            print(false, "辅助进程异常：" + e);
        }
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static String decode(String value) {
        if ("-".equals(value)) return "";
        try {
            return new String(Base64.decode(value, Base64.NO_WRAP), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static void print(boolean ok, String message) {
        String text = message == null ? "" : message.replace('\n', ' ').replace('\r', ' ');
        System.out.println("RESULT:" + (ok ? "OK:" : "ERR:") + text);
        System.out.flush();
        System.exit(0);
    }
}
