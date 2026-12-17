package top.bogey.touch_tool.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.BindException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.capture.CaptureService;
import top.bogey.touch_tool.utils.AppLog;

/**
 * 本地 HTTP 服务器前台服务：按端口注册表监听，收到请求派发给 HTTP 服务器开始动作，
 * 等待任务图内响应节点回写（2-way），超时自动 500；另内置极简控制页（列出手动任务 + 触发按钮）。
 */
public class HttpServerService extends Service {
    private final static int NOTIFICATION_ID = 10003;
    // 等待任务图响应的超时
    private final static int RESPONSE_TIMEOUT = 30 * 1000;
    private final static int MAX_REQUEST_SIZE = 1024 * 1024;

    // 端口注册表：key 为 taskId+actionId，值为监听端口
    private final static Map<String, Integer> portMap = new ConcurrentHashMap<>();

    // 实例侧监听：按端口管理 ServerSocket 与接收线程
    private final Map<Integer, ServerSocket> sockets = new ConcurrentHashMap<>();
    private final Map<Integer, Thread> threads = new ConcurrentHashMap<>();

    private final Handler handler = new Handler(Looper.getMainLooper());

    public static void ensurePort(String key, int port) {
        portMap.put(key, port);
        refresh(MainApplication.getInstance());
    }

    public static void releasePort(String key) {
        portMap.remove(key);
        refresh(MainApplication.getInstance());
    }

    public static void clearAllPorts() {
        portMap.clear();
    }

