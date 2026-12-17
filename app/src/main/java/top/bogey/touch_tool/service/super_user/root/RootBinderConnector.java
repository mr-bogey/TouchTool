package top.bogey.touch_tool.service.super_user.root;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.os.Binder;
import android.os.IBinder;
import android.os.Process;
import android.util.Log;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import top.bogey.touch_tool.service.super_user.CmdResult;

/**
 * Root 通道连接实现：在 app_process 辅助进程里直接调用系统隐藏 Binder 接口。
 * 不使用 BluetoothAdapter/WifiManager，因为 app_process 没有正常应用上下文，
 * 这两个客户端对象在 root 辅助进程里会拿到空适配器或以 "android" 包名调用而失败。
 */
final class RootBinderConnector {
    private static final String TAG = "RootBinderConnector";
    private static final String SHELL_PACKAGE = "com.android.shell";
    private static final Pattern WIFI_SAVED_LINE = Pattern.compile("^(\\d+)\\s+(.+?)\\s{2,}(\\S+)\\s*$");

    static {
        try {
            HiddenApiBypass.addHiddenApiExemptions("L");
        } catch (Throwable e) {
            Log.w(TAG, "hidden api exemptions failed", e);
        }
    }

    private RootBinderConnector() {
    }

    // 把 root 辅助进程降权成 shell UID：后续 Binder 调用的包归属/权限与 Shizuku 通道一致
    static void dropToShell() {
        if (Process.myUid() == 2000) return;
        try {
            Class<?> process = Class.forName("android.os.Process");
            process.getMethod("setUid", int.class).invoke(null, 2000);
            Log.d(TAG, "dropToShell uid=" + Process.myUid());
        } catch (Throwable e) {
            Log.w(TAG, "dropToShell failed, stay uid=" + Process.myUid(), e);
        }
    }

