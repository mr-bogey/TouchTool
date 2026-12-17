package top.bogey.touch_tool.runtime.engine;

import android.app.Activity;
import android.app.Application;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.security.NetworkSecurityPolicy;
import android.widget.CompoundButton;

import androidx.recyclerview.widget.RecyclerView;

import com.google.gson.JsonObject;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.file.CopyFileAction;
import top.bogey.touch_tool.bean.action.network.HttpRequestAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.task.SwitchTaskAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinTaskString;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.code.TaskCode;
import top.bogey.touch_tool.ui.tool.task_manager.ImportTaskDialog;
import top.bogey.touch_tool.ui.tool.task_manager.ImportTaskDialogAdapter;
import top.bogey.touch_tool.ui.tool.task_manager.TaskImportChecker;
import top.bogey.touch_tool.ui.tool.task_manager.TaskRecord;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.TaskPackageCipher;

import static org.junit.Assert.*;

/** R15 独占测试进程。归档、前后台及系统等待各自启动，不能拿冒烟结果代替完整轮次。 */
public final class EngineAcceptanceDeviceTest {
    private boolean active;
    private static final String PREFIX = "R15-" + UUID.randomUUID();

    private Activity begin(String suite) throws Exception {
        Bench.require(suite);
        Activity activity = Bench.foreground(true);
        Bench.environment();
        assertNull(MainApplication.getInstance().getService());
        assertFalse(EngineOptions.enabled());
        assertTrue(RustCore.isAvailable());
        assertEquals(0, RustCore.activeHandles());
        active = true;
        return activity;
    }

    private static <T> T main(Callable<T> action) throws Exception {
        FutureTask<T> future = new FutureTask<>(action);
        assertTrue(new Handler(Looper.getMainLooper()).post(future));
        return future.get(15, TimeUnit.SECONDS);
    }

    @After public void finish() throws Exception {
        if (!active) return;
        EngineOptions.configure(false);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(0, EngineDiagnostics.snapshot().cachedBytes());
        assertEquals(0, RustCore.activeHandles());
        Bench.emit(new JSONObject().put("kind", "release").put("handles", RustCore.activeHandles()));
    }

    // 使用真实导入组件。仅勾选本次导出的两个任务，禁止导入标签及外部变量。
    private static void install(Activity activity, String json, boolean copy) throws Exception {
        TaskRecord record = GsonUtil.getAsObject(json, TaskRecord.class, null);
        assertNotNull(record);
        assertEquals(2, record.tasks().size());
        assertTrue(record.variables().isEmpty());
        assertFalse(TaskImportChecker.check(json, record).hasProblems());
        main(() -> {
            ImportTaskDialog view = new ImportTaskDialog(activity, record);
            CompoundButton copyButton = view.findViewById(R.id.importCopy);
            copyButton.setChecked(copy);
            CompoundButton tags = view.findViewById(R.id.importTag);
            tags.setChecked(false);
            RecyclerView list = view.findViewById(R.id.selectionBox);
            ((ImportTaskDialogAdapter) list.getAdapter()).selectAll();
            view.importTask();
            return null;
        });
        assertTrue(TaskSaver.getInstance().flush(10000));
    }

    // 私有缓存实际 URI 往返，文件名为本次随机值，结束时只删除本次文件。
    private static byte[] file(String ext, byte[] bytes) throws Exception {
        String name = PREFIX + ext;
        Path path = Bench.app.getCacheDir().toPath().resolve(AppUtil.TASK_DIR_NAME).resolve(name);
        assertFalse(Files.exists(path));
        try {
            Uri uri = AppUtil.writeCacheFile(Bench.app, AppUtil.TASK_DIR_NAME, name, bytes);
            assertNotNull(uri);
            byte[] result = AppUtil.readFile(Bench.app, uri);
            assertArrayEquals(bytes, result);
            return result;
        } finally {
            Files.deleteIfExists(path);
        }
    }

    // 限定初始清单外且带本次随机标题的任务。即使导入途中断言失败也能收回全部新副本。
    private static List<Task> created(Set<String> before) {
        TaskSaver saver = TaskSaver.getInstance();
        return saver.getTaskIds().stream().filter(id -> !before.contains(id))
                .map(saver::getTask).filter(task -> task != null && task.getTitle().startsWith(PREFIX)).toList();
    }

