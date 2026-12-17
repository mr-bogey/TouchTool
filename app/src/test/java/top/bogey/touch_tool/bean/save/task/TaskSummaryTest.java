package top.bogey.touch_tool.bean.save.task;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.NotificationStartAction;

// 任务摘要：只解析 JSON 树得到列表/触发器过滤需要的最小信息
public class TaskSummaryTest {
    // 与 TaskCode.dump/Gson 的真实结构一致：动作在 actionManager.actions、标签在 tagManager.tags
    private static final String TASK_JSON = "{"
            + "\"actionManager\":{\"actions\":["
            + "{\"id\":\"a1\",\"type\":\"MANUAL_START\",\"pins\":[{\"value\":{\"type\":\"BOOLEAN\",\"value\":true}}]},"
            + "{\"id\":\"a2\",\"type\":\"DELAY\",\"pins\":[]},"
            + "{\"id\":\"a3\",\"type\":\"NOTIFICATION_START\",\"pins\":[{\"value\":{\"type\":\"BOOLEAN\",\"value\":false}}]}"
            + "]},"
            + "\"tagManager\":{\"tags\":[\"tag1\",\"tag2\"]},"
            + "\"taskManager\":{\"tasks\":[]},"
            + "\"id\":\"task-1\","
            + "\"title\":\"任务A\","
            + "\"description\":\"desc\","
            + "\"createTime\":1712345678901"
            + "}";

    @Test
    public void fromJsonReadsListFieldsWithoutBuildingTask() {
        TaskSummary summary = TaskSummary.fromJson(TASK_JSON);
        assertNotNull(summary);
        assertEquals("task-1", summary.getId());
        assertEquals("任务A", summary.getTitle());
        assertEquals("desc", summary.getDescription());
        assertEquals(2, summary.getTags().size());
        assertEquals(1712345678901L, summary.getCreateTime());
        // 动作数只算根动作（与 Task.getActions(Class) 的语义一致）
        assertEquals(3, summary.getActionCount());
        assertTrue(summary.getActionTypes().contains("MANUAL_START"));
        assertTrue(summary.getActionTypes().contains("DELAY"));
        // 搜索文本是 title-description 的小写形式，与 getFullDescription 对齐
        assertTrue(summary.getSearchText().contains("desc"));
        assertEquals(summary.getSearchText(), summary.getSearchText().toLowerCase());
    }

    @Test
    public void startActionsCarryEnableFlagFromFirstPin() {
        TaskSummary summary = TaskSummary.fromJson(TASK_JSON);
        assertNotNull(summary);
        assertEquals(2, summary.getStarts().size());
        assertEquals("a1", summary.getStarts().get(0).getActionId());
        assertTrue(summary.getStarts().get(0).isEnable());
        assertFalse(summary.getStarts().get(1).isEnable());
        // 有一个启用就算任务启用
        assertTrue(summary.isEnable());
    }

    @Test
    public void actionClassFilterUsesStoredTypes() {
        TaskSummary summary = TaskSummary.fromJson(TASK_JSON);
        assertNotNull(summary);
        assertTrue(summary.hasActionClass(ManualStartAction.class));
        assertTrue(summary.hasActionClass(NotificationStartAction.class));
        assertTrue(summary.hasActionClass(top.bogey.touch_tool.bean.action.normal.DelayAction.class));
        // 摘要里没有的类型不解析任务，直接判定不含
        assertFalse(summary.hasActionClass(top.bogey.touch_tool.bean.action.start.TimeStartAction.class));
        assertFalse(summary.hasActionClass(top.bogey.touch_tool.bean.action.image.FindImageAction.class));
    }

    @Test
    public void topLevelActionsAreStillSupported() {
        // 手工/老 JSON 可能把 actions/tags 写在顶层，迁移时同样能读出
        TaskSummary summary = TaskSummary.fromJson("{\"id\":\"t1\",\"title\":\"t\","
                + "\"tags\":[\"x\"],\"actions\":[{\"id\":\"a\",\"type\":\"MANUAL_START\",\"pins\":[]}]}");
        assertNotNull(summary);
        assertEquals(1, summary.getActionCount());
        assertEquals(1, summary.getTags().size());
        assertTrue(summary.hasActionClass(ManualStartAction.class));
    }

    @Test
    public void brokenJsonReturnsNullInsteadOfThrowing() {
        assertNull(TaskSummary.fromJson("{not json"));
        assertNull(TaskSummary.fromJson(null));
        assertNull(TaskSummary.fromJson(""));
    }

    @Test
    public void missingActionsIsAnEmptySummary() {
        TaskSummary summary = TaskSummary.fromJson("{\"id\":\"t2\",\"title\":\"空任务\"}");
        assertNotNull(summary);
        assertEquals(0, summary.getActionCount());
        assertTrue(summary.getActionTypes().isEmpty());
        assertTrue(summary.getStarts().isEmpty());
        assertFalse(summary.isEnable());
    }
}
