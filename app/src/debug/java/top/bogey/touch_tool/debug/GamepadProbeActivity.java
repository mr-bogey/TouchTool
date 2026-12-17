package top.bogey.touch_tool.debug;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

// debug 专用手柄投递探针：记录目标屏收到的按键/轴事件，写入 files/gamepad_probe/events-<tag>.txt。
public class GamepadProbeActivity extends Activity {
    private static final String TAG = "GamepadProbe";
    private TextView status;
    private String tag = "probe";
    private File file;
    private int count;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        status = new TextView(this);
        status.setPadding(24, 24, 24, 24);
        status.setTextSize(16);
        status.setText("gamepad probe: waiting");
        setContentView(status);
        applyTag(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyTag(intent);
    }

    private void applyTag(Intent intent) {
        String value = intent == null ? null : intent.getStringExtra("tag");
        tag = value == null || value.isEmpty() ? "probe" : value;
        File dir = new File(getExternalFilesDir(null), "gamepad_probe");
        if (!dir.exists() && !dir.mkdirs()) return;
        file = new File(dir, "events-" + tag + ".txt");
        if (file.exists()) file.delete();
        count = 0;
        append("READY tag=" + tag + " display=" + getDisplay().getDisplayId());
        status.setText("gamepad probe: " + tag + " display=" + getDisplay().getDisplayId());
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        boolean gamepad = (event.getSource() & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (event.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
        if (gamepad) {
            InputDevice device = event.getDevice();
            String name = device == null ? "?" : device.getName();
            append("KEY action=" + event.getAction() + " code=" + event.getKeyCode()
                    + " source=0x" + Integer.toHexString(event.getSource())
                    + " device=" + event.getDeviceId() + " name=" + name);
            status.setText("key " + event.getKeyCode() + " " + event.getAction());
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        boolean gamepad = (event.getSource() & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (event.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
        if (gamepad) {
            InputDevice device = event.getDevice();
            String name = device == null ? "?" : device.getName();
            append("MOVE action=" + event.getAction()
                    + " source=0x" + Integer.toHexString(event.getSource())
                    + " device=" + event.getDeviceId() + " name=" + name
                    + " X=" + event.getAxisValue(MotionEvent.AXIS_X)
                    + " Y=" + event.getAxisValue(MotionEvent.AXIS_Y)
                    + " Z=" + event.getAxisValue(MotionEvent.AXIS_Z)
                    + " RZ=" + event.getAxisValue(MotionEvent.AXIS_RZ)
                    + " GAS=" + event.getAxisValue(MotionEvent.AXIS_GAS)
                    + " BRAKE=" + event.getAxisValue(MotionEvent.AXIS_BRAKE)
                    + " HATX=" + event.getAxisValue(MotionEvent.AXIS_HAT_X)
                    + " HATY=" + event.getAxisValue(MotionEvent.AXIS_HAT_Y));
            status.setText("move X=" + event.getAxisValue(MotionEvent.AXIS_X)
                    + " Z=" + event.getAxisValue(MotionEvent.AXIS_Z));
            return true;
        }
        return super.dispatchGenericMotionEvent(event);
    }

    private synchronized void append(String line) {
        count++;
        Log.i(TAG, tag + " " + line);
        status.setText("gamepad probe: " + tag + " events=" + count + "\n" + line);
        if (file == null) return;
        try (FileOutputStream stream = new FileOutputStream(file, true)) {
            stream.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }
}