    @Test public void persistence() throws Exception {
        Activity activity = begin("persistence");
        TaskSaver saver = TaskSaver.getInstance();
        Set<String> before = new HashSet<>(saver.getTaskIds());
        Task task = Bench.chain(3, false);
        task.setTitle(PREFIX + "-run");
        Task reference = new Task();
        reference.setTitle(PREFIX + "-ref");
        SwitchTaskAction link = new SwitchTaskAction();
        link.getPins().get(2).getValue(PinTaskString.class).setValue(task.getId());
        reference.addAction(link);
        assertFalse(before.contains(task.getId()));
        assertFalse(before.contains(reference.getId()));
        TaskRecord record = new TaskRecord(Set.of(task, reference), Set.of());
        byte[] json = GsonUtil.toJson(record).getBytes(StandardCharsets.UTF_8);
        byte[] plain = file(".tt", json);
        assertFalse(TaskPackageCipher.isEncrypted(plain));
        String pass = UUID.randomUUID().toString();
        byte[] sealed = file(".ttp", TaskPackageCipher.encrypt(json, pass));
        assertTrue(TaskPackageCipher.isEncrypted(sealed));
        byte[] decrypted = TaskPackageCipher.decrypt(sealed, pass);
        assertArrayEquals(json, decrypted);
        try {
            install(activity, new String(plain, StandardCharsets.UTF_8), false);
            assertEquals(2, created(before).size());
            String old = saver.readTaskJson(task.getId());
            assertNotNull(old);
            install(activity, new String(decrypted, StandardCharsets.UTF_8), true);
            List<Task> imported = created(before);
            assertEquals(4, imported.size());
            assertEquals(old, saver.readTaskJson(task.getId()));
            Task copy = imported.stream().filter(t -> t.getTitle().equals(Bench.app.getString(
                    R.string.copy_title, task.getTitle()))).findFirst().orElseThrow();
            Task copiedRef = imported.stream().filter(t -> t.getTitle().equals(Bench.app.getString(
                    R.string.copy_title, reference.getTitle()))).findFirst().orElseThrow();
            assertNotEquals(task.getId(), copy.getId());
            assertEquals(copy.getId(), copiedRef.getActions().get(0).getPins().get(2)
                    .getValue(PinTaskString.class).getValue());
            assertEquals(task.getId(), saver.getTask(reference.getId()).getActions().get(0).getPins().get(2)
                    .getValue(PinTaskString.class).getValue());
            for (Task item : imported) {
                Task disk = GsonUtil.getAsObject(saver.readTaskJson(item.getId()), Task.class, null);
                assertEquals(item.getId(), disk.getId());
                assertEquals(item.getTitle(), disk.getTitle());
            }
            Bench.emit(new JSONObject().put("kind", "archive").put("roots", 2).put("copies", 2)
                    .put("plainBytes", plain.length).put("encryptedBytes", sealed.length));
            for (boolean rust : new boolean[]{false, true}) editDuringRun(copy.copy(), rust);
        } finally {
            main(() -> {
                for (Task item : created(before)) saver.removeTask(item.getId());
                return null;
            });
            assertTrue(saver.flush(10000));
            assertTrue(created(before).isEmpty());
            assertTrue(saver.getTaskIds().containsAll(before));
        }
    }

