package top.bogey.touch_tool.service.tile;

import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.action.task.ExecuteTaskAction;
import top.bogey.touch_tool.bean.save.setting.SettingSave;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionByTaskDialog;
import top.bogey.touch_tool.utils.AppLog;

/**
 * 可配置任务磁贴：点击运行指定任务，长按选择任务（选择结果存 MMKV）。
 */
public class TaskTileService extends TileService {
    // 与桌面小部件共享的快捷任务配置
    private final static SettingSave<String> TASK_ID_SAVE = SettingSaver.TASK_QUICK_TASK_ID;

    @Override
    public void onClick() {
        super.onClick();
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null || !service.isEnabled()) {
            updateTile();
            return;
        }

        String taskId = TASK_ID_SAVE.get();
        Task task = taskId == null || taskId.isEmpty() ? null : TaskSaver.getInstance().getTask(taskId);
        if (task == null) {
            showTaskPick();
            return;
        }

        // 取任务内首个可运行开始动作：优先手动执行，其次任意启用开始动作
        StartAction startAction = null;
        for (Action action : task.getActions(StartAction.class)) {
            StartAction start = (StartAction) action;
            if (!start.isEnable()) continue;
            if (start instanceof ManualStartAction) {
                startAction = start;
                break;
            }
            if (startAction == null) startAction = start;
        }
        // 任务没有任何开始动作时没有执行入口，不执行（Task.execute 要求开始动作属于任务）
        if (startAction == null) {
            AppLog.d("磁贴", "任务没有可运行的开始动作：" + task.getTitle());
            return;
        }
        service.runTask(task, startAction);
    }

    // 说明：TileService 没有长按回调（长按由系统打开磁贴详情页），任务选择改为「未配置任务时点击弹出」
    private void showTaskPick() {
        unlockAndRun(() -> {
            SelectActionByTaskDialog dialog = new SelectActionByTaskDialog(this, action -> {
                if (action instanceof ExecuteTaskAction executeTaskAction) {
                    TASK_ID_SAVE.set(executeTaskAction.getTaskId());
                    updateTile();
                    // 同步刷新桌面小部件标题
                    top.bogey.touch_tool.service.widget.TaskWidgetProvider.refreshAll(this);
                }
            });
            showDialog(dialog);
        });
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTile();
    }

    private void updateTile() {
        Tile tile = getQsTile();
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null || !service.isEnabled()) {
            tile.setState(Tile.STATE_UNAVAILABLE);
            tile.updateTile();
            return;
        }

        String taskId = TASK_ID_SAVE.get();
        Task task = taskId == null || taskId.isEmpty() ? null : TaskSaver.getInstance().getTask(taskId);
        tile.setState(task != null ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (task != null) tile.setLabel(task.getTitle());
        tile.updateTile();
    }
}
