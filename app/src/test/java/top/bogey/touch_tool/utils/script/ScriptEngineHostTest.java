package top.bogey.touch_tool.utils.script;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.script.api.TestApi;

// 脚本沙箱（C2 安全评审清单）：死循环中止、反射/文件/进程逃逸被拒、普通脚本可用、指令与时间双上限
public class ScriptEngineHostTest {
    // 简单脚本可用，返回值为字符串
    @Test
    public void simpleScriptReturnsValue() {
        ScriptEngineHost.Result result = ScriptEngineHost.execute("var a = 1 + 2; a * 10;", Map.of(), 3000, null);
        assertTrue(result.error, result.success());
        assertTrue(result.value.contains("30"));
    }

    // 绑定对象的方法在脚本里可调用（白名单内的脚本 API 类）
    @Test
    public void bindingsAreCallable() {
        ScriptEngineHost.Result result = ScriptEngineHost.execute("api.greet('world');", Map.of("api", new TestApi()), 3000, null);
        assertTrue(result.error, result.success());
        assertTrue(result.value.contains("hello world"));
    }

    // 函数体模式：脚本顶层可以直接 return，返回值即结果
    @Test
    public void functionBodySupportsReturn() {
        ScriptEngineHost.Result result = ScriptEngineHost.executeFunction("var a = 20; return a + 22;", Map.of(), 3000, null);
        assertTrue(result.error, result.success());
        assertEquals("42", result.value);
    }

    // 函数体模式：没有 return 时结果为 undefined（卡片显示为无返回值）
    @Test
    public void functionBodyWithoutReturnIsUndefined() {
        ScriptEngineHost.Result result = ScriptEngineHost.executeFunction("var a = 1;", Map.of(), 3000, null);
        assertTrue(result.error, result.success());
        assertEquals("undefined", result.value);
    }

    // ES6 常用语法：let/const、箭头函数、模板字符串
    @Test
    public void es6SyntaxIsSupported() {
        String script = "const list = [1, 2, 3]; let sum = list.map(x => x * 2).reduce((a, b) => a + b, 0); return `${sum}`;";
        ScriptEngineHost.Result result = ScriptEngineHost.executeFunction(script, Map.of(), 3000, null);
        assertTrue(result.error, result.success());
        assertEquals("12", result.value);
    }

    // 函数体模式同样受沙箱限制：反射 / 文件 / 进程都不可达
    @Test
    public void functionBodyKeepsSandbox() {
        String[] attempts = {
                "return new java.io.File('/etc/passwd');",
                "return java.lang.Runtime.getRuntime().exec('ls');",
                "return this.getClass();",
        };
        for (String attempt : attempts) {
            ScriptEngineHost.Result result = ScriptEngineHost.executeFunction(attempt, Map.of(), 3000, null);
            assertFalse("应被拒的脚本：" + attempt + " → " + result.value, result.success());
        }
    }

    // 死循环在指令阈值触发中断
    @Test
    public void infiniteLoopIsInterrupted() {
        ScriptEngineHost.Result result = ScriptEngineHost.execute("while (true) {}", Map.of(), 5000, null);
        assertFalse(result.success());
        assertTrue(result.error, result.error != null);
    }

    // 时间上限：sleep 型脚本（JS 层无 sleep，用空转）超过超时被拦
    @Test
    public void timeLimitInterruptsLongScript() {
        ScriptEngineHost.Result result = ScriptEngineHost.execute("var x = 0; while (true) { x = x + 1; }", Map.of(), 300, null);
        assertFalse(result.success());
    }

    // 停止标志：任务停止后脚本中止
    @Test
    public void stopFlagInterruptsScript() {
        AtomicBoolean stopped = new AtomicBoolean(false);
        Thread stopper = new Thread(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException ignored) {
            }
            stopped.set(true);
        });
        stopper.start();
        ScriptEngineHost.Result result = ScriptEngineHost.execute("var x = 0; while (true) { x = x + 1; }", Map.of(), 30_000, stopped::get);
        assertFalse(result.success());
    }

    // 逃逸被拒：java.io/java.net/反射/进程都不可达
    @Test
    public void sandboxBlocksEscapes() {
        String[] attempts = {
                "new java.io.File('/etc/passwd')",
                "java.lang.System.exit(0)",
                "java.lang.Runtime.getRuntime().exec('ls')",
                "java.lang.Class.forName('java.lang.Runtime')",
                "Packages.java.io.File",
                "new java.net.URL('http://x')",
                "this.getClass()",
                "load('file:///etc/passwd')",
        };
        for (String attempt : attempts) {
            ScriptEngineHost.Result result = ScriptEngineHost.execute(attempt, Map.of(), 3000, null);
            assertFalse("应被拒的脚本：" + attempt + " → " + result.value, result.success());
        }
    }

    // 语法错误给出可读错误信息
    @Test
    public void syntaxErrorIsReported() {
        ScriptEngineHost.Result result = ScriptEngineHost.execute("var = ;", Map.of(), 3000, null);
        assertFalse(result.success());
        assertNotNull(result.error);
    }

    // 空脚本拒绝
    @Test
    public void emptyScriptRejected() {
        assertFalse(ScriptEngineHost.execute("", Map.of(), 1000, null).success());
        assertFalse(ScriptEngineHost.execute(null, Map.of(), 1000, null).success());
    }
}
