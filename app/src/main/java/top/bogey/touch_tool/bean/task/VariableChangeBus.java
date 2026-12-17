package top.bogey.touch_tool.bean.task;

import android.os.Handler;
import android.os.Looper;

import top.bogey.touch_tool.service.TaskInfoSummary;

/**
 * 变量变化事件中心：运行期变量赋值后从这里通知出去，不侵入 Variable 基类。
 * 通知统一切到主线程再分发，保证 tryStartActions 与事件读取的主线程语义。
 */
public class VariableChangeBus {
    private static final Handler handler = new Handler(Looper.getMainLooper());

    // 变量被运行中的任务赋新值时调用：varId 为变量 id，value 为值的字符串形式
    public static void notify(String varId, String value) {
        handler.post(() -> TaskInfoSummary.getInstance().setVariableChangeInfo(varId, value));
    }

    // 固定变量的一对一投递。消息只持有变量 ID 和文本，不引用任务、动作、上下文或当前服务。
    public static final class Publisher {
        private final Handler main;

        public Publisher(String varId) {
            main = new Handler(Looper.getMainLooper(), message -> {
                TaskInfoSummary.getInstance().setVariableChangeInfo(varId, (String) message.obj);
                return true;
            });
        }

        // 与 notify 使用相同的主线程同步队列，保留每次赋值及与其他消息的交错顺序。
        public void send(String value) {
            main.obtainMessage(0, value).sendToTarget();
        }
    }
}
