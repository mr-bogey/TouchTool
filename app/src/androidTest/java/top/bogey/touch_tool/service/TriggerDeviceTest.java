package top.bogey.touch_tool.service;

import android.app.Notification;
import android.content.Intent;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.network.HttpServerResponseAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.BatteryStartAction;
import top.bogey.touch_tool.bean.action.start.BroadcastStartAction;
import top.bogey.touch_tool.bean.action.start.HttpServerStartAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.NotificationStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.action.start.TimeStartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.save.log.LogSave;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.save.task.TaskSave;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.receiver.SystemEventReceiver;
import top.bogey.touch_tool.ui.InstantActivity;
import top.bogey.touch_tool.utils.mcp.McpToolRegistry;

import static org.junit.Assert.*;

/** R15 一次性隔离进程，只替换任务提交和闹钟重排，不注册系统服务、不读取实际通知。 */
public final class TriggerDeviceTest {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String PREFIX = "R15-" + UUID.randomUUID();

    private static <T> T main(Callable<T> job) throws Exception {
        FutureTask<T> result = new FutureTask<>(job);
        assertTrue(MAIN.post(result));
        return result.get(10, TimeUnit.SECONDS);
    }

    // 仅测试进程临时挂入带唯一 ID 的固定任务，避开真实存档写入和触发器注册。
    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class Submitter extends MainAccessibilityService {
        final Map<String, TaskSave> fixtures = new LinkedHashMap<>();
        final ExecutorService worker = Executors.newSingleThreadExecutor();
        final BlockingQueue<TaskRunnable> runs = new LinkedBlockingQueue<>();
        final AtomicInteger unexpected = new AtomicInteger();
        int alarms;

        @Override public boolean isEnabled() { return true; }

        @Override public void addAlarm(Task task, TimeStartAction action) {
            if (!fixtures.containsKey(task.getId())) unexpected.incrementAndGet();
            else alarms++;
        }

        @Override public TaskRunnable runTask(Task task, StartAction start, ITaskListener listener, TaskRunnable parent) {
            if (!fixtures.containsKey(task.getId()) || Looper.myLooper() != Looper.getMainLooper()
                    || listener != null || parent != null) {
                unexpected.incrementAndGet();
                return null;
            }
            TaskRunnable run = new TaskRunnable(task, start);
            run.setDebug(false);
            worker.execute(run);
            runs.add(run);
            return run;
        }

        Task task(StartAction start) {
            Task task = new Task();
            task.setTitle(PREFIX + "-" + start.getType().name());
            task.addAction(start);
            if (start instanceof HttpServerStartAction) {
                HttpServerResponseAction reply = new HttpServerResponseAction();
                task.addAction(reply);
                start.getExecutePin().mutualAddLink(task, reply.getInPin());
                // 请求正文经真实数据连线进入响应正文，验证双向编解码。
                start.getPins().get(11).mutualAddLink(task, reply.getPins().get(4));
            } else {
                DelayAction delay = new DelayAction();
                delay.getDelay().setValue(new PinValueArea(0, 0));
                task.addAction(delay);
                start.getExecutePin().mutualAddLink(task, delay.getInPin());
            }
            TaskSave save = new TaskSave(null, task.getId());
            save.pin();
            save.setTaskInMemory(task);
            fixtures.put(task.getId(), save);
            return task;
        }

        // 每个事件只允许一份执行结果，按任务、执行路径与动作步数核对。
        Task expect(Task task, String route, String path) throws Exception {
            TaskRunnable run = runs.poll(8, TimeUnit.SECONDS);
            assertNotNull(route, run);
            run.getDone().get(8, TimeUnit.SECONDS);
            assertTrue(run.isFinished());
            assertFalse(run.isStopped());
            assertEquals(task.getId(), run.getTask().getId());
            assertEquals(1, run.getProgress());
            assertEquals(path, run.getExecutionPath());
            assertEquals(0, unexpected.get());
            Bench.emit(new JSONObject().put("kind", "trigger").put("route", route)
                    .put("path", path).put("steps", run.getProgress()).put("task", task.getId()));
            return run.getTask();
        }
    }

