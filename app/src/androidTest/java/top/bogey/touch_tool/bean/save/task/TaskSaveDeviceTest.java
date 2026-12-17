package top.bogey.touch_tool.bean.save.task;

import static org.junit.Assert.*;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.google.gson.JsonObject;
import com.tencent.mmkv.MMKV;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.utils.GsonUtil;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.AbstractList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.task.Task;

@RunWith(AndroidJUnit4.class)
public class TaskSaveDeviceTest {
    // 存档保留现有标识和连线，旧数据缺标识时独立补全。非字符串值仍由 Gson 读取。
    @Test public void restoreIdentityAndLinks() {
        Task task = new Task();
        DelayAction a = new DelayAction(), b = new DelayAction();
        task.addAction(a);
        task.addAction(b);
        a.getOutPin().mutualAddLink(task, b.getInPin());
        Task restored = GsonUtil.gson.fromJson(GsonUtil.toJson(task), Task.class);
        assertEquals(task.getId(), restored.getId());
        assertEquals(task.getUid(), restored.getUid());
        DelayAction loaded = (DelayAction) restored.getAction(a.getId());
        assertEquals(a.getUid(), loaded.getUid());
        assertEquals(a.getOutPin().getId(), loaded.getOutPin().getId());
        assertEquals(a.getOutPin().getLinks(), loaded.getOutPin().getLinks());
        assertNotSame(a.getOutPin().getLinks(), loaded.getOutPin().getLinks());
        JsonObject json = GsonUtil.gson.toJsonTree(a.getOutPin()).getAsJsonObject();
        json.remove("uid");
        json.remove("id");
        json.getAsJsonObject("links").addProperty("legacy", 42);
        Pin pin = new Pin(json);
        assertEquals("42", pin.getLinks().get("legacy"));
        assertNotEquals(pin.getUid(), pin.getId());
        assertNotEquals(pin.getId(), new Pin(json).getId());
        json.addProperty("id", "");
        assertEquals("", new Pin(json).getId());
        json.remove("links");
        assertTrue(new Pin(json).getLinks().isEmpty());
    }

    // 在真实 Gson 序列化期间停住保存线程，确定性重现删除与重新创建同 ID 的竞态。
    private static final class PendingTask extends Task {
        final transient CountDownLatch entered = new CountDownLatch(1);
        final transient CountDownLatch proceed = new CountDownLatch(1);
        final List<String> probe = new AbstractList<>() {
            @Override public int size() { return 1; }

            @Override public String get(int index) {
                entered.countDown();
                try {
                    if (!proceed.await(5, TimeUnit.SECONDS)) throw new AssertionError("保存测试超时");
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                return "pending";
            }
        };
    }

    @Test public void pendingWriteCannotResurrectDeletedTask() throws Exception {
        verifyRemoval(false);
        verifyRemoval(true);
    }

    private void verifyRemoval(boolean replace) throws Exception {
        PendingTask old = new PendingTask();
        old.setTitle("旧内容");
        String id = old.getId();
        MMKV store = MMKV.mmkvWithID("blueprint-frame-test");
        TaskSave previous = new TaskSave(store, id);
        TaskSave current = new TaskSave(store, id);
        TaskSummarySaver summaries = TaskSummarySaver.getInstance();
        var executor = Executors.newSingleThreadExecutor();
        try {
            var write = executor.submit(() -> previous.writeIfChanged(old));
            assertTrue(old.entered.await(5, TimeUnit.SECONDS));
            previous.remove();
            if (replace) {
                Task fresh = new Task();
                fresh.setId(id);
                fresh.setTitle("新内容");
                assertTrue(current.setTask(fresh));
                summaries.save(current, fresh);
            }
            old.proceed.countDown();
            assertFalse(write.get(5, TimeUnit.SECONDS));
            summaries.save(previous, old);
            Task fromDisk = new TaskSave(store, id).getTask();
            if (replace) {
                assertEquals("新内容", fromDisk.getTitle());
                assertEquals("新内容", summaries.get(id).getTitle());
            } else {
                assertNull(fromDisk);
                assertNull(summaries.get(id));
            }
        } finally {
            old.proceed.countDown();
            executor.shutdownNow();
            current.remove();
            summaries.remove(id);
        }
    }

    // 首次写入普通卡片无需注册触发器，添加、删除开始动作都必须触发刷新。
    @Test
    public void originTracksSavedVersionAndTriggerChanges() {
        Task task = new Task();
        TaskSave save = new TaskSave(MMKV.mmkvWithID("blueprint-frame-test"), task.getId());
        try {
            task.setTitle("初始");
            task.addAction(new DelayAction());
            assertTrue(save.setTask(task));
            assertFalse(save.isTriggerChanged());
            Task original = save.getOriginTask();
            assertNotSame(task, original);
            task.setTitle("编辑中");
            assertSame(original, save.getOriginTask());
            assertEquals("初始", original.getTitle());
            assertTrue(save.setTask(task));
            assertFalse(save.isTriggerChanged());
            assertEquals("编辑中", save.getOriginTask().getTitle());
            ManualStartAction start = new ManualStartAction();
            task.addAction(start);
            assertTrue(save.setTask(task));
            assertTrue(save.isTriggerChanged());
            assertNotNull(save.getOriginTask().getAction(start.getId()));
            task.removeAction(start.getId());
            assertTrue(save.setTask(task));
            assertTrue(save.isTriggerChanged());
            assertNull(save.getOriginTask().getAction(start.getId()));
        } finally {
            save.remove();
        }
        assertNull(save.getOriginTask());
    }
}
