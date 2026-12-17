package top.bogey.touch_tool.service.display;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

// 真机截图和录制用的静态画面，只打包进测试 APK。
public class DisplayTestActivity extends Activity {
    private FrameLayout content;
    private android.media.AudioTrack audio;
    private boolean touches;
    private float startX;
    private float startY;
    private boolean bent;
    private boolean multi;
    private View marker;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        content = new FrameLayout(this);
        showColor(getIntent());
        setContentView(content);
        if (getIntent().getBooleanExtra("audioProbe", false)) startSilentTrack();
        if (getIntent().getBooleanExtra("animateProbe", false)) {
            content.postOnAnimation(new Runnable() {
                int frame;

                @Override public void run() {
                    if (isDestroyed() || isFinishing()) return;
                    content.setBackgroundColor(Color.rgb(40, 70, ++frame % 200));
                    content.postOnAnimation(this);
                }
            });
        }
    }

    // 循环播放全零样本，便于从系统音频服务核实 AppOps 的实际静音状态，不发出测试音。
    private void startSilentTrack() {
        int frames = 8000;
        audio = new android.media.AudioTrack.Builder()
                .setAudioAttributes(new android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(new android.media.AudioFormat.Builder()
                        .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(8000).setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(frames * 2)
                .setTransferMode(android.media.AudioTrack.MODE_STATIC).build();
        audio.write(new short[frames], 0, frames);
        audio.setLoopPoints(0, frames, -1);
        audio.play();
    }

    @Override
    protected void onDestroy() {
        if (audio != null) audio.release();
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        showColor(intent);
    }

    private void showColor(Intent intent) {
        if (intent.getBooleanExtra("finishProbe", false)) {
            finishAndRemoveTask();
            return;
        }
        if (marker != null) {
            content.removeView(marker);
            marker = null;
        }
        if (intent.getBooleanExtra("imageProbe", false)) {
            marker = new View(this);
            marker.setBackground(new android.graphics.drawable.BitmapDrawable(getResources(), imageTarget()));
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(48, 48);
            params.leftMargin = 2060;
            params.topMargin = 400;
            content.addView(marker, params);
        }
        touches = marker != null || intent.getBooleanExtra("touches", false);
        setProbeColor(intent.getBooleanExtra("blue", false) ? Color.BLUE : Color.RED);
    }

    // 非对称图案同时校验方向与颜色，位置在横屏右侧、竖屏帧宽度之外。
    static Bitmap imageTarget() {
        Bitmap image = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        image.eraseColor(Color.WHITE);
        Canvas canvas = new Canvas(image);
        Paint paint = new Paint();
        paint.setColor(Color.BLUE);
        canvas.drawRect(5, 5, 19, 42, paint);
        paint.setColor(Color.GREEN);
        canvas.drawRect(19, 27, 38, 42, paint);
        return image;
    }

    // 触控测试连续回复纯色，在低刷新率屏上补绘，防止合成器跳过状态切换的唯一一帧。
    private void setProbeColor(int color) {
        content.setBackgroundColor(color);
        if (touches) {
            content.postInvalidateOnAnimation();
            content.postInvalidateDelayed(80);
            content.postInvalidateDelayed(160);
        }
    }

    // 用纯色回报真正收到的触摸类型，测试通过副屏截图读取。
    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (!touches) return super.dispatchTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                startX = event.getX();
                startY = event.getY();
                bent = false;
                multi = false;
            }
            case MotionEvent.ACTION_POINTER_DOWN -> multi = true;
            case MotionEvent.ACTION_MOVE -> bent |= Math.abs(event.getX() - startX) > 60;
            case MotionEvent.ACTION_UP -> {
                if (marker != null) {
                    int[] xy = new int[2];
                    marker.getLocationOnScreen(xy);
                    android.util.Log.i("VisionProbe", "up=" + event.getRawX() + "," + event.getRawY()
                            + " center=" + (xy[0] + 24) + "," + (xy[1] + 24));
                    boolean hit = Math.abs(event.getRawX() - xy[0] - 24) <= 3
                            && Math.abs(event.getRawY() - xy[1] - 24) <= 3;
                    setProbeColor(hit ? Color.GREEN : Color.MAGENTA);
                    return true;
                }
                int color = multi ? Color.CYAN : bent ? Color.GREEN
                        : Math.abs(event.getY() - startY) > 60 ? Color.BLUE
                        : event.getEventTime() - event.getDownTime() >= 500 ? Color.YELLOW : Color.WHITE;
                setProbeColor(color);
            }
            case MotionEvent.ACTION_CANCEL -> {
                if (marker != null) android.util.Log.i("VisionProbe", "cancel");
                content.setBackgroundColor(Color.MAGENTA);
            }
        }
        return true;
    }
}
