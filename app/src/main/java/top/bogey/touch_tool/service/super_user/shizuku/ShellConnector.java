package top.bogey.touch_tool.service.super_user.shizuku;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Binder;
import android.os.Build;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import top.bogey.touch_tool.service.super_user.CmdResult;

/**
 * 以 Shizuku 用户服务的 shell 身份完成 WiFi/蓝牙连接。
 * 普通应用不能调用 BluetoothA2dp.connect / IWifiManager.connect，shell 进程拥有
 * BLUETOOTH_PRIVILEGED 与 NETWORK_SETTINGS，适合做这一类系统连接操作。
 */
final class ShellConnector {
    private static final String TAG = "ShellConnector";
    private static final String SHELL_PACKAGE = "com.android.shell";
    private static final Pattern WIFI_SAVED_LINE = Pattern.compile("^(\\d+)\\s+(.+?)\\s{2,}(\\S+)\\s*$");

    private static Context shellContext;

    static {
        try {
            // 用户服务进程也需要访问框架隐藏类/方法
            HiddenApiBypass.addHiddenApiExemptions("L");
        } catch (Throwable e) {
            Log.w(TAG, "hidden api exemptions failed", e);
        }
    }

    private ShellConnector() {
    }

    // 连接已配对的蓝牙设备：先看是否已连接，再依次尝试 A2DP/HFP，等待 ACL 建立
    static CmdResult connectBluetooth(String target, int timeoutSeconds) {
        if (target == null || target.trim().isEmpty()) {
            return new CmdResult(false, "设备名称或地址为空");
        }
        String targetValue = target.trim();
        int timeout = clampTimeout(timeoutSeconds);
        Context context;
        try {
            context = getShellContext();
        } catch (Throwable e) {
            return new CmdResult(false, "无法获取 shell 上下文：" + error(e));
        }

        BluetoothAdapter adapter;
        try {
            BluetoothManager manager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            adapter = manager == null ? null : manager.getAdapter();
        } catch (Throwable e) {
            return new CmdResult(false, "读取蓝牙适配器失败：" + error(e));
        }
        if (adapter == null) return new CmdResult(false, "设备不支持蓝牙");
        if (!adapter.isEnabled()) return new CmdResult(false, "蓝牙未开启");

        List<BluetoothDevice> bonded;
        try {
            bonded = new ArrayList<>(adapter.getBondedDevices());
        } catch (Throwable e) {
            return new CmdResult(false, "读取已配对设备失败：" + error(e));
        }
        if (bonded.isEmpty()) return new CmdResult(false, "没有已配对的蓝牙设备");

        BluetoothDevice device = findDevice(bonded, targetValue);
        if (device == null) {
            return new CmdResult(false, "未找到已配对设备「" + targetValue + "」；已配对："
                    + joinDeviceNames(bonded));
        }

        List<ProfileHolder> holders = new ArrayList<>();
        try {
            for (int profile : new int[]{BluetoothProfile.A2DP, BluetoothProfile.HEADSET}) {
                BluetoothProfile proxy = getProfileProxy(context, adapter, profile);
                if (proxy == null) continue;
                holders.add(new ProfileHolder(profile, proxy));
                if (isConnected(proxy, device)) {
                    return new CmdResult(true, "蓝牙已连接：" + displayName(device));
                }
            }

            List<String> errors = new ArrayList<>();
            boolean requested = false;
            for (ProfileHolder holder : holders) {
                try {
                    if (isConnected(holder.proxy, device)) {
                        return new CmdResult(true, "蓝牙已连接：" + displayName(device));
                    }
                    Boolean result = invokeConnect(holder.proxy, device);
                    if (Boolean.TRUE.equals(result)) {
                        requested = true;
                    } else {
                        errors.add(holder.name() + " 拒绝连接");
                    }
                } catch (Throwable e) {
                    errors.add(holder.name() + "：" + error(e));
                    Log.w(TAG, "connect " + holder.name() + " failed", e);
                }
            }

            if (!requested) {
                String detail = errors.isEmpty() ? "没有可用的 A2DP/HFP 连接通道" : join(errors, "；");
                return new CmdResult(false, detail);
            }

            long deadline = System.currentTimeMillis() + timeout * 1000L;
            while (System.currentTimeMillis() < deadline) {
                for (ProfileHolder holder : holders) {
                    if (isConnected(holder.proxy, device)) {
                        return new CmdResult(true, "蓝牙已连接：" + displayName(device));
                    }
                }
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return new CmdResult(false, "连接被中断");
                }
            }
            return new CmdResult(false, "已发起连接，但 " + timeout + " 秒内未连接成功");
        } finally {
            for (ProfileHolder holder : holders) {
                try {
                    adapter.closeProfileProxy(holder.profile, holder.proxy);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // 连接 WiFi：已保存网络直接按 netId 连接（无需密码）；新网络用密码通过 cmd wifi 添加并连接
    static CmdResult connectWifi(String ssidValue, String password, int securityIndex, int timeoutSeconds) {
        String ssid = normalizeSsid(ssidValue);
        if (ssid.isEmpty()) return new CmdResult(false, "WiFi名称为空");
        int timeout = clampTimeout(timeoutSeconds);
        Context context;
        try {
            context = getShellContext();
        } catch (Throwable e) {
            return new CmdResult(false, "无法获取 shell 上下文：" + error(e));
        }

        WifiManager wifiManager;
        try {
            wifiManager = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        } catch (Throwable e) {
            return new CmdResult(false, "读取 WiFi 服务失败：" + error(e));
        }
        if (wifiManager == null) return new CmdResult(false, "设备不支持 WiFi");

        if (isWifiConnected(wifiManager, ssid, -1)) {
            return new CmdResult(true, "已连接 WiFi：" + ssid);
        }

        try {
            if (!wifiManager.isWifiEnabled()) {
                wifiManager.setWifiEnabled(true);
                waitWifiEnabled(wifiManager, 5);
            }
        } catch (Throwable e) {
            return new CmdResult(false, "打开 WiFi 失败：" + error(e));
        }
        if (!wifiManager.isWifiEnabled()) return new CmdResult(false, "WiFi 未开启");

        int savedNetId = findSavedNetworkId(wifiManager, ssid);
        boolean accepted = false;
        String acceptedBy = "";
        if (savedNetId >= 0) {
            try {
                accepted = connectSavedNetwork(savedNetId);
                acceptedBy = "已保存网络";
            } catch (Throwable e) {
                Log.w(TAG, "connect saved network failed", e);
            }
        }

        // 未保存或隐藏接口失败时，用 shell 的 cmd wifi 添加并连接；新网络必须提供密码
        if (!accepted) {
            String security = securityName(securityIndex);
            if (savedNetId < 0 && !"open".equals(security) && (password == null || password.isEmpty())) {
                return new CmdResult(false, "网络未保存，需要在密码针脚填写密码");
            }
            String command = buildConnectCommand(ssid, security, password);
            ExecResult exec = exec(command, 10);
            if (exec.exitCode != 0) {
                return new CmdResult(false, "cmd wifi 执行失败：" + trimOutput(exec.output));
            }
            accepted = true;
            acceptedBy = "cmd wifi";
        }

        if (!accepted) return new CmdResult(false, "系统没有接受连接请求");

        long deadline = System.currentTimeMillis() + timeout * 1000L;
        while (System.currentTimeMillis() < deadline) {
            if (isWifiConnected(wifiManager, ssid, savedNetId)) {
                return new CmdResult(true, "已连接 WiFi：" + ssid);
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new CmdResult(false, "连接被中断");
            }
        }
        return new CmdResult(false, acceptedBy + " 已发起连接，但 " + timeout + " 秒内未连接成功");
    }

    private static BluetoothProfile getProfileProxy(Context context, BluetoothAdapter adapter, int profile) {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<BluetoothProfile> result = new AtomicReference<>();
        BluetoothProfile.ServiceListener listener = new BluetoothProfile.ServiceListener() {
            @Override
            public void onServiceConnected(int profile, BluetoothProfile proxy) {
                result.set(proxy);
                latch.countDown();
            }

            @Override
            public void onServiceDisconnected(int profile) {
                latch.countDown();
            }
        };
        try {
            if (!adapter.getProfileProxy(context, listener, profile)) return null;
            if (!latch.await(3, TimeUnit.SECONDS)) return null;
            return result.get();
        } catch (Throwable e) {
            Log.w(TAG, "getProfileProxy " + profile + " failed", e);
            return null;
        }
    }

    private static Boolean invokeConnect(BluetoothProfile proxy, BluetoothDevice device) throws Exception {
        // 不同版本可能用 connect/connectWithAttribution，且可能带 AttributionSource；按参数类型动态构造
        for (Method method : proxy.getClass().getMethods()) {
            if (!"connect".equals(method.getName()) && !"connectWithAttribution".equals(method.getName())) continue;
            Class<?>[] types = method.getParameterTypes();
            if (types.length == 0 || types[0] != BluetoothDevice.class) continue;
            Object[] args = new Object[types.length];
            args[0] = device;
            boolean supported = true;
            for (int i = 1; i < types.length; i++) {
                if ("android.content.AttributionSource".equals(types[i].getName())) {
                    args[i] = shellAttribution();
                } else {
                    supported = false;
                    break;
                }
            }
            if (!supported) continue;
            method.setAccessible(true);
            Object value = method.invoke(proxy, args);
            return !(value instanceof Boolean) || (Boolean) value;
        }
        throw new NoSuchMethodException(proxy.getClass().getName() + ".connect");
    }

    // AttributionSource 是 API 31 类型，用反射构造以兼容 minSdk 24
    private static Object shellAttribution() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null;
        try {
            Class<?> builderClass = Class.forName("android.content.AttributionSource$Builder");
            Object builder = builderClass.getConstructor(int.class).newInstance(Process.myUid());
            builderClass.getMethod("setPackageName", String.class).invoke(builder, SHELL_PACKAGE);
            return builderClass.getMethod("build").invoke(builder);
        } catch (Throwable e) {
            Log.w(TAG, "build AttributionSource failed", e);
            return null;
        }
    }

    private static boolean isConnected(BluetoothProfile proxy, BluetoothDevice device) {
        try {
            return proxy.getConnectionState(device) == BluetoothProfile.STATE_CONNECTED;
        } catch (Throwable e) {
            return false;
        }
    }

    private static BluetoothDevice findDevice(List<BluetoothDevice> devices, String target) {
        String targetValue = target.trim();
        String addressTarget = targetValue.replace('-', ':');
        for (BluetoothDevice device : devices) {
            try {
                if (addressTarget.equalsIgnoreCase(device.getAddress())) return device;
                String name = device.getName();
                if (name != null && targetValue.equalsIgnoreCase(name.trim())) return device;
                String alias = deviceAlias(device);
                if (alias != null && targetValue.equalsIgnoreCase(alias.trim())) return device;
            } catch (Throwable e) {
                Log.w(TAG, "read device name failed", e);
            }
        }
        return null;
    }

    // getAlias 是 API 30 才有的方法，用反射避免低版本校验/链接失败
    private static String deviceAlias(BluetoothDevice device) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null;
        try {
            return (String) BluetoothDevice.class.getMethod("getAlias").invoke(device);
        } catch (Throwable e) {
            return null;
        }
    }

    private static String displayName(BluetoothDevice device) {
        try {
            String alias = deviceAlias(device);
            if (alias != null && !alias.trim().isEmpty()) return alias;
            String name = device.getName();
            if (name != null && !name.trim().isEmpty()) return name;
            return device.getAddress();
        } catch (Throwable e) {
            return device.getAddress();
        }
    }

    private static String joinDeviceNames(List<BluetoothDevice> devices) {
        List<String> names = new ArrayList<>();
        for (BluetoothDevice device : devices) {
            names.add(displayName(device));
        }
        return join(names, "、");
    }

    private static int findSavedNetworkId(WifiManager wifiManager, String ssid) {
        try {
            List<WifiConfiguration> configs = wifiManager.getConfiguredNetworks();
            if (configs != null) {
                for (WifiConfiguration config : configs) {
                    if (config != null && ssid.equals(normalizeSsid(config.SSID))) {
                        return config.networkId;
                    }
                }
            }
        } catch (Throwable e) {
            Log.w(TAG, "getConfiguredNetworks failed, fallback to cmd wifi", e);
        }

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

    // 以 shell 身份调用隐藏的 IWifiManager.connect(config=null, netId, listener, packageName)
    private static boolean connectSavedNetwork(int netId) throws Exception {
        IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "wifi");
        if (binder == null) throw new IllegalStateException("wifi 服务不存在");
        Class<?> stub = Class.forName("android.net.wifi.IWifiManager$Stub");
        Object service = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
        Class<?> iface = Class.forName("android.net.wifi.IWifiManager");

        Throwable lastError = null;
        for (Method method : iface.getMethods()) {
            if (!"connect".equals(method.getName())) continue;
            try {
                Object[] args = buildWifiConnectArgs(method.getParameterTypes(), netId);
                method.setAccessible(true);
                Object value = method.invoke(service, args);
                return !(value instanceof Boolean) || (Boolean) value;
            } catch (Throwable e) {
                lastError = e;
            }
        }
        throw new IllegalStateException("IWifiManager.connect 调用失败", lastError);
    }

    private static Object[] buildWifiConnectArgs(Class<?>[] types, int netId) {
        Object[] args = new Object[types.length];
        boolean netIdUsed = false;
        for (int i = 0; i < types.length; i++) {
            Class<?> type = types[i];
            if (type == int.class || type == Integer.class) {
                args[i] = netIdUsed ? 0 : netId;
                netIdUsed = true;
            } else if (type == String.class) {
                args[i] = SHELL_PACKAGE;
            } else if (type == IBinder.class) {
                args[i] = new Binder();
            } else if (type == boolean.class || type == Boolean.class) {
                args[i] = false;
            } else if ("android.content.AttributionSource".equals(type.getName())) {
                args[i] = shellAttribution();
            } else if (type.getName().equals("android.net.wifi.IActionListener")) {
                args[i] = makeWifiActionListener(type);
            } else {
                args[i] = null;
            }
        }
        return args;
    }

    // IWifiManager 回调只需要一个能 asBinder 的壳；onSuccess/onFailure 不决定最终结果
    private static Object makeWifiActionListener(Class<?> type) {
        return Proxy.newProxyInstance(ShellConnector.class.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if ("asBinder".equals(method.getName())) return new Binder();
            return null;
        });
    }