    // 使用闭环 TCP 连接。接收对端必须就是本测试的客户端，绝不开放局域网监听。
    private static String exchange(HttpServerService server, ServerSocket listener, String verb, String path,
                                   String body, int expected) throws Exception {
        Method handle = HttpServerService.class.getDeclaredMethod("handleRequest", int.class, Socket.class);
        handle.setAccessible(true);
        try (Socket client = new Socket(listener.getInetAddress(), listener.getLocalPort());
             Socket peer = listener.accept()) {
            assertEquals(client.getLocalSocketAddress(), peer.getRemoteSocketAddress());
            client.setSoTimeout(10000);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            String head = verb + " " + path + " HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: "
                    + bytes.length + "\r\nConnection: close\r\n\r\n";
            client.getOutputStream().write(head.getBytes(StandardCharsets.US_ASCII));
            client.getOutputStream().write(bytes);
            client.shutdownOutput();
            handle.invoke(server, listener.getLocalPort(), peer);
            String raw = new String(client.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(raw.startsWith("HTTP/1.1 " + expected + " "));
            int split = raw.indexOf("\r\n\r\n");
            assertTrue(split > 0);
            return raw.substring(split + 4);
        }
    }

    private static void network(Submitter service, ServerSocket listener, Task manual, Task http) throws Exception {
        HttpServerService server = main(HttpServerService::new);
        String name = McpToolRegistry.toolName(manual.getId());
        String rpc = new JSONObject().put("jsonrpc", "2.0").put("id", 7).put("method", "tools/call")
                .put("params", new JSONObject().put("name", name).put("waitMs", 5000)).toString();
        exchange(server, listener, "GET", "/mcp", "", 400);
        exchange(server, listener, "GET", "/run?task=" + PREFIX, "", 404);
        JSONObject invalid = new JSONObject(exchange(server, listener, "POST", "/mcp",
                rpc.replace(name, PREFIX), 200));
        assertEquals(-32602, invalid.getJSONObject("error").getInt("code"));
        assertTrue(service.runs.isEmpty());
        JSONObject ok = new JSONObject(exchange(server, listener, "POST", "/mcp", rpc, 200));
        assertEquals(7, ok.getInt("id"));
        JSONObject result = ok.getJSONObject("result");
        assertFalse(result.getBoolean("isError"));
        assertTrue(result.getJSONArray("content").getJSONObject(0).getString("text").contains("任务已完成"));
        service.expect(manual, "mcp", "RUST_VM");
        assertEquals("OK", exchange(server, listener, "GET", "/run?task=" + manual.getId(), "", 200));
        service.expect(manual, "httpRun", "RUST_VM");
        String payload = "回环 🧭 " + PREFIX;
        assertEquals(payload, exchange(server, listener, "POST", "/" + PREFIX, payload, 200));
        Task executed = service.expect(http, "httpResponse", "JAVA_FALLBACK");
        var info = TaskInfoSummary.getInstance().getHttpServerInfo();
        assertEquals(listener.getLocalPort(), info.port);
        assertEquals("/" + PREFIX, info.path);
        assertEquals("POST", info.method);
        assertEquals(payload, executed.getActions().get(0).getPins().get(11).getValue(PinString.class).getValue());
    }

    // 与闹钟同一接收入口，主线程定时投递。测试不申请精确闹钟权限、不设置真实闹钟。
    private static void timer(Submitter service, Task task, TimeStartAction start) throws Exception {
        SystemEventReceiver receiver = new SystemEventReceiver(Bench.app);
        Intent alarm = new Intent(InstantActivity.INTENT_KEY_DO_ACTION)
                .putExtra(InstantActivity.TASK_ID, task.getId()).putExtra(InstantActivity.ACTION_ID, start.getId());
        main(() -> {
            start.setEnable(false);
            receiver.onReceive(Bench.app, alarm);
            start.setEnable(true);
            return null;
        });
        assertEquals(0, service.alarms);
        assertTrue(service.runs.isEmpty());
        long due = SystemClock.uptimeMillis() + 120;
        FutureTask<Void> fire = new FutureTask<>(() -> {
            assertTrue(SystemClock.uptimeMillis() >= due);
            receiver.onReceive(Bench.app, alarm);
            return null;
        });
        try {
            assertTrue(MAIN.postAtTime(fire, due));
            fire.get(5, TimeUnit.SECONDS);
        } finally {
            MAIN.removeCallbacks(fire);
        }
        service.expect(task, "timer", "JAVA_FALLBACK");
        assertEquals(1, service.alarms);
    }

    // 通知匹配时保留相邻两次投递，电量状态密集上报只触发一次。
    private static void events(Submitter service, Task notice, Task broadcast, Task battery) throws Exception {
        TaskInfoSummary state = TaskInfoSummary.getInstance();
        String app = Bench.app.getPackageName();
        main(() -> {
            state.setNotification(TaskInfoSummary.NotificationType.TOAST, app, Map.of(Notification.EXTRA_TEXT, "skip"));
            state.setBroadcastInfo(PREFIX + "-skip", "", Map.of());
            return null;
        });
        assertTrue(service.runs.isEmpty());
        for (int i = 1; i <= 2; i++) {
            String value = PREFIX + "/" + i;
            main(() -> {
                state.setNotification(TaskInfoSummary.NotificationType.NOTIFICATION, app,
                        Map.of(Notification.EXTRA_TEXT, value));
                return null;
            });
            Task copy = service.expect(notice, "notification" + i, "JAVA_FALLBACK");
            assertEquals(value, copy.getActions().get(0).getPins().get(8).getValue(PinString.class).getValue());
        }
        main(() -> {
            state.setBroadcastInfo(PREFIX, "", Map.of("marker", PREFIX));
            return null;
        });
        service.expect(broadcast, "broadcast", "JAVA_FALLBACK");
        main(() -> {
            SystemEventReceiver receiver = new SystemEventReceiver(Bench.app);
            Intent changed = new Intent(Intent.ACTION_BATTERY_CHANGED)
                    .putExtra(BatteryManager.EXTRA_LEVEL, 37).putExtra(BatteryManager.EXTRA_SCALE, 100)
                    .putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING);
            receiver.onReceive(Bench.app, changed);
            receiver.onReceive(Bench.app, changed);
            return null;
        });
        Task copy = service.expect(battery, "battery", "JAVA_FALLBACK");
        assertEquals(37, copy.getActions().get(0).getPins().get(6).getValue(PinInteger.class).intValue());
        assertTrue(service.runs.isEmpty());
    }

