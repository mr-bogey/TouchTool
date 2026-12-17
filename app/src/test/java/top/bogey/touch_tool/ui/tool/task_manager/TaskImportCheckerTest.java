package top.bogey.touch_tool.ui.tool.task_manager;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Collections;

import top.bogey.touch_tool.ui.tool.task_manager.TaskImportChecker.Kind;
import top.bogey.touch_tool.ui.tool.task_manager.TaskImportChecker.TaskIssues;

// 导入预检：未知动作类型/整任务缺任务时能在不构造模型的情况下提前报出来
public class TaskImportCheckerTest {
    private static final TaskRecord EMPTY_RECORD = new TaskRecord(Collections.emptySet(), Collections.emptySet());

    @Test
    public void reportsUnknownTypeAndMissingTasks() {
        String json = """
                {
                  "tasks": [
                    {
                      "id": "t1",
                      "title": "父任务",
                      "actionManager": {
                        "actions": [
                          {"id": "a1", "type": "NOT_A_REAL_ACTION_TYPE", "title": "未知卡",
                           "pins": [{"links": {"p1": "a2"}}]}
                        ]
                      },
                      "taskManager": {
                        "tasks": [
                          {"id": "t2", "title": "子任务", "actionManager": {"actions": []}}
                        ]
                      }
                    }
                  ],
                  "variables": []
                }
                """;

        TaskImportChecker.Result result = TaskImportChecker.check(json, EMPTY_RECORD);

        assertTrue(result.hasProblems());
        assertTrue(result.getTasks().size() == 2);

        TaskIssues parent = result.getTasks().get(0);
        assertTrue(parent.issues.stream().anyMatch(issue -> issue.kind == Kind.UNKNOWN_TYPES && issue.count == 1));
        assertTrue(parent.issues.stream().anyMatch(issue -> issue.kind == Kind.TASK_MISSING));
        assertTrue(parent.issues.stream()
                .filter(issue -> issue.kind == Kind.UNKNOWN_TYPES)
                .anyMatch(issue -> issue.names.contains("未知卡")));

        TaskIssues child = result.getTasks().get(1);
        assertTrue(child.issues.stream().anyMatch(issue -> issue.kind == Kind.TASK_MISSING));
    }

    @Test
    public void emptyRecordWithNoRawTasksHasNoProblems() {
        assertFalse(TaskImportChecker.check("{\"tasks\":[]}", EMPTY_RECORD).hasProblems());
    }

    @Test
    public void malformedJsonDoesNotBlockImport() {
        assertFalse(TaskImportChecker.check("not-json", EMPTY_RECORD).hasProblems());
    }
}
