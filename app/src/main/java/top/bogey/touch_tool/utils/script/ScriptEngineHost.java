package top.bogey.touch_tool.utils.script;

import org.mozilla.javascript.ClassShutter;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.ContextFactory;
import org.mozilla.javascript.RhinoException;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;

import java.util.Collections;
import java.util.Map;
import java.util.function.BooleanSupplier;

// 脚本引擎宿主（C2）：每次执行独立 Context；指令计数 + 截止时间 + 停止标志三重中断；
// ClassShutter 只放行脚本 API 包、java.lang 包装类型与 gson；安全标准对象去掉 Packages/getClass/反射。
// Rhino 走解释模式（-1）：Android/ART 不能加载 Rhino 生成的 JVM 字节码，优化级别 0 及以上会在真机失败
public class ScriptEngineHost {
    // 单次执行的指令阈值：死循环在这个粒度被 observeInstructionCount 拦下
    private final static int INSTRUCTION_LIMIT = 10_000;

    // 执行期监视：截止时间与停止标志（线程局部，供 observeInstructionCount 读取）
    private record Watcher(long deadline, BooleanSupplier stopped) {
    }

    private static final ThreadLocal<Watcher> WATCHER = new ThreadLocal<>();

    private static final ContextFactory FACTORY = new ContextFactory() {
        @Override
        protected Context makeContext() {
            Context context = super.makeContext();
            context.setInstructionObserverThreshold(INSTRUCTION_LIMIT);
            // -1 = 解释执行；Android 上 Rhino 无法 defineClass 生成的 JVM 字节码
            context.setOptimizationLevel(-1);
            // ES6：支持 let/const、箭头函数、模板字符串等常用语法
            context.setLanguageVersion(Context.VERSION_ES6);
            return context;
        }

        @Override
        protected void observeInstructionCount(Context context, int instructionCount) {
            Watcher watcher = WATCHER.get();
            if (watcher == null) return;
            if (watcher.stopped != null && watcher.stopped.getAsBoolean()) throw new Error("脚本执行被停止");
            if (watcher.deadline > 0 && System.currentTimeMillis() > watcher.deadline) throw new Error("脚本执行超时");
        }
    };

    // 执行结果：成功时 error 为 null，value 为返回值字符串
    public static class Result {
        public final String value;
        public final String error;

        public Result(String value, String error) {
            this.value = value;
            this.error = error;
        }

        public boolean success() {
            return error == null;
        }
    }

    // 白名单：脚本 API 包、gson 与 java.lang 包装类型；其余一律不可见
    private static class SafeShutter implements ClassShutter {
        @Override
        public boolean visibleToScripts(String fullClassName) {
            if (fullClassName == null) return false;
            if (fullClassName.startsWith("top.bogey.touch_tool.script.api.")) return true;
            if (fullClassName.startsWith("com.google.gson.")) return true;
            if (fullClassName.startsWith("java.lang.")) {
                String simple = fullClassName.substring("java.lang.".length());
                return switch (simple) {
                    case "Boolean", "Byte", "Short", "Integer", "Long", "Float", "Double",
                            "Character", "String", "Object", "Number", "Void" -> true;
                    default -> false;
                };
            }
            return false;
        }
    }

    private ScriptEngineHost() {
    }

    // 执行脚本（程序模式）：返回最后一条表达式的值；bindings 注入作用域；timeoutMs<=0 不限制时间，stopped 可空
    public static Result execute(String script, Map<String, Object> bindings, long timeoutMs, BooleanSupplier stopped) {
        return run(script, bindings, timeoutMs, stopped, false);
    }

    // 执行脚本（函数体模式）：脚本可直接 return，返回值作为结果；适合卡片里「脚本产出结果」的用法
    public static Result executeFunction(String script, Map<String, Object> bindings, long timeoutMs, BooleanSupplier stopped) {
        return run(script, bindings, timeoutMs, stopped, true);
    }

    private static Result run(String script, Map<String, Object> bindings, long timeoutMs, BooleanSupplier stopped, boolean functionBody) {
        if (script == null || script.trim().isEmpty()) return new Result(null, "脚本为空");

        Context context = FACTORY.enterContext();
        try {
            long deadline = timeoutMs > 0 ? System.currentTimeMillis() + timeoutMs : 0;
            WATCHER.set(new Watcher(deadline, stopped));
            context.setClassShutter(new SafeShutter());
            // 安全标准对象：无 Packages/getClass/JavaImporter/JavaAdapter，反射与 java.io/java.net 不可达
            Scriptable scope = context.initSafeStandardObjects();
            for (Map.Entry<String, Object> entry : bindings == null ? Collections.<String, Object>emptyMap().entrySet() : bindings.entrySet()) {
                Object value = entry.getValue() == null ? null : Context.javaToJS(entry.getValue(), scope);
                ScriptableObject.putProperty(scope, entry.getKey(), value);
            }

            // 函数体模式包一层 IIFE：顶层 return 变成合法返回，行号不额外偏移（包装前缀与首行同一行）
            String source = functionBody ? "(function(){" + script + "\n})()" : script;
            Object result = context.evaluateString(scope, source, "script", 1, null);
            return new Result(Context.toString(result), null);
        } catch (RhinoException e) {
            // 脚本语法/运行错误：message 是脚本侧错误，不回显宿主凭据
            return new Result(null, e.getMessage());
        } catch (Error e) {
            // observeInstructionCount 抛出的超时/停止
            return new Result(null, e.getMessage());
        } catch (Throwable e) {
            return new Result(null, String.valueOf(e));
        } finally {
            WATCHER.remove();
            Context.exit();
        }
    }
}