    public static void refresh(Context context) {
        Intent intent = new Intent(context, HttpServerService.class);
        if (portMap.isEmpty()) {
            context.stopService(intent);
        } else {
            try {
                context.startService(intent);
            } catch (RuntimeException e) {
                // 应用处于后台时启动服务可能被系统拒绝，稍后由无障碍服务侧 refresh 兜底
                AppLog.e("HTTP服务", "启动服务失败", e);
            }
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        super.onStartCommand(intent, flags, startId);
        createNotification();

        // 按当前端口注册表重建监听：先关闭不再需要的旧监听，再补齐缺失端口
        Set<Integer> needed = new HashSet<>(portMap.values());
        for (Integer port : new HashSet<>(sockets.keySet())) {
            if (!needed.contains(port)) closePort(port);
        }
        for (int port : needed) {
            if (sockets.containsKey(port)) continue;
            try {
                ServerSocket socket = new ServerSocket(port);
                sockets.put(port, socket);
                startAcceptThread(port, socket);
            } catch (BindException e) {
                AppLog.e("HTTP服务", "端口 " + port + " 绑定失败", e);
            } catch (IOException e) {
                AppLog.e("HTTP服务", "端口 " + port + " 创建监听失败", e);
            }
        }
        return START_STICKY;
    }

    private void startAcceptThread(int port, ServerSocket serverSocket) {
        Thread thread = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Socket socket = serverSocket.accept();
                    handleRequest(port, socket);
                } catch (IOException e) {
                    // socket 被关闭时 accept 抛异常，退出循环
                    break;
                }
            }
        }, "http-server-" + port);
        threads.put(port, thread);
        thread.start();
    }

    // 单连接处理：解析请求 → 主线程派发 → 阻塞等响应 → 回写
    private void handleRequest(int port, Socket socket) {
        try {
            socket.setSoTimeout(RESPONSE_TIMEOUT);
            Request request = readRequest(socket);
            if (request == null) {
                writeResponse(socket, 400, "text/plain; charset=utf-8", "Bad Request");
                return;
            }

            // 控制页与触发接口直接由服务处理
            if ("GET".equalsIgnoreCase(request.method) && ("/".equals(request.path) || "/index.html".equals(request.path))) {
                writeResponse(socket, 200, "text/html; charset=utf-8", buildIndexPage());
                return;
            }
            if ("GET".equalsIgnoreCase(request.method) && request.path.startsWith("/run")) {
                handleRun(socket, request);
                return;
            }
            // MCP 端点：JSON-RPC over HTTP，仅接受 POST（GET 需要 SSE 双向流，暂不支持）
            if ("/mcp".equals(request.path)) {
                if (!"POST".equalsIgnoreCase(request.method)) {
                    writeResponse(socket, 400, "text/plain; charset=utf-8", "Method Not Allowed");
                    return;
                }
                String remoteAddress = socket.getInetAddress() == null ? null : socket.getInetAddress().getHostAddress();
                McpEndpoint.write(socket, McpEndpoint.handle(request.body, remoteAddress));
                return;
            }

            // 其余请求走开始动作 → 任务图 → 响应节点
            TaskInfoSummary.PendingHttpRequest pending = new TaskInfoSummary.PendingHttpRequest(port, request.method, request.path, request.headers, request.body);
            handler.post(() -> TaskInfoSummary.getInstance().setHttpServerInfo(pending));
            TaskInfoSummary.PendingHttpRequest.HttpServerResponse response = pending.await(RESPONSE_TIMEOUT);
            if (response == null) {
                // 超时未响应自动 500
                writeResponse(socket, 500, "text/plain; charset=utf-8", "Internal Server Error");
            } else {
                writeResponse(socket, response.code(), response.contentType(), response.content());
            }
        } catch (IOException e) {
            AppLog.e("HTTP服务", "处理请求失败", e);
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    // 控制页的触发接口：/run?task=<任务id> 手动执行任务
    private void handleRun(Socket socket, Request request) throws IOException {
        String query = request.query == null ? "" : request.query;
        String taskId = null;
        for (String part : query.split("&")) {
            int index = part.indexOf('=');
            if (index <= 0) continue;
            if ("task".equals(part.substring(0, index))) taskId = part.substring(index + 1);
        }
        if (taskId == null || taskId.isEmpty()) {
            writeResponse(socket, 400, "text/plain; charset=utf-8", "Missing task id");
            return;
        }

        Task task = TaskSaver.getInstance().getTask(taskId);
        ManualStartAction startAction = null;
        if (task != null) {
            for (Action action : task.getActions(ManualStartAction.class)) {
                ManualStartAction action1 = (ManualStartAction) action;
                if (action1.isEnable()) {
                    startAction = action1;
                    break;
                }
            }
        }

        if (task == null || startAction == null) {
            writeResponse(socket, 404, "text/plain; charset=utf-8", "Task not found");
            return;
        }

        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null || !service.isEnabled()) {
            writeResponse(socket, 503, "text/plain; charset=utf-8", "Accessibility service unavailable");
            return;
        }

        // runTask 必须在主线程入口调用
        Task finalTask = task;
        ManualStartAction finalStartAction = startAction;
        handler.post(() -> service.runTask(finalTask, finalStartAction));
        writeResponse(socket, 200, "text/plain; charset=utf-8", "OK");
    }

    // 极简控制页：列出手动任务 + 触发按钮
    private String buildIndexPage() {
        StringBuilder builder = new StringBuilder();
        builder.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>TouchTool</title></head><body>");
        builder.append("<h2>TouchTool 任务</h2><ul>");
        for (Task task : TaskSaver.getInstance().getTasks(ManualStartAction.class)) {
            builder.append("<li><a href=\"/run?task=").append(task.getId()).append("\">")
                    .append(escapeHtml(task.getTitle())).append("</a></li>");
        }
        builder.append("</ul></body></html>");
        return builder.toString();
    }
    private String escapeHtml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // 读取并解析一个 HTTP 请求（自写最小解析，不引入第三方依赖）
    @Nullable
    private Request readRequest(Socket socket) throws IOException {
        InputStream input = socket.getInputStream();

        // 读请求行与请求头，直到空行
        ByteArrayOutputStream headBuffer = new ByteArrayOutputStream();
        int matched = 0;
        byte[] crlfcrlf = {'\r', '\n', '\r', '\n'};
        while (headBuffer.size() < MAX_REQUEST_SIZE) {
            int value = input.read();
            if (value < 0) break;
            headBuffer.write(value);
            if (value == crlfcrlf[matched]) {
                matched++;
                if (matched == crlfcrlf.length) break;
            } else {
                matched = 0;
            }
        }
        String head = headBuffer.toString("ISO-8859-1");
        String[] lines = head.split("\r\n");
        if (lines.length == 0) return null;

        String[] requestLine = lines[0].split(" ");
        if (requestLine.length < 2) return null;
        String method = requestLine[0];
        String path = requestLine[1];
        String query = null;
        int queryIndex = path.indexOf('?');
        if (queryIndex >= 0) {
            query = path.substring(queryIndex + 1);
            path = path.substring(0, queryIndex);
        }

        Map<String, String> headers = new LinkedHashMap<>();
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            if (line.isEmpty()) continue;
            int index = line.indexOf(':');
            if (index <= 0) continue;
            headers.put(line.substring(0, index).trim(), line.substring(index + 1).trim());
        }

        // 按 Content-Length 读请求体
        int contentLength = 0;
        String lengthHeader = headers.get("Content-Length");
        if (lengthHeader != null) {
            try {
                contentLength = Integer.parseInt(lengthHeader.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        String body = "";
        if (contentLength > 0 && contentLength < MAX_REQUEST_SIZE) {
            byte[] bodyBytes = new byte[contentLength];
            int read = 0;
            while (read < contentLength) {
                int count = input.read(bodyBytes, read, contentLength - read);
                if (count < 0) break;
                read += count;
            }
            body = new String(bodyBytes, 0, read, StandardCharsets.UTF_8);
        }

        return new Request(method, path, query, headers, body);
    }

    // 写最小 HTTP 响应
    private void writeResponse(Socket socket, int code, String contentType, String content) throws IOException {
        String reason = switch (code) {
            case 200 -> "OK";
            case 400 -> "Bad Request";
            case 404 -> "Not Found";
            case 500 -> "Internal Server Error";
            case 503 -> "Service Unavailable";
            default -> "OK";
        };
        byte[] contentBytes = content == null ? new byte[0] : content.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + contentBytes.length + "\r\n"
                + "Connection: close\r\n"
                + "\r\n";
        socket.getOutputStream().write(head.getBytes(StandardCharsets.ISO_8859_1));
        socket.getOutputStream().write(contentBytes);
        socket.getOutputStream().flush();
    }

    private void closePort(int port) {
        ServerSocket socket = sockets.remove(port);
        Thread thread = threads.remove(port);
        if (socket != null) {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
        if (thread != null) thread.interrupt();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        for (Integer port : new HashSet<>(sockets.keySet())) {
            closePort(port);
        }
        NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        notificationManager.cancel(NOTIFICATION_ID);
    }

    private void createNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);

            NotificationChannel runningChannel = notificationManager.getNotificationChannel(CaptureService.FOREGROUND_NOTIFICATION_CHANNEL);
            if (runningChannel == null) {
                runningChannel = new NotificationChannel(CaptureService.FOREGROUND_NOTIFICATION_CHANNEL, getString(R.string.app_setting_forge_service_channel_title), NotificationManager.IMPORTANCE_DEFAULT);
                runningChannel.setDescription(getString(R.string.app_setting_forge_service_channel_desc));
                notificationManager.createNotificationChannel(runningChannel);
            }

            Notification foregroundNotification = new NotificationCompat.Builder(this, CaptureService.FOREGROUND_NOTIFICATION_CHANNEL).build();
            startForeground(NOTIFICATION_ID, foregroundNotification);
        }
    }

    // 已解析的 HTTP 请求
    private static class Request {
        final String method;
        final String path;
        final String query;
        final Map<String, String> headers;
        final String body;

        Request(String method, String path, String query, Map<String, String> headers, String body) {
            this.method = method;
            this.path = path;
            this.query = query;
            this.headers = headers;
            this.body = body;
        }
    }
}
