package top.bogey.touch_tool.service.display;

import android.graphics.Bitmap;

import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.utils.AppLog;

// JPEG 序列按采集时间对齐任务日志，编码积压时优先保留最新画面。
public final class DisplayRecorder {
    private static final String TAG = "虚拟屏";
    private static final int QUEUE_CAPACITY = 4;
    private static final int MAX_QUEUE_BYTES = 24 * 1024 * 1024;
    private static final int MAX_FRAME_EDGE = 1920;
    private static final int MAX_FPS = 10;
    private static final int JPEG_QUALITY = 80;

    private record RecordedFrame(Bitmap bitmap, DisplaySession.FrameInfo info) {}

    private final String runId;
    private final DisplaySession session;
    private final ArrayDeque<RecordedFrame> queue = new ArrayDeque<>();
    private final DisplaySession.FrameListener frameListener = this::onFrame;
    private volatile boolean running;
    private File directory;
    private int queueBytes;
    private int droppedFrames;
    private long lastAcceptedAt = Long.MIN_VALUE;

    public DisplayRecorder(String runId, DisplaySession session) {
        this.runId = runId;
        this.session = session;
    }

    public boolean isRunning() {
        return running;
    }

    public void start() {
        if (running || !session.isUsable()) return;
        try {
            File base = MainApplication.getInstance().getExternalFilesDir("display_record");
            if (base == null) base = new File(MainApplication.getInstance().getCacheDir(), "display_record");
            String time = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(new Date());
            directory = new File(base, runId.replaceAll("[^0-9A-Za-z_-]", "_") + "_" + time);
            if (!directory.mkdirs()) throw new IOException("创建录制目录失败：" + directory);
            running = true;
            session.addRecordingListener(frameListener);
            Thread thread = new Thread(this::loop, "display-recorder");
            thread.setDaemon(true);
            thread.start();
            AppLog.d(TAG, "开始录制虚拟屏：" + directory);
        } catch (RuntimeException | IOException e) {
            stop();
            AppLog.e(TAG, "开始录制虚拟屏失败", e);
        }
    }

    // 先限速再复制，位图与会话和采集时间一起入队。
    private void onFrame(Bitmap frame, DisplaySession.FrameInfo info) {
        if (!running || info == null) return;
        long arrival = info.uptimeMillis();
        if (lastAcceptedAt != Long.MIN_VALUE && arrival - lastAcceptedAt < 1000 / MAX_FPS) return;
        lastAcceptedAt = arrival;
        int longest = Math.max(frame.getWidth(), frame.getHeight());
        Bitmap copy;
        if (longest > MAX_FRAME_EDGE) {
            float scale = MAX_FRAME_EDGE / (float) longest;
            copy = Bitmap.createScaledBitmap(frame, Math.max(1, Math.round(frame.getWidth() * scale)),
                    Math.max(1, Math.round(frame.getHeight() * scale)), true);
        } else {
            copy = frame.copy(Bitmap.Config.ARGB_8888, false);
        }
        if (copy == null) return;
        synchronized (queue) {
            if (!running || copy.getAllocationByteCount() > MAX_QUEUE_BYTES) {
                copy.recycle();
                return;
            }
            while (queue.size() >= QUEUE_CAPACITY || queueBytes + copy.getAllocationByteCount() > MAX_QUEUE_BYTES) {
                takeFrame().bitmap().recycle();
                droppedFrames++;
            }
            queue.addLast(new RecordedFrame(copy, info));
            queueBytes += copy.getAllocationByteCount();
            queue.notifyAll();
        }
    }

    private RecordedFrame takeFrame() {
        RecordedFrame frame = queue.pollFirst();
        if (frame != null) queueBytes -= frame.bitmap().getAllocationByteCount();
        return frame;
    }

    // 文件与清单只由编码线程写、关；停止后把队列里已接收的帧写完。
    private void loop() {
        int index = 0;
        try (BufferedWriter timeline = new BufferedWriter(new FileWriter(new File(directory, "timeline.jsonl")))) {
            while (true) {
                RecordedFrame frame;
                synchronized (queue) {
                    while (running && queue.isEmpty()) queue.wait();
                    frame = takeFrame();
                }
                if (frame == null) break;
                try {
                    writeFrame(frame, index++, timeline);
                } finally {
                    frame.bitmap().recycle();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            AppLog.e(TAG, "录制中止：" + directory, e);
        } finally {
            stop();
            synchronized (queue) {
                RecordedFrame leftover;
                while ((leftover = takeFrame()) != null) leftover.bitmap().recycle();
            }
            AppLog.d(TAG, "录制结束，积压丢帧=" + droppedFrames + "：" + directory);
        }
    }

    private void writeFrame(RecordedFrame frame, int index, BufferedWriter timeline) throws Exception {
        File file = new File(directory, String.format(Locale.ROOT, "frame_%05d.jpg", index));
        try (BufferedOutputStream output = new BufferedOutputStream(new FileOutputStream(file))) {
            if (!frame.bitmap().compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)) {
                throw new IOException("JPEG 编码失败");
            }
        }
        DisplaySession.FrameInfo info = frame.info();
        JSONObject item = new JSONObject();
        item.put("frame", file.getName());
        item.put("wallTime", info.wallTimeMillis());
        item.put("timestampNanos", info.timestampNanos());
        item.put("displayId", info.displayId());
        item.put("sessionId", info.sessionId());
        item.put("version", info.version());
        timeline.write(item.toString());
        timeline.newLine();
        if (index % MAX_FPS == 0) timeline.flush();
    }

    public void stop() {
        synchronized (queue) {
            running = false;
            queue.notifyAll();
        }
        session.removeFrameListener(frameListener);
    }
}
