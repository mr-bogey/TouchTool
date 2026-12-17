package top.bogey.touch_tool.debug;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.LinearLayout;
import android.widget.TextView;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.system.SendToastAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.utils.AppLog;

/**
 * debug 专用：内存里搭一张「手动执行 → 弹出提示」的任务并直接运行，用来验证提示是否真的弹出。
 * adb shell am start -n top.bogey.touch_tool.debug/top.bogey.touch_tool.debug.ToastDebugActivity
 */
public class ToastDebugActivity extends Activity {
    private final StringBuilder log = new StringBuilder();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private int tries;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 160, 48, 48);
        status = new TextView(this);
        status.setTextSize(20);
        box.addView(status);
        setContentView(box);
        // 进程刚起来时无障碍服务可能还没连上，轮询等待
        waitService();
    }

    private void waitService() {
        MainAccessibilityService service = MainApplication.getInstance().getService();
        report("try=" + (++tries) + " service=" + (service == null ? "null" : "ok") + " enabled=" + (service != null && service.isEnabled()));
        if (service != null && service.isEnabled()) {
            runToastTask(service);
            return;
        }
        if (tries >= 40) {
            report("等待服务超时，放弃");
            return;
        }
        handler.postDelayed(this::waitService, 500);
    }

    private void runToastTask(MainAccessibilityService service) {
        try {
            Task task = new Task();
            task.setTitle("debug toast task");
            ManualStartAction start = new ManualStartAction();
            SendToastAction toast = new SendToastAction();
            task.addAction(start);
            task.addAction(toast);

            for (Pin pin : toast.getPins()) {
                if (pin.getTitleId() == R.string.send_toast_action_content) {
                    pin.getValue(PinString.class).setValue("debug toast ok");
                }
            }
            Pin startOut = null, toastIn = null;
            for (Pin pin : start.getPins()) {
                if (pin.isOut() && pin.getTitleId() == R.string.pin_execute) startOut = pin;
            }
            for (Pin pin : toast.getPins()) {
                if (!pin.isOut() && pin.getTitleId() == R.string.pin_execute) toastIn = pin;
            }
            if (startOut == null || toastIn == null) {
                report("找不到执行针脚 startOut=" + startOut + " toastIn=" + toastIn);
                return;
            }
            startOut.mutualAddLink(task, toastIn);
            report("链接建立，开始运行");
            runRepeatedly(task, start, 0);
        } catch (Throwable e) {
            AppLog.e("ToastDebug", "运行失败", e);
            report("异常：" + e);
        }
    }

    // 连跑 5 次、每次间隔 1 秒，方便截图抓到提示
    private void runRepeatedly(Task task, ManualStartAction start, int index) {
        if (index >= 5) {
            report("结束");
            return;
        }
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null) return;
        report("run#" + (index + 1));
        service.runTask(task, start);
        handler.postDelayed(() -> runRepeatedly(task, start, index + 1), 1000);
    }

    private void report(String line) {
        log.append(line).append('\n');
        status.setText(log.toString());
        AppLog.d("ToastDebug", line);
    }
}
