package top.bogey.touch_tool.ui.blueprint.selecter.select_action;

import android.content.Context;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.callback.ResultCallback;

/**
 * 只列全部存档任务的选择对话框（无任务上下文，供磁贴等入口选任务用）。
 * 点击任务时适配器返回 ExecuteTaskAction，回调里取 getTaskId()。
 */
public class SelectActionByTaskDialog extends SelectActionDialog {

    public SelectActionByTaskDialog(@NonNull Context context, ResultCallback<Action> callback) {
        super(context, new Task(), callback);
    }

    @Override
    protected GroupType[] getGroupTypes() {
        return new GroupType[]{GroupType.TASK};
    }

    @Override
    protected Map<String, List<Object>> getGroupData(GroupType groupType) {
        Map<String, List<Object>> map = new LinkedHashMap<>();
        subGroupMap.clear();
        if (groupType == GroupType.TASK) {
            // 全局任务
            List<Object> publicTasks = new ArrayList<>(TaskSaver.getInstance().getOrderTasks());
            map.put(GLOBAL, publicTasks);
            subGroupMap.put(GLOBAL, GLOBAL);
        }
        return map;
    }
}
