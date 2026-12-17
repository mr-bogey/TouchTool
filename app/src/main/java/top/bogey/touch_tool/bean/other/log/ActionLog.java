package top.bogey.touch_tool.bean.other.log;

import android.graphics.Bitmap;

import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.LoggerAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.save.log.DetailTrace;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.GsonUtil;

public class ActionLog extends Log {
    private final int index;

    private final String topTaskId;
    private final String taskId;
    private final String actionId;
    private final boolean execute;
    private final Map<String, PinObject> values = new LinkedHashMap<>();

    public ActionLog(int index, Task task, Action action, boolean execute) {
        super(LogType.ACTION);
        DetailTrace trace = DetailTrace.active;
        long start = trace == null ? 0 : System.nanoTime();
        this.index = index;
        this.execute = execute;
        topTaskId = task.getTopParent().getId();
        taskId = task.getId();
        actionId = action.getId();

        collect(action, trace);

        StringBuilder builder = new StringBuilder();
        if (index == -1 && action instanceof LoggerAction loggerAction) {
            builder.append(loggerAction.getLogPin().getValue().toString());
        } else {
            builder.append("[").append(index).append("] ");
            builder.append(action.getFullDescription());
        }
        log = builder.toString();
        if (trace != null) trace.add(trace.snapshot, start);
    }

    // 结束快照只要求动态值，定位、执行时序与说明沿用开始记录。
    public void finishValues(Task task, Action action) {
        if (!taskId.equals(task.getId()) || !actionId.equals(action.getId())) return;
        DetailTrace trace = DetailTrace.active;
        long start = trace == null ? 0 : System.nanoTime();
        values.clear();
        collect(action, trace);
        if (trace != null) trace.add(trace.snapshot, start);
    }

    // 只读取当前针脚，不触发上游求值。
    private void collect(Action action, DetailTrace trace) {
        for (Pin pin : action.getPins()) {
            PinBase value = pin.getValue();
            if (value instanceof PinObject pinObject) {
                // 图片不再原样进日志，缩小一下
                if (value instanceof PinImage pinImage) {
                    long thumb = trace == null ? 0 : System.nanoTime();
                    Bitmap bitmap = DisplayUtil.safeScaleBitmap(pinImage.getImage(), 100, 100);
                    PinImage copy = (PinImage) pinImage.copy();
                    copy.setImage(bitmap);
                    values.put(pin.getId(), copy);
                    if (trace != null) trace.add(trace.thumbnail, thumb);
                } else values.put(pin.getId(), pinObject);
            }
        }
    }

    // 分支沿用所属卡片的定位信息，针脚快照只在卡片本身显示。
    public ActionLog(ActionLog owner, String branch) {
        super(LogType.ACTION);
        index = owner.index;
        topTaskId = owner.topTaskId;
        taskId = owner.taskId;
        actionId = owner.actionId;
        execute = true;
        log = branch;
    }

    public ActionLog(JsonObject jsonObject) {
        super(jsonObject);
        index = GsonUtil.getAsInt(jsonObject, "index", -1);

        topTaskId = GsonUtil.getAsString(jsonObject, "topTaskId", "");
        taskId = GsonUtil.getAsString(jsonObject, "taskId", "");
        actionId = GsonUtil.getAsString(jsonObject, "actionId", "");
        execute = GsonUtil.getAsBoolean(jsonObject, "execute", true);
        values.putAll(GsonUtil.getAsObject(jsonObject, "values", TypeToken.getParameterized(LinkedHashMap.class, String.class, PinBase.class).getType(), new HashMap<>()));
    }

    public void syncLog(ActionLog log) {
        if (taskId.equals(log.taskId) && actionId.equals(log.actionId)) {
            this.values.clear();
            this.values.putAll(log.values);
        }
    }

    public int getIndex() {
        return index;
    }

    public String getTopTaskId() {
        return topTaskId;
    }

    public String getTaskId() {
        return taskId;
    }

    public String getActionId() {
        return actionId;
    }

    public boolean isExecute() {
        return execute;
    }

    public Map<String, PinObject> getValues() {
        return values;
    }
}
