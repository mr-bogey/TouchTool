package top.bogey.touch_tool.perf;

import android.content.Context;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.os.ParcelFileDescriptor;
import android.view.View;
import android.view.WindowManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Debug;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.Assume;

import java.io.File;

import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.ui.blueprint.code.TaskCode;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;

/** 只存在于测试 APK。逐样本回传，长测进程中断时主机仍保留已完成的分钟记录。 */
public final class Bench {
    public static final Bundle args = InstrumentationRegistry.getArguments();
    public static final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();

    // 部分 ROM 会冻结无前台窗口的测试进程。仅在本 Activity 生效，长测盖黑并调低窗口亮度。
    public static Activity foreground(boolean dim) throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        UiAutomation ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        try (var output = new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(
                "am start -W -n " + app.getPackageName() + "/" + MainActivity.class.getName()))) {
            output.readAllBytes();
        }
        inst.waitForIdleSync();
        Activity activity = MainApplication.getInstance().getActivity();
        if (activity == null) throw new AssertionError("无法启动测试窗口");
        inst.runOnMainSync(() -> {
            activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (dim) {
                WindowManager.LayoutParams attrs = activity.getWindow().getAttributes();
                attrs.screenBrightness = 0.01f;
                activity.getWindow().setAttributes(attrs);
                View shade = new View(activity);
                shade.setBackgroundColor(0xff000000);
                shade.setClickable(true);
                activity.addContentView(shade, new android.view.ViewGroup.LayoutParams(-1, -1));
            }
        });
        inst.waitForIdleSync();
        return activity;
    }

    // 从任务代码导出的真实延迟模板生成，先固定 ID 再加入任务索引。
    public static Task chain(int size, boolean dense) throws Exception {
        Task task = new Task();
        task.setTitle("R0-" + size);
        ManualStartAction start = new ManualStartAction();
        start.setId(new java.util.UUID(5, 0).toString());
        int index = 0;
        for (Pin pin : start.getPins()) {
            pin.setId(new java.util.UUID(6, index++).toString());
            pin.setOwnerId(start.getId());
        }
        start.setPos(-100, -100);
        task.addAction(start);
        Pin previous = start.getExecutePin();
        var template = TaskCode.newAction(ActionType.DELAY, 0, 0);
        for (int i = 0; i < size; i++) {
            DelayAction card = new DelayAction(template);
            card.setId(new java.util.UUID(1, i).toString());
            card.setUid(new java.util.UUID(3, i).toString());
            int p = 0;
            for (Pin pin : card.getPins()) {
                pin.setId(new java.util.UUID(2, 10L * i + p++).toString());
                pin.setUid(new java.util.UUID(4, 10L * i + p).toString());
                pin.setOwnerId(card.getId());
            }
            card.getDelay().setValue(new PinValueArea(0, 0));
            card.setPos((i % 100) * (dense ? 16 : 70), (i / 100) * (dense ? 10 : 50));
            task.addAction(card);
            previous.mutualAddLink(task, card.getInPin());
            previous = card.getOutPin();
        }
        return task;
    }

    // 常规 connected 测试一律跳过，压测只操作专用应用沙箱。
    public static void require(String suite) {
        Assume.assumeTrue(suite.equals(args.getString("suite")) &&
                app.getPackageName().equals("top.bogey.touch_tool.r0"));
    }

    // 保存运行环境，避免把不同设备和构建的样本混合比较。
    public static void environment() throws Exception {
        top.bogey.touch_tool.ui.blueprint.ReleaseComparison.configure();
        emit(new JSONObject().put("kind", "env").put("model", Build.MODEL)
                .put("api", Build.VERSION.SDK_INT).put("abi", Build.SUPPORTED_ABIS[0])
                .put("refreshHz", MainApplication.getInstance().getActivity().getWindowManager()
                        .getDefaultDisplay().getRefreshRate())
                .put("version", app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName)
                .put("apkBytes", new File(app.getApplicationInfo().sourceDir).length())
                .put("heapLimit", Runtime.getRuntime().maxMemory())
                .put("density", app.getResources().getDisplayMetrics().densityDpi));
    }

    // 用独立状态码传送一行 JSON，不依赖 root、run-as 或公共存储。
    public static void emit(JSONObject row) {
        try {
            top.bogey.touch_tool.ui.blueprint.ReleaseComparison.label(row);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        Bundle out = new Bundle();
        out.putString("r0", row.toString());
        InstrumentationRegistry.getInstrumentation().sendStatus(2, out);
    }

    // 读取进程累计 ART 计数。缺测用 -1，避免当成零开销。
    public static long art(String key) {
        String value = Debug.getRuntimeStat("art.gc." + key);
        return value == null ? -1 : Long.parseLong(value);
    }

    // Android 电流为电池净电流，接电时不能据此推算应用功耗。
    public static JSONObject resources() throws Exception {
        Runtime runtime = Runtime.getRuntime();
        Intent battery = app.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        PowerManager power = app.getSystemService(PowerManager.class);
        BatteryManager manager = app.getSystemService(BatteryManager.class);
        String[] threads = new File("/proc/self/task").list();
        JSONObject row = new JSONObject().put("elapsedMs", SystemClock.elapsedRealtime())
                .put("cpuMs", Process.getElapsedCpuTime()).put("threads", threads == null ? -1 : threads.length)
                .put("javaBytes", runtime.totalMemory() - runtime.freeMemory())
                .put("nativeBytes", Debug.getNativeHeapAllocatedSize()).put("pssKiB", Debug.getPss())
                .put("gc", art("gc-count")).put("gcMs", art("gc-time"))
                .put("blockingGcMs", art("blocking-gc-time")).put("alloc", art("bytes-allocated"))
                .put("thermal", Build.VERSION.SDK_INT >= 29 ? power.getCurrentThermalStatus() : -1)
                .put("currentUA", manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
                .put("chargeUAh", manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER));
        if (battery != null) row.put("tempTenthsC", battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1))
                .put("plugged", battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1))
                .put("voltageMv", battery.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1));
        return row;
    }

    // 复用真实的加法卡和取值路径，每次将上一步结果作为左输入。
    static long sum(TaskRunnable run, NumberAddAction action, int n) {
        PinDouble left = action.getPins().get(0).getValue(PinDouble.class);
        action.getPins().get(1).getValue(PinDouble.class).setValue(1d);
        double value = 0;
        for (int i = 0; i < n; i++) {
            left.setValue(value);
            value = action.<PinDouble>getPinValue(run, action.getPins().get(2)).doubleValue();
        }
        if (value != n) throw new AssertionError("累加值异常 " + value);
        return (long) value;
    }

    // 纯计算测试不注册触发器。
    static TaskRunnable context(Task task) {
        ManualStartAction start = new ManualStartAction();
        TaskRunnable run = new TaskRunnable(task, start);
        run.setDebug(false);
        run.pushStack(task, start);
        return run;
    }
}
