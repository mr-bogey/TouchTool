package top.bogey.touch_tool.service.display;

import static org.junit.Assert.*;

import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.BatteryManager;
import android.os.Debug;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;

import androidx.test.platform.app.InstrumentationRegistry;

import com.google.gson.Gson;

import org.junit.Test;

import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.image.FindImageAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.vision.VisionBatch;
import top.bogey.touch_tool.vision.VisionEngine;
import top.bogey.touch_tool.vision.VisionSequence;

// 仅按显式参数运行。每分钟写一次检查点，意外退出不能冒充完整时长。
public class VisionEnduranceDeviceTest {
    private final MainApplication app = MainApplication.getInstance();
    private final Gson json = new Gson();
    private FileWriter log;
    private long start, checkpoint, previousCpu;
    private final ArrayList<Long> latency = new ArrayList<>();
    private long loops, frames, cacheId, cacheBytes;

    // 记录 CPU 时间、两类堆、PSS、温度、热状态和时延分位数。
    private void record(String kind) throws Exception {
        long now = SystemClock.elapsedRealtime(), cpu = Process.getElapsedCpuTime();
        if (kind.equals("minute") && now - checkpoint < 60000) return;
        var state = app.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        long[] values = latency.stream().mapToLong(Long::longValue).sorted().toArray();
        int n = values.length;
        var runtime = Runtime.getRuntime();
        var power = app.getSystemService(PowerManager.class);
        log.write(json.toJson(new Object[]{kind, System.currentTimeMillis(), now-start, loops, frames,
                now-checkpoint, cpu-previousCpu, Debug.getPss(), runtime.totalMemory()-runtime.freeMemory(),
                Debug.getNativeHeapAllocatedSize(), state == null ? -1 : state.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,-1),
                power.getCurrentThermalStatus(), n, n == 0 ? 0 : values[(n-1)/2], n == 0 ? 0 : values[(n*95-1)/100],
                n == 0 ? 0 : values[n-1], Debug.getRuntimeStat("art.gc.gc-count"), cacheId, cacheBytes}) + "\n");
        log.flush();
        checkpoint = now;
        previousCpu = cpu;
        latency.clear();
    }

    // 按单调时钟限速，睡眠或进程冻结造成的长空档使本轮失败。
    private void repeat(int seconds, int gap, Step step) throws Exception {
        start = checkpoint = SystemClock.elapsedRealtime();
        previousCpu = Process.getElapsedCpuTime();
        record("start");
        long last = start;
        File cancel = new File(app.getCacheDir(), "vision-stop");
        while (SystemClock.elapsedRealtime() - start < seconds * 1000L) {
            long now = SystemClock.elapsedRealtime();
            assertTrue("测试暂停超过 15 秒", now-last < 15000);
            last = now;
            if (loops % 10 == 0) assertFalse("收到停止请求", cancel.exists());
            long begin = System.nanoTime();
            step.run((int) loops);
            latency.add(System.nanoTime()-begin);
            ++loops;
            record("minute");
            long wait = gap - (SystemClock.elapsedRealtime()-now);
            if (wait > 0) SystemClock.sleep(wait);
        }
        assertTrue(loops > 0);
        record("end");
    }

    private interface Step { void run(int index) throws Exception; }

    // 固定、消失、移动、批量与淘汰都使用独立位置真值，每轮检查。
    private void memoryScene(String scene, int seconds) throws Exception {
        boolean evict = scene.equals("evict"), absent = scene.equals("absent");
        int side = evict ? 256 : 48;
        Bitmap src = Bitmap.createBitmap(side+96,side+48,Bitmap.Config.ARGB_8888);
        Bitmap target = evict ? Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888) : DisplayTestActivity.imageTarget();
        var sequence = new VisionSequence();
        var options = VisionEngine.Options.reference(90, 1, null);
        var items = new ArrayList<VisionBatch.Item>();
        Canvas canvas = new Canvas(src);
        try {
            if (scene.equals("multiple")) {
                for (int i=0; i<49; i++) {
                    var other = Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888);
                    other.eraseColor(Color.rgb(i,255,255));
                    items.add(new VisionBatch.Item(other, options, 0));
                }
                items.add(new VisionBatch.Item(target, options, 0));
            }
            repeat(seconds, items.isEmpty() ? 100 : 250, i -> {
                int x = scene.equals("track") ? Math.abs(i%192-96) : 32;
                if (evict) {
                    // 同一对象每次修改内容，累计工作集超出缓存预算。
                    target.eraseColor(Color.WHITE);
                    var paint = new android.graphics.Paint();
                    paint.setColor(Color.BLUE);
                    new Canvas(target).drawRect(32,32,168,168,paint);
                    target.setPixel(0,0,Color.rgb(i & 255, i>>8 & 255, i>>16 & 255));
                }
                if (i == 0 || evict || scene.equals("track")) {
                    src.eraseColor(Color.BLACK);
                    if (!absent) canvas.drawBitmap(target, x, 20, null);
                }
                Rect truth = new Rect(x,20,x+side,20+side);
                if (!items.isEmpty()) {
                    var hits = VisionBatch.search(src,items,VisionBatch.Policy.EACH,50,null).hits();
                    assertEquals(1,hits.size());
                    assertEquals(49,hits.get(0).index());
                    assertEquals(truth,hits.get(0).match().area);
                } else {
                    var request = new VisionEngine.Request(src,target,options,null,null);
                    var result = evict ? VisionEngine.search(request) :
                            sequence.search(this,0,0,scene.equals("track"),request);
                    if (absent) assertNull(result.first());
                    else assertEquals(truth,result.first().area);
                }
                if (evict) {
                    // 缓存已满时第二次请求才会准入。验证同一对象的新像素确实替换了旧项。
                    long[] probe = new long[4];
                    assertTrue(top.bogey.touch_tool.utils.VisionBaselineDeviceTest.comparePattern(target,false,probe));
                    assertTrue(probe[2] > cacheId);
                    cacheId = probe[2];
                    cacheBytes = probe[3];
                    assertTrue(cacheBytes > 0 && cacheBytes <= 32L*1024*1024);
                }
                frames++;
            });
        } finally {
            for (var item : items) if (item.template()!=target) item.template().recycle();
            target.recycle();
            src.recycle();
        }
    }

    // 挂机使用真实任务线程、Shizuku 屏幕和默认卡片，双屏只读取两个测试页面。
    private void actual(boolean dual, int seconds) throws Throwable {
        var ins = InstrumentationRegistry.getInstrumentation();
        String launch = "am start -W -n " + ins.getContext().getPackageName() + "/" + DisplayTestActivity.class.getName();
        var automation = ins.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        try {
            if (dual) {
                shell(automation, launch);
                long deadline = SystemClock.uptimeMillis()+15000;
                while (app.getService() == null && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(100);
                assertNotNull(app.getService());
            }
            SystemClock.sleep(1000);
            DisplayContractTest.connectRequestedChannel();
            SystemClock.sleep(1000);
            DisplayContractTest.runVirtualTask(DisplayProfile.custom(720,1600,320), (task, service) -> {
                int id = task.requireDisplay();
                assertTrue(id > 0);
                assertTrue(service.runCommandOnDisplay(id, launch+" --activity-multiple-task --ez blue true").getResult());
                SystemClock.sleep(1000);
                var find = new FindImageAction();
                Bitmap blue = Bitmap.createBitmap(24,24,Bitmap.Config.ARGB_8888);
                blue.eraseColor(Color.BLUE);
                var red = Bitmap.createBitmap(24,24,Bitmap.Config.ARGB_8888);
                red.eraseColor(Color.RED);
                Rect box = new Rect(348,788,372,812);
                try {
                    for (var pin : find.getPins()) {
                        if (pin.getTitleId()==R.string.find_image_action_template) pin.getValue(PinImage.class).setImage(blue);
                        if (pin.getTitleId()==R.string.vision_area) pin.getValue(PinArea.class).setValue(box);
                    }
                    long[] version = {-1};
                    repeat(seconds, dual ? 500 : 200, i -> {
                        assertEquals(id,task.getDisplayId());
                        assertTrue(find.find(task));
                        for (var pin : find.getPins()) if (pin.getTitleId()==R.string.pin_area)
                            assertEquals(box,pin.getValue(PinArea.class).getValue());
                        frames++;
                        if (dual) try (var frame=app.getService().acquireScreenFrame()) {
                            assertTrue(frame.version()>version[0]);
                            version[0]=frame.version();
                            Bitmap image=frame.bitmap();
                            int x=image.getWidth()/2, y=image.getHeight()/2;
                            assertEquals(Color.RED,image.getPixel(x,y));
                            Rect center = new Rect(x-12,y-12,x+12,y+12);
                            var params=VisionEngine.Options.reference(98,1,center);
                            assertEquals(center, VisionEngine.search(image,red,params,null).first().area);
                            frames++;
                        }
                    });
                } finally {
                    blue.recycle();
                    red.recycle();
                }
            });
        } finally {
            DisplayContractTest.restoreMode();
            if (dual) shell(automation,launch+" --ez finishProbe true");
        }
    }

    // 主屏只打开和关闭自带无隐私测试页。
    private static void shell(android.app.UiAutomation automation, String command) throws Exception {
        try (var in = new android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))) {
            byte[] buffer = new byte[512];
            while (in.read(buffer) >= 0) { /* 等命令完成 */ }
        }
    }

    @Test public void endurance() throws Throwable {
        var args = InstrumentationRegistry.getArguments();
        String scene = args.getString("visionEndurance");
        if (scene == null) return;
        int seconds = switch (scene) {
            case "fixed", "absent" -> 1800;
            case "multiple", "track", "dual" -> 3600;
            case "evict" -> 7200;
            case "idle" -> 28800;
            default -> throw new IllegalArgumentException(scene);
        };
        System.loadLibrary("native");
        if ("true".equals(args.getString("shortRun"))) seconds = 8;
        try (var file = new FileWriter(new File(app.getCacheDir(),"vision-endurance.jsonl"))) {
            log = file;
            if (scene.equals("dual") || scene.equals("idle")) actual(scene.equals("dual"),seconds);
            else memoryScene(scene,seconds);
        }
    }
}