    @SuppressWarnings("unchecked")
    @Test public void isolatedEntries() throws Exception {
        Bench.require("triggers");
        Bench.foreground(true);
        Bench.environment();
        MainApplication app = MainApplication.getInstance();
        assertNull("测试进程已连接实际服务", app.getService());
        assertFalse(EngineOptions.enabled());
        assertTrue(RustCore.isAvailable());
        Submitter service = main(Submitter::new);
        TaskSaver saver = TaskSaver.getInstance();
        Map<String, TaskSave> saves = (Map<String, TaskSave>) field(TaskSaver.class, "saves").get(saver);
        Map<String, LogSave> logs = (Map<String, LogSave>) field(LogSaver.class, "saves").get(LogSaver.getInstance());
        Field state = field(TaskInfoSummary.class, "instance");
        TaskInfoSummary previous = TaskInfoSummary.getInstance();
        TaskInfoSummary sandbox = new TaskInfoSummary();
        var before = EngineDiagnostics.snapshot();
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            listener.setSoTimeout(5000);
            Task manual = service.task(new ManualStartAction());
            HttpServerStartAction web = new HttpServerStartAction();
            web.getPins().get(5).getValue(PinInteger.class).setValue(listener.getLocalPort());
            web.getPins().get(6).getValue(PinString.class).setValue("/" + PREFIX);
            Task http = service.task(web);
            TimeStartAction time = new TimeStartAction();
            Task timed = service.task(time);
            NotificationStartAction notice = new NotificationStartAction();
            notice.getPins().get(6).getValue(PinSingleSelect.class).setIndex(0);
            Task notification = service.task(notice);
            BroadcastStartAction receiver = new BroadcastStartAction();
            receiver.getPins().get(5).getValue(PinString.class).setValue(PREFIX);
            Task broadcast = service.task(receiver);
            Task battery = service.task(new BatteryStartAction());
            main(() -> {
                for (String id : service.fixtures.keySet()) {
                    assertFalse(saves.containsKey(id));
                    assertFalse(logs.containsKey(id));
                }
                service.fixtures.forEach((id, save) -> assertNull(saves.putIfAbsent(id, save)));
                state.set(null, sandbox);
                app.setService(service);
                EngineOptions.configure(true);
                return null;
            });
            network(service, listener, manual, http);
            timer(service, timed, time);
            events(service, notification, broadcast, battery);
            var after = EngineDiagnostics.snapshot();
            assertEquals(2, after.nativeRuns() - before.nativeRuns());
            assertEquals(6, after.javaRuns() - before.javaRuns());
            assertEquals(6, after.fallbacks() - before.fallbacks());
            assertEquals(before.errors(), after.errors());
        } finally {
            main(() -> {
                if (app.getService() == service) app.setService(null);
                if (state.get(null) == sandbox) state.set(null, previous);
                service.fixtures.forEach((id, save) -> saves.remove(id, save));
                EngineOptions.configure(false);
                return null;
            });
            service.worker.shutdownNow();
            assertTrue(service.worker.awaitTermination(10, TimeUnit.SECONDS));
            for (var item : service.fixtures.entrySet()) {
                item.getValue().unpin();
                assertNull(saver.getTask(item.getKey()));
                LogSave generated = logs.remove(item.getKey());
                if (generated != null) generated.destroy();
            }
        }
        assertSame(previous, TaskInfoSummary.getInstance());
        assertNull(app.getService());
        assertEquals(0, service.unexpected.get());
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(0, RustCore.activeHandles());
        Bench.emit(new JSONObject().put("kind", "triggerFinish").put("routes", 8).put("native", 2)
                .put("fallback", 6).put("alarmReschedules", service.alarms).put("fixturesRemoved", 6)
                .put("handles", RustCore.activeHandles()));
    }
}