    private static void await(CountDownLatch signal) {
        try {
            assertTrue("阶段信号超时", signal.await(15, TimeUnit.SECONDS));
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }

    private static Task execute(Task task, TaskRunnable run, int count, String path) {
        run.setDebug(false);
        task.execute(run, (ManualStartAction) task.getActions().get(0), ok -> assertTrue(ok));
        assertFalse(run.isStopped());
        assertEquals(run.getExecutionFallback(), path, run.getExecutionPath());
        assertEquals(count, run.getProgress());
        return run.getTask();
    }

    private static Task execute(Task task, int count, String path) {
        return execute(task, new TaskRunnable(task, (ManualStartAction) task.getActions().get(0)), count, path);
    }

    private static void delay(Task task, int index, int ms) {
        ((DelayAction) task.getActions().get(index)).getDelay().setValue(new PinValueArea(ms, ms));
    }

    private static void checkDelay(Task task, int ms) {
        DelayAction delay = (DelayAction) task.getActions().get(3);
        assertEquals(ms, delay.getDelay().getValue(PinValueArea.class).getRandomValue());
    }

    // 首步进入后再从任务代码改第三步。旧实例读原常量，新实例读新常量，错误 ID 不得部分写入。
    private static void editDuringRun(Task task, boolean rust) throws Exception {
        EngineOptions.configure(rust);
        String path = rust ? "RUST_VM" : "JAVA";
        delay(task, 3, 4);
        CountDownLatch entered = new CountDownLatch(1), resume = new CountDownLatch(1);
        AtomicInteger slept = new AtomicInteger();
        TaskRunnable run = new TaskRunnable(task, (ManualStartAction) task.getActions().get(0)) {
            @Override public void addExecuteProgress(Action action) {
                super.addExecuteProgress(action);
                if (getProgress() == 1) {
                    entered.countDown();
                    EngineAcceptanceDeviceTest.await(resume);
                }
            }
            @Override public void sleep(long time) {
                slept.addAndGet((int) time);
                super.sleep(time);
            }
        };
        FutureTask<Task> work = new FutureTask<>(() -> execute(task, run, 3, path));
        Thread worker = new Thread(work, "R15-edit");
        worker.start();
        try {
            await(entered);
            Task edited = task.copy();
            delay(edited, 3, 11);
            String code = TaskCode.dump(edited);
            main(() -> {
                TaskCode.apply(task, code);
                return null;
            });
            checkDelay(task, 11);
            JsonObject invalid = TaskCode.parseDocument(code);
            invalid.addProperty("id", UUID.randomUUID().toString());
            invalid.addProperty("title", "禁止部分提交");
            try {
                TaskCode.apply(task, TaskCode.writeDocument(invalid));
                fail("错误根任务 ID 被接受");
            } catch (TaskCode.TaskCodeException expected) {
                assertEquals(edited.getTitle(), task.getTitle());
                checkDelay(task, 11);
            }
        } finally {
            resume.countDown();
            worker.join(10000);
            if (worker.isAlive()) worker.interrupt();
        }
        checkDelay(work.get(5, TimeUnit.SECONDS), 4);
        assertEquals(4, slept.get());
        checkDelay(execute(task, 3, path), 11);
        Bench.emit(new JSONObject().put("kind", "edit").put("path", path)
                .put("oldMs", slept.get()).put("newMs", 11).put("steps", 3));
    }

    // 仅记录目标应用主窗口事件，不获取后台其它任务、窗口、文本或截图。
    private static final class Lifecycle implements Application.ActivityLifecycleCallbacks {
        volatile CountDownLatch stopped, resumed;
        volatile Activity front;
        void reset(Activity current) {
            front = current;
            stopped = new CountDownLatch(1);
            resumed = new CountDownLatch(1);
        }
        @Override public void onActivityStopped(Activity activity) {
            if (front == activity) stopped.countDown();
        }
        @Override public void onActivityResumed(Activity activity) {
            if (activity instanceof MainActivity && stopped.getCount() == 0) resumed.countDown();
        }
        @Override public void onActivityStarted(Activity activity) { }
        @Override public void onActivityCreated(Activity activity, Bundle state) { }
        @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
        @Override public void onActivityPaused(Activity activity) { }
        @Override public void onActivityDestroyed(Activity activity) { }
    }

    @Test public void switches() throws Exception {
        Activity activity = begin("switches");
        int rounds = Integer.parseInt(Bench.args.getString("rounds", "100"));
        assertTrue(rounds > 0 && rounds <= 100);
        MainApplication app = MainApplication.getInstance();
        EngineOptions.configure(true);
        Task task = Bench.chain(1000, false);
        execute(task, 1000, "RUST_VM");
        Lifecycle events = new Lifecycle();
        events.reset(activity);
        app.registerActivityLifecycleCallbacks(events);
        try {
            for (int i = 1; i <= rounds; i++) {
                Activity current = activity;
                events.reset(current);
                assertEquals(Bench.app.getPackageName(), current.getPackageName());
                long start = SystemClock.elapsedRealtime();
                assertTrue(main(() -> current.moveTaskToBack(true)));
                await(events.stopped);
                long stopped = SystemClock.elapsedRealtime();
                activity = Bench.foreground(false);
                await(events.resumed);
                long completed = SystemClock.elapsedRealtime();
                assertTrue(activity instanceof MainActivity);
                execute(task, 1000, "RUST_VM");
                var engine = EngineDiagnostics.snapshot();
                assertEquals(0, engine.activeRuns());
                assertTrue(RustCore.activeHandles() <= 1);
                Bench.emit(new JSONObject().put("kind", "switch").put("cycle", i)
                        .put("backgroundMs", stopped - start).put("foregroundMs", completed - stopped)
                        .put("sameActivity", current == activity).put("steps", 1000).put("path", "RUST_VM")
                        .put("handles", RustCore.activeHandles()).put("resources", Bench.resources()));
            }
        } finally {
            app.unregisterActivityLifecycleCallbacks(events);
        }
    }

    private static Task with(ExecuteAction... actions) throws Exception {
        Task task = Bench.chain(0, false);
        var output = ((ManualStartAction) task.getActions().get(0)).getExecutePin();
        for (ExecuteAction action : actions) {
            task.addAction(action);
            output.mutualAddLink(task, action.getInPin());
            output = action.getOutPin();
        }
        return task;
    }

    // 单独计时业务等待，记录每次实际进入的动作。完整任务的剩余时间仍包含启动和收尾。
    private static final class Probe extends TaskRunnable {
        long sleepNs, waitNs;
        int sleeps;
        final long[] entered = new long[4];
        final Task original;

        Probe(Task task) {
            super(task, (ManualStartAction) task.getActions().get(0));
            original = task;
        }

        @Override public void addExecuteProgress(Action action) {
            int i = getProgress() + 1;
            assertEquals(original.getActions().get(i).getId(), action.getId());
            entered[i] = System.nanoTime();
            super.addExecuteProgress(action);
        }

        @Override public void sleep(long ms) {
            long start = System.nanoTime();
            super.sleep(ms);
            if (ms > 0) {
                sleepNs += System.nanoTime() - start;
                sleeps++;
            }
        }

        @Override public void await() {
            long start = System.nanoTime();
            super.await();
            waitNs += System.nanoTime() - start;
        }
    }

    // 只复制本次隔离窗口内的黑色遮罩区域。首帧交付后立即释放，绝不保存图像。
    private static long pixelCopy(Activity activity) throws Exception {
        var bitmap = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888);
        CountDownLatch done = new CountDownLatch(1);
        AtomicInteger result = new AtomicInteger(-1);
        long start = main(() -> {
            assertEquals(Bench.app.getPackageName(), activity.getPackageName());
            assertTrue(activity.hasWindowFocus());
            int[] p = new int[2];
            var content = activity.findViewById(android.R.id.content);
            content.getLocationInWindow(p);
            int x = p[0] + content.getWidth() / 2, y = p[1] + content.getHeight() / 2;
            long begin = System.nanoTime();
            android.view.PixelCopy.request(activity.getWindow(), new android.graphics.Rect(x, y, x + 32, y + 32),
                    bitmap, status -> {
                        result.set(status);
                        done.countDown();
                    }, new Handler(Looper.getMainLooper()));
            return begin;
        });
        await(done);
        long ns = System.nanoTime() - start;
        try {
            assertEquals(android.view.PixelCopy.SUCCESS, result.get());
            assertEquals(android.graphics.Color.BLACK, bitmap.getPixel(16, 16));
        } finally {
            bitmap.recycle();
        }
        return ns;
    }

