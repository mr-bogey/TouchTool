package top.bogey.touch_tool.ui.blueprint;

import android.app.Activity;
import android.content.res.Configuration;
import android.os.Looper;
import android.util.SparseArray;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;

import androidx.asynclayoutinflater.view.AsyncLayoutInflater;

import java.util.ArrayDeque;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinType;
import top.bogey.touch_tool.bean.save.SavedGroupSaver;
import top.bogey.touch_tool.bean.save.variable.VariableSaver;
import top.bogey.touch_tool.databinding.ViewBlueprintBinding;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.utils.ThreadUtil;

/** 每个主窗口只准备一份未使用的蓝图布局，不复用绑定过任务和 Fragment 的控件。 */
public final class BlueprintLayoutCache {
    // 一张普通卡、四个方向的针脚，及输入、输出、值针脚各一个槽位。
    private static final int[] PARTS = {R.layout.card_normal, R.layout.pin_top, R.layout.pin_bottom,
            R.layout.pin_left, R.layout.pin_slot_normal, R.layout.pin_slot_normal, R.layout.pin_slot_normal,
            R.layout.pin_right};
    private static final int PART_REQUESTS = 2;

    private Configuration configuration;
    private ViewBlueprintBinding pending;
    private final SparseArray<ArrayDeque<View>> parts = new SparseArray<>();
    private Configuration editorConfiguration;
    private boolean registryRequested;

    // 仅在主页准备。配置快照也充当请求令牌，旋转、关闭和进入蓝图后丢弃过期结果。
    public void prepare(Activity activity) {
        Configuration current = activity.getResources().getConfiguration();
        if (current.equals(configuration) || activity.isFinishing() || activity.isDestroyed()) return;
        Configuration request = new Configuration(current);
        configuration = request;
        pending = null;
        parts.clear();
        editorConfiguration = null;
        // 动作表首次访问会构造所有动作模板，提前准备可避免首帧取标题时集中初始化。
        if (!registryRequested) {
            registryRequested = true;
            ThreadUtil.execute(() -> {
                ActionInfo.getActionInfo(ActionType.MANUAL_START);
                PinInfo.getPinInfo(PinType.EXECUTE);
                VariableSaver.getInstance();
                SavedGroupSaver.getInstance();
            });
        }
        AsyncLayoutInflater inflater = new AsyncLayoutInflater(activity);
        inflater.inflate(R.layout.view_blueprint, null, (view, resource, parent) -> {
            if (configuration != request || activity.isFinishing() || activity.isDestroyed()) return;
            pending = ViewBlueprintBinding.bind(view);
        });
        FrameLayout container = new FrameLayout(activity);
        for (int i = 0; i < PART_REQUESTS; i++) preparePart(activity, request, inflater, container, i);
    }

    // 最多排入两个空壳，避免占满异步布局队列。真实父容器都是 FrameLayout 或它的子类。
    private void preparePart(Activity activity, Configuration request, AsyncLayoutInflater inflater,
                             FrameLayout container, int index) {
        inflater.inflate(PARTS[index], container, (view, resource, parent) -> {
            if (configuration != request || activity.isFinishing() || activity.isDestroyed()) return;
            ArrayDeque<View> queue = parts.get(resource);
            if (queue == null) {
                queue = new ArrayDeque<>();
                parts.put(resource, queue);
            }
            queue.add(view);
            int next = index + PART_REQUESTS;
            if (next < PARTS.length) preparePart(activity, request, inflater, container, next);
        });
    }

    // 首次直接跳转、配置变化或后台还没准备好时让页面按常规路径创建，不阻塞等待。
    public ViewBlueprintBinding take(Activity activity) {
        ViewBlueprintBinding result = activity.getResources().getConfiguration().equals(configuration) ? pending : null;
        editorConfiguration = result == null ? null : configuration;
        configuration = null;
        pending = null;
        return result;
    }

    // 预建控件只在主线程取用一次，独立主题和后台导出按自身上下文创建。
    public static View attachPart(FrameLayout parent, int resource) {
        View part = null;
        if (Looper.myLooper() == Looper.getMainLooper() && parent.getContext() instanceof MainActivity activity) {
            BlueprintLayoutCache cache = activity.getBlueprintLayout();
            ArrayDeque<View> queue = cache.parts.get(resource);
            if (queue != null && !queue.isEmpty()
                    && activity.getResources().getConfiguration().equals(cache.editorConfiguration)) {
                part = queue.removeFirst();
            }
        }
        if (part == null) part = LayoutInflater.from(parent.getContext()).inflate(resource, parent, false);
        parent.addView(part);
        return part;
    }
}