    static CmdResult connectBluetooth(String target, int timeoutSeconds) {
        if (target == null || target.trim().isEmpty()) return new CmdResult(false, "设备名称或地址为空");
        int timeout = clampTimeout(timeoutSeconds);
        Object callback = null;
        try {
            IBinder managerBinder = getService("bluetooth_manager");
            if (managerBinder == null) return new CmdResult(false, "蓝牙服务不存在");
            Object manager = Class.forName("android.bluetooth.IBluetoothManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, managerBinder);
            Class<?> callbackType = Class.forName("android.bluetooth.IBluetoothManagerCallback");
            Object[] callbackHolder = new Object[1];
            IBinder adapterBinder;
            callback = Proxy.newProxyInstance(RootBinderConnector.class.getClassLoader(),
                    new Class<?>[]{callbackType}, (proxy, method, args) -> {
                        if ("asBinder".equals(method.getName())) return new Binder();
                        // registerAdapter 正常会直接返回 IBluetooth binder；这里只做兜底
                        if ("onBluetoothServiceUp".equals(method.getName()) && args != null && args.length > 0) {
                            callbackHolder[0] = args[0];
                        }
                        return null;
                    });
            Method register = Class.forName("android.bluetooth.IBluetoothManager")
                    .getMethod("registerAdapter", callbackType);
            adapterBinder = (IBinder) register.invoke(manager, callback);
            if (adapterBinder == null && callbackHolder[0] != null) {
                Object service = callbackHolder[0];
                adapterBinder = (IBinder) service.getClass().getMethod("asBinder").invoke(service);
            }
            if (adapterBinder == null) return new CmdResult(false, "蓝牙适配器未就绪");

            Object bluetooth = Class.forName("android.bluetooth.IBluetooth$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, adapterBinder);
            Class<?> bluetoothType = Class.forName("android.bluetooth.IBluetooth");
            Object attribution = attribution();
            Class<?> attrType = Class.forName("android.content.AttributionSource");
            List<BluetoothDevice> bonded = getBondedDevices(bluetooth, bluetoothType, attrType, attribution);
            if (bonded.isEmpty()) return new CmdResult(false, "没有已配对的蓝牙设备");

            BluetoothDevice device = findDevice(bonded, target);
            if (device == null) return new CmdResult(false, "未找到已配对设备「" + target.trim() + "」");

            int state = getConnectionState(bluetooth, bluetoothType, attrType, attribution, device);
            if (state == BluetoothProfile.STATE_CONNECTED) {
                return new CmdResult(true, "蓝牙已连接：" + displayName(device));
            }

            Method connectAll = bluetoothType.getMethod("connectAllEnabledProfiles",
                    BluetoothDevice.class, attrType);
            Object result = connectAll.invoke(bluetooth, device, attribution);
            int code = result instanceof Number ? ((Number) result).intValue() : 0;
            if (code != 0) {
                return new CmdResult(false, "系统拒绝连接，状态码 " + code);
            }

            long deadline = System.currentTimeMillis() + timeout * 1000L;
            while (System.currentTimeMillis() < deadline) {
                if (getConnectionState(bluetooth, bluetoothType, attrType, attribution, device) == BluetoothProfile.STATE_CONNECTED) {
                    return new CmdResult(true, "蓝牙已连接：" + displayName(device));
                }
                Thread.sleep(200);
            }
            return new CmdResult(false, "已发起连接，但 " + timeout + " 秒内未连接成功");
        } catch (Throwable e) {
            Log.w(TAG, "root bluetooth connect failed", e);
            return new CmdResult(false, rootError(e));
        }
    }

    static CmdResult connectWifi(String ssidValue, String password, int securityIndex, int timeoutSeconds) {
        String ssid = normalizeSsid(ssidValue);
        if (ssid.isEmpty()) return new CmdResult(false, "WiFi名称为空");
        int timeout = clampTimeout(timeoutSeconds);
        try {
            IBinder wifiBinder = getService("wifi");
            if (wifiBinder == null) return new CmdResult(false, "WiFi 服务不存在");
            Object wifi = Class.forName("android.net.wifi.IWifiManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, wifiBinder);
            Object attribution = attribution();

            String current = getCurrentSsid(wifi);
            if (ssid.equals(current)) return new CmdResult(true, "已连接 WiFi：" + ssid);

            int netId = findSavedNetworkId(ssid);
            if (netId >= 0) {
                boolean accepted = connectSavedNetwork(wifi, netId, attribution);
                if (!accepted) return new CmdResult(false, "系统没有接受连接请求");
            } else {
                String security = securityName(securityIndex);
                if (!"open".equals(security) && (password == null || password.isEmpty())) {
                    return new CmdResult(false, "网络未保存，需要在密码针脚填写密码");
                }
                ExecResult exec = exec(buildConnectCommand(ssid, security, password), 10);
                if (exec.exitCode != 0) return new CmdResult(false, "cmd wifi 执行失败：" + trim(exec.output));
            }

            long deadline = System.currentTimeMillis() + timeout * 1000L;
            while (System.currentTimeMillis() < deadline) {
                if (ssid.equals(getCurrentSsid(wifi))) {
                    return new CmdResult(true, "已连接 WiFi：" + ssid);
                }
                Thread.sleep(250);
            }
            return new CmdResult(false, "已发起连接，但 " + timeout + " 秒内未连接成功");
        } catch (Throwable e) {
            Log.w(TAG, "root wifi connect failed", e);
            return new CmdResult(false, rootError(e));
        }
    }

    private static List<BluetoothDevice> getBondedDevices(Object bluetooth, Class<?> bluetoothType, Class<?> attrType, Object attribution) throws Exception {
        Method method = bluetoothType.getMethod("getBondedDevices", attrType);
        Object value = method.invoke(bluetooth, attribution);
        List<BluetoothDevice> devices = new ArrayList<>();
        if (value instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                if (item instanceof BluetoothDevice device) devices.add(device);
            }
        }
        return devices;
    }

    private static int getConnectionState(Object bluetooth, Class<?> bluetoothType, Class<?> attrType, Object attribution, BluetoothDevice device) throws Exception {
        Method method = bluetoothType.getMethod("getConnectionState", BluetoothDevice.class, attrType);
        Object value = method.invoke(bluetooth, device, attribution);
        return value instanceof Number ? ((Number) value).intValue() : BluetoothProfile.STATE_DISCONNECTED;
    }

    private static BluetoothDevice findDevice(List<BluetoothDevice> devices, String target) {
        String value = target.trim();
        String addressTarget = value.replace('-', ':');
        for (BluetoothDevice device : devices) {
            try {
                if (addressTarget.equalsIgnoreCase(device.getAddress())) return device;
                String name = device.getName();
                if (name != null && value.equalsIgnoreCase(name.trim())) return device;
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    String alias = device.getAlias();
                    if (alias != null && value.equalsIgnoreCase(alias.trim())) return device;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static String displayName(BluetoothDevice device) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                String alias = device.getAlias();
                if (alias != null && !alias.trim().isEmpty()) return alias;
            }
            String name = device.getName();
            if (name != null && !name.trim().isEmpty()) return name;
            return device.getAddress();
        } catch (Throwable e) {
            return device.getAddress();
        }
    }

    // 已保存网络：直接按 netId 调 IWifiManager.connect，不读取也不传密码
    private static boolean connectSavedNetwork(Object wifi, int netId, Object attribution) throws Exception {
        Class<?> wifiType = Class.forName("android.net.wifi.IWifiManager");
        for (Method method : wifiType.getMethods()) {
            if (!"connect".equals(method.getName())) continue;
            Class<?>[] types = method.getParameterTypes();
            if (!java.util.Arrays.asList(types).contains(int.class)) continue;
            Object[] args = new Object[types.length];
            boolean netIdUsed = false;
            boolean supported = true;
            for (int i = 0; i < types.length; i++) {
                Class<?> type = types[i];
                if (type == int.class || type == Integer.class) {
                    args[i] = netIdUsed ? 0 : netId;
                    netIdUsed = true;
                } else if (type == String.class) {
                    args[i] = SHELL_PACKAGE;
                } else if (type == android.os.Bundle.class) {
                    args[i] = null;
                } else if ("android.net.wifi.WifiConfiguration".equals(type.getName())) {
                    args[i] = null;
                } else if ("android.net.wifi.IActionListener".equals(type.getName())) {
                    args[i] = makeWifiActionListener(type);
                } else if ("android.content.AttributionSource".equals(type.getName())) {
                    args[i] = attribution;
                } else {
                    supported = false;
                    break;
                }
            }
            if (!supported) continue;
            method.setAccessible(true);
            method.invoke(wifi, args);
            return true;
        }
        return false;
    }

    private static Object makeWifiActionListener(Class<?> type) {
        return Proxy.newProxyInstance(RootBinderConnector.class.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> {
                    if ("asBinder".equals(method.getName())) return new Binder();
                    return null;
                });
    }

    private static String getCurrentSsid(Object wifi) {
        try {
            Class<?> wifiType = Class.forName("android.net.wifi.IWifiManager");
            Method method = wifiType.getMethod("getConnectionInfo", String.class, String.class);
            Object info = method.invoke(wifi, SHELL_PACKAGE, null);
            if (info != null) {
                Object ssid = info.getClass().getMethod("getSSID").invoke(info);
                return normalizeSsid(ssid == null ? "" : ssid.toString());
            }
        } catch (Throwable e) {
            Log.w(TAG, "getConnectionInfo failed", e);
        }
        // Binder 读取失败时退回 cmd wifi 输出，至少能识别已连接/未连接
        ExecResult result = exec("cmd wifi status", 5);
        if (result.output == null) return "";
        for (String line : result.output.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("SSID:")) {
                return normalizeSsid(trimmed.substring("SSID:".length()).trim());
            }
            if (trimmed.contains("connected to")) {
                int start = trimmed.indexOf('"');
                int end = trimmed.lastIndexOf('"');
                if (start >= 0 && end > start) return normalizeSsid(trimmed.substring(start, end + 1));
            }
        }
        return "";
    }

    private static int findSavedNetworkId(String ssid) {
        ExecResult result = exec("cmd wifi list-networks", 10);
        if (result.exitCode != 0 || result.output == null) return -1;
        for (String line : result.output.split("\n")) {
            Matcher matcher = WIFI_SAVED_LINE.matcher(line.trim());
            if (!matcher.matches()) continue;
            if (ssid.equals(normalizeSsid(matcher.group(2)))) {
                try {
                    return Integer.parseInt(matcher.group(1));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return -1;
    }

    private static Object attribution() throws Exception {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return null;
        Class<?> builderClass = Class.forName("android.content.AttributionSource$Builder");
        Object builder = builderClass.getConstructor(int.class).newInstance(Process.myUid());
        builderClass.getMethod("setPackageName", String.class).invoke(builder, SHELL_PACKAGE);
        return builderClass.getMethod("build").invoke(builder);
    }

    private static IBinder getService(String name) throws Exception {
        return (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, name);
    }

    private static String buildConnectCommand(String ssid, String security, String password) {
        StringBuilder builder = new StringBuilder("cmd wifi connect-network ")
                .append(shellQuote(ssid)).append(' ').append(security);
        if (!"open".equals(security) && password != null && !password.isEmpty()) {
            builder.append(' ').append(shellQuote(password));
        }
        return builder.toString();
    }

    private static String securityName(int index) {
        return switch (index) {
            case 0 -> "open";
            case 2 -> "wpa3";
            case 3 -> "wep";
            default -> "wpa2";
        };
    }

    private static String shellQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static String normalizeSsid(String value) {
        if (value == null) return "";
        String result = value.trim();
        if (result.length() >= 2 && result.startsWith("\"") && result.endsWith("\"")) {
            result = result.substring(1, result.length() - 1);
        }
        return result;
    }

    private static ExecResult exec(String command, int timeoutSeconds) {
        java.lang.Process process = null;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try {
            process = new ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start();
            final java.lang.Process running = process;
            Thread reader = new Thread(() -> {
                try (InputStream input = running.getInputStream()) {
                    byte[] chunk = new byte[4096];
                    int read;
                    while ((read = input.read(chunk)) != -1) buffer.write(chunk, 0, read);
                } catch (Throwable ignored) {
                }
            }, "root-connect-reader");
            reader.setDaemon(true);
            reader.start();
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                try {
                    process.getInputStream().close();
                } catch (Throwable ignored) {
                }
                reader.join(500);
                return new ExecResult(-1, new String(buffer.toByteArray(), StandardCharsets.UTF_8) + "\n[命令超时]");
            }
            reader.join(1000);
            return new ExecResult(process.exitValue(), new String(buffer.toByteArray(), StandardCharsets.UTF_8));
        } catch (Throwable e) {
            return new ExecResult(-1, rootError(e));
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    private static String trim(String output) {
        if (output == null) return "";
        String value = output.trim();
        return value.length() > 300 ? value.substring(0, 300) + "…" : value;
    }

    private static String rootError(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null) cause = cause.getCause();
        return cause.getClass().getSimpleName() + ": " + cause.getMessage();
    }

    private static int clampTimeout(int timeoutSeconds) {
        return Math.max(1, Math.min(timeoutSeconds, 60));
    }

    private record ExecResult(int exitCode, String output) {
    }
}
