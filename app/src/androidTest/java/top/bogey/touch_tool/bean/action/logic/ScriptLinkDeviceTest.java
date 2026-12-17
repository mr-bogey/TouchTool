package top.bogey.touch_tool.bean.action.logic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.blueprint.code.TaskCode;

// 真机整链路契约：任务代码注入「手动执行 → 脚本 → 成功/未达成」连线后，按连线跑通并写结果
@RunWith(AndroidJUnit4.class)
public class ScriptLinkDeviceTest {
    private static final String MAIN_OK = "return 'MAIN_OK';";
    private static final String MAIN_FAIL = "return missingVariable;";

    private static class Graph {
        Task task;
        ManualStartAction start;
        ScriptAction main;
        ScriptAction ok;
        ScriptAction bad;
    }

    private Graph build(String mainScript) {
        assertNotNull(ApplicationProvider.getApplicationContext());
        assertNotNull(MainApplication.getInstance());

        Graph graph = new Graph();
        graph.task = new Task();
        graph.task.setTitle("script-link-device-test");
        graph.start = new ManualStartAction();
        graph.task.addAction(graph.start);
        graph.main = new ScriptAction();
        graph.main.getScriptPin().getValue(PinString.class).setValue(mainScript);
        graph.task.addAction(graph.main);
        graph.ok = new ScriptAction();
        graph.ok.getScriptPin().getValue(PinString.class).setValue("return 'OUT';");
        graph.task.addAction(graph.ok);
        graph.bad = new ScriptAction();
        graph.bad.getScriptPin().getValue(PinString.class).setValue("return 'ELSE';");
        graph.task.addAction(graph.bad);

        // 整条连线：手动执行 → 主脚本；主脚本 执行 → ok 脚本，未达成 → bad 脚本
        graph.start.getExecutePin().mutualAddLink(graph.task, graph.main.getInPin());
        graph.main.getOutPin().mutualAddLink(graph.task, graph.ok.getInPin());
        graph.main.getElsePin().mutualAddLink(graph.task, graph.bad.getInPin());
        return graph;
    }

    // 用任务代码 dump/apply 往返，覆盖「注入连线」的路径
    private Graph restore(Graph source) throws TaskCode.TaskCodeException {
        String code = TaskCode.dump(source.task);
        Task copy = new Task();
        copy.setId(source.task.getId());
        copy.setTitle(source.task.getTitle());
        TaskCode.apply(copy, code);

        Graph graph = new Graph();
        graph.task = copy;
        List<Action> starts = copy.getActions(ManualStartAction.class);
        assertEquals(1, starts.size());
        graph.start = (ManualStartAction) starts.get(0);
        graph.main = find(copy, source.main.getScriptPin().getValue(PinString.class).getValue());
        graph.ok = find(copy, "return 'OUT';");
        graph.bad = find(copy, "return 'ELSE';");
        assertNotNull(graph.main);
        assertNotNull(graph.ok);
        assertNotNull(graph.bad);
        return graph;
    }

    private ScriptAction find(Task task, String script) {
        for (Action action : task.getActions(ScriptAction.class)) {
            String value = ((ScriptAction) action).getScriptPin().getValue(PinString.class).getValue();
            if (script.equals(value)) return (ScriptAction) action;
        }
        return null;
    }

    private void run(Graph graph) {
        TaskRunnable runnable = new TaskRunnable(graph.task, graph.start);
        graph.start.executeNext(runnable, graph.start.getExecutePin());
    }

    // 成功：主脚本结果写返回值；执行分支的 ok 脚本跑，未达成的 bad 不跑
    @Test
    public void successBranchRunsThroughTaskCode() throws Exception {
        Graph graph = restore(build(MAIN_OK));
        run(graph);
        assertEquals("MAIN_OK", graph.main.getResultPin().getValue(PinString.class).getValue());
        assertEquals("", graph.main.getErrorPin().getValue(PinString.class).getValue());
        assertEquals("OUT", graph.ok.getResultPin().getValue(PinString.class).getValue());
        assertNull(graph.bad.getResultPin().getValue(PinString.class).getValue());
    }

    // 失败：主脚本错误写错误针脚；未达成分支的 bad 脚本跑，ok 不跑
    @Test
    public void elseBranchRunsThroughTaskCode() throws Exception {
        Graph graph = restore(build(MAIN_FAIL));
        run(graph);
        assertEquals("", graph.main.getResultPin().getValue(PinString.class).getValue());
        assertTrue(graph.main.getErrorPin().getValue(PinString.class).getValue().contains("missingVariable"));
        assertEquals("ELSE", graph.bad.getResultPin().getValue(PinString.class).getValue());
        assertNull(graph.ok.getResultPin().getValue(PinString.class).getValue());
    }
}
