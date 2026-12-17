package top.bogey.touch_tool.bean.save.log;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;

import org.junit.Test;

import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.other.log.NormalLog;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.GsonUtil;

/** 使用同一时间戳和同一对象校验新旧完整 JSON，以及正在运行时切换路径的收尾。 */
public final class DetailLogDeviceTest {
    @Test public void jsonRoundTripAndRawBounds() {
        Task task = new Task();
        DelayAction action = new DelayAction();
        action.setDescription("测试\"\\\n\t\u0000\u2028😀");
        PinValueArea range = new PinValueArea(99, -17);
        action.getDelay().setValue(range);
        action.addPin(new Pin(new PinInteger(Integer.MIN_VALUE), 0));
        task.addAction(action);
        LogInfo row = new LogInfo(new ActionLog(89, task, action, true), true);
        row.setUid("5");
        new LogInfo(new NormalLog("子记录")).attachTo(row);
        checkJson(row);
        assertEquals(99, range.rawMin());
        assertEquals(-17, range.rawMax());
        checkJson(new LogInfo(new ActionLog(1, task, new ManualStartAction(), true)));
        checkJson(new LogInfo(new NormalLog("ordinary")));
    }

    private static void checkJson(LogInfo row) {
        String json = DetailCodec.record(row, DetailCodec.freeze(row));
        assertEquals(JsonParser.parseString(GsonUtil.toJson(row)), JsonParser.parseString(json));
        LogInfo read = GsonUtil.getAsObject(json, LogInfo.class, null);
        assertNotNull(read);
        assertEquals(row.getUid(), read.getUid());
        assertEquals(row.getChildrenFlags(), read.getChildrenFlags());
        assertEquals(row.getLog(), read.getLog());
    }

    // 长时间等待中的旧节点不能在清空后覆盖相同根编号的新节点。
    @Test public void clearWhilePendingAndSwitch() {
        var saver = LogSaver.getInstance();
        boolean java = LogSaver.FAST_DETAIL_LOG, rust = LogSaver.FAST_RUST_DETAIL_LOG;
        Task task = new Task();
        String key = task.getId();
        var save = saver.getLogSave(key);
        var delay = new DelayAction();
        task.addAction(delay);
        try {
            saver.configureFastDetail(true, false);
            var run = new TaskRunnable(task, new ManualStartAction());
            run.setDebug(true);
            run.addDebugLog(delay, 1);
            assertTrue(save.isRunning("1"));
            assertEquals(1, save.getLogCount());
            run.addLog("child");
            assertEquals(1, save.getLog("1").getChildrenFlags().size());
            saver.configureFastDetail(false, false);
            delay.getDelay().setValue(new PinValueArea(7, 9));
            run.addDebugLog(delay, -1);
            var log = (ActionLog) save.getLog("1").getLogObject();
            assertEquals(7, ((PinValueArea) log.getValues().get(delay.getDelay().getId())).getMin());
            assertEquals(1, save.getLog("1").getChildrenFlags().size());
            saver.clearLog(key);
            saver.configureFastDetail(true, true);
            run.addDebugLog(delay, 1);
            saver.clearLog(key);
            var next = new LogInfo(new NormalLog("new"), true);
            saver.append(key, next, null, true);
            run.addDebugLog(delay, -1);
            assertTrue(save.isRunning("1"));
            assertEquals("new", save.getLog("1").getLog());
            saver.finish(key, next);
            assertTrue(save.livePath().isEmpty());
            assertEquals(0, save.detailStats()[7]);
        } finally {
            saver.configureFastDetail(java, rust);
            saver.clearLog(key);
        }
    }

    // 父卡结束后异步分支的增量子节点仍可查询，不改写已收尾的父卡。
    @Test public void lateBranch() {
        var saver = LogSaver.getInstance();
        Task task = new Task();
        String key = task.getId();
        var save = saver.getLogSave(key);
        try {
            var parent = new LogInfo(new NormalLog("parent"), true);
            var branch = new LogInfo(new NormalLog("branch"), true);
            saver.append(key, parent, null, true);
            saver.append(key, branch, parent, true);
            saver.finish(key, parent);
            assertEquals(Boolean.FALSE, save.livePath().get("1"));
            for (int i = 0; i < 500; i++) {
                saver.append(key, new LogInfo(new NormalLog("child-" + i), true), branch, false);
            }
            assertEquals(500, save.runningChildren(branch.getUid(), 0).size());
            saver.finish(key, branch);
            assertTrue(save.livePath().isEmpty());
            assertEquals(1, save.getLog("1").childrenFrom(0).size());
            var ids = save.getLog(branch.getUid()).childrenFrom(0);
            assertEquals(500, ids.size());
            for (int i = 0; i < 500; i++) assertEquals("child-" + i, save.getLog(ids.get(i)).getLog());
        } finally {
            saver.clearLog(key);
        }
    }
}