    // 应用真实 HTTP 请求卡保留 Java 实现。只在系统允许直连本地回环时运行。
    private static boolean localNetwork() {
        var uri = java.net.URI.create("http://127.0.0.1/");
        var proxy = java.net.ProxySelector.getDefault();
        return NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(uri.getHost())
                && (proxy == null || proxy.select(uri).stream().allMatch(p -> p.type() == java.net.Proxy.Type.DIRECT));
    }

    private static void request(int round, boolean rust) throws Exception {
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            listener.setSoTimeout(7000);
            String expected = "/" + UUID.randomUUID();
            String endpoint = "http://127.0.0.1:" + listener.getLocalPort() + expected;
            HttpRequestAction request = new HttpRequestAction();
            request.getPins().get(3).getValue(PinString.class).setValue(endpoint);
            request.getPins().get(6).getValue(PinInteger.class).setValue(5);
            Task task = with(request);
            Probe run = new Probe(task);
            FutureTask<Long> response = new FutureTask<>(() -> {
                try (Socket peer = listener.accept()) {
                    peer.setSoTimeout(5000);
                    assertTrue(peer.getInetAddress().isLoopbackAddress());
                    var input = new BufferedReader(new InputStreamReader(peer.getInputStream(), StandardCharsets.US_ASCII));
                    assertEquals("GET " + expected + " HTTP/1.1", input.readLine());
                    String line;
                    while ((line = input.readLine()) != null && !line.isEmpty()) { /* 读到正文位置 */ }
                    long start = System.nanoTime();
                    SystemClock.sleep(40);
                    String reply = "HTTP/1.1 200 OK\r\nContent-Length: 4\r\nConnection: close\r\n\r\nr15!";
                    peer.getOutputStream().write(reply.getBytes(StandardCharsets.US_ASCII));
                    return System.nanoTime() - start;
                }
            });
            Thread server = new Thread(response, "R15-loopback");
            Handler watchdog = new Handler(Looper.getMainLooper());
            Runnable timeout = run::stop;
            assertTrue(watchdog.postDelayed(timeout, 12000));
            server.start();
            try {
                long begin = System.nanoTime();
                Task copy = execute(task, run, 1, rust ? "JAVA_FALLBACK" : "JAVA");
                long wall = System.nanoTime() - begin;
                long peer = response.get(8, TimeUnit.SECONDS);
                var result = copy.getActions().get(1).getPins();
                assertEquals(200, result.get(7).getValue(PinInteger.class).intValue());
                assertEquals("r15!", result.get(9).getValue(PinString.class).getValue());
                assertTrue(run.waitNs > 0 && run.waitNs < wall);
                Bench.emit(new JSONObject().put("kind", "network").put("round", round)
                        .put("path", run.getExecutionPath()).put("wallNs", wall)
                        .put("awaitNs", run.waitNs).put("peerNs", peer).put("steps", 1));
            } finally {
                watchdog.removeCallbacks(timeout);
                listener.close();
                server.join(8000);
                assertFalse(server.isAlive());
                LogSaver.getInstance().clearLog(task.getId());
            }
        }
    }

    @Test public void waits() throws Exception {
        Activity activity = begin("waits");
        // 等待黑色遮罩成为可拷贝的窗口表面，不把首次布局计入时延。
        long limit = SystemClock.elapsedRealtime() + 5000;
        while (!main(activity::hasWindowFocus) && SystemClock.elapsedRealtime() < limit) SystemClock.sleep(30);
        CountDownLatch visible = new CountDownLatch(1);
        main(() -> {
            var decor = activity.getWindow().getDecorView();
            decor.postOnAnimation(() -> decor.postOnAnimation(visible::countDown));
            return null;
        });
        await(visible);
        int rounds = Integer.parseInt(Bench.args.getString("rounds", "4"));
        assertTrue(rounds >= 1 && rounds <= 10);
        boolean network = localNetwork();
        Path root = Files.createTempDirectory(Bench.app.getCacheDir().toPath(), "R15-wait-");
        Path input = root.resolve("from"), output = root.resolve("to");
        try {
            byte[] bytes = new byte[256 * 1024];
            new java.util.Random(15).nextBytes(bytes);
            Files.write(input, bytes);
            CopyFileAction copy = new CopyFileAction();
            copy.getPins().get(2).setValue(new PinString(input.toString()));
            copy.getPins().get(3).setValue(new PinString(output.toString()));
            Task task = with(new DelayAction(), copy, new DelayAction());
            delay(task, 1, 35);
            delay(task, 3, 0);
            for (int round = 0; round < rounds; round++) {
                for (int side = 0; side < 2; side++) {
                    boolean rust = (round + side) % 2 == 1;
                    EngineOptions.configure(rust);
                    Files.deleteIfExists(output);
                    long pixelNs = pixelCopy(activity);
                    Probe run = new Probe(task);
                    long start = System.nanoTime();
                    execute(task, run, 3, rust ? "RUST_VM" : "JAVA");
                    long wall = System.nanoTime() - start;
                    assertEquals(1, run.sleeps);
                    assertTrue(run.sleepNs > 0 && run.sleepNs <= wall);
                    assertArrayEquals(bytes, Files.readAllBytes(output));
                    long copyNs = run.entered[3] - run.entered[2];
                    assertTrue(copyNs > 0 && run.sleepNs + copyNs <= wall);
                    Bench.emit(new JSONObject().put("kind", "wait").put("round", round)
                            .put("path", run.getExecutionPath()).put("wallNs", wall).put("steps", 3)
                            .put("sleepNs", run.sleepNs).put("copyStepNs", copyNs)
                            .put("pixelCopyNs", pixelNs).put("network", network));
                    if (network) request(round, rust);
                }
            }
        } finally {
            Files.deleteIfExists(output);
            Files.deleteIfExists(input);
            Files.deleteIfExists(root);
        }
    }
}