    private static boolean isWifiConnected(WifiManager wifiManager, String ssid, int netId) {
        try {
            WifiInfo info = wifiManager.getConnectionInfo();
            if (info == null) return false;
            if (netId >= 0 && info.getNetworkId() == netId) return true;
            return ssid.equals(normalizeSsid(info.getSSID()));
        } catch (Throwable e) {
            return false;
        }
    }

    private static void waitWifiEnabled(WifiManager wifiManager, int timeoutSeconds) {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        while (!wifiManager.isWifiEnabled() && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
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

    private static synchronized Context getShellContext() throws Exception {
        if (shellContext != null) return shellContext;
        Class<?> activityThread = Class.forName("android.app.ActivityThread");
        Object thread = null;
        try {
            thread = activityThread.getMethod("currentActivityThread").invoke(null);
        } catch (Throwable ignored) {
        }
        if (thread == null) {
            thread = activityThread.getMethod("systemMain").invoke(null);
        }
        if (thread == null) throw new IllegalStateException("ActivityThread 未初始化");
        Context system = (Context) activityThread.getMethod("getSystemContext").invoke(thread);
        try {
            shellContext = system.createPackageContext(SHELL_PACKAGE, 0);
        } catch (Throwable e) {
            Log.w(TAG, "createPackageContext shell failed, use system context", e);
            shellContext = system;
        }
        return shellContext;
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
                    while ((read = input.read(chunk)) != -1) {
                        buffer.write(chunk, 0, read);
                    }
                } catch (Throwable ignored) {
                }
            }, "shell-connect-reader");
            reader.setDaemon(true);
            reader.start();

            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                try {
                    process.getInputStream().close();
                } catch (Throwable ignored) {
                }
                reader.join(500);
                String output = new String(buffer.toByteArray(), StandardCharsets.UTF_8);
                return new ExecResult(-1, output + "\n[命令超时]");
            }
            reader.join(1000);
            String output = new String(buffer.toByteArray(), StandardCharsets.UTF_8);
            return new ExecResult(process.exitValue(), output);
        } catch (Throwable e) {
            return new ExecResult(-1, error(e));
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    private static String trimOutput(String output) {
        if (output == null) return "";
        String value = output.trim();
        return value.length() > 300 ? value.substring(0, 300) + "…" : value;
    }

    private static String join(List<String> values, String separator) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (builder.length() > 0) builder.append(separator);
            builder.append(value);
        }
        return builder.toString();
    }

    private static int clampTimeout(int timeoutSeconds) {
        return Math.max(1, Math.min(timeoutSeconds, 60));
    }

    private static String error(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null) cause = cause.getCause();
        return cause.getClass().getSimpleName() + ": " + cause.getMessage();
    }

    private record ExecResult(int exitCode, String output) {
    }

    private record ProfileHolder(int profile, BluetoothProfile proxy) {
        String name() {
            return profile == BluetoothProfile.A2DP ? "A2DP" : "HFP";
        }
    }
}
