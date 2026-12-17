package top.bogey.touch_tool.utils;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.save.variable.VariableSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;

/**
 * 魔法文本：文本里的 {变量名} 在运行时替换为变量当前值。
 * 查找顺序：当前任务树上溯（就近优先）→ 整棵树下溯 → 全局变量；找不到保留原文。
 * 目前仅在展示类动作试点接入（弹出提示、钉屏），全量放开到取值层前需真机试点回归。
 */
public class MagicText {
    // 懒加载 + 闭括号转义：Android 的 ICU 正则不接受未转义的 `}`，类初始化阶段抛异常会直接带崩使用它的卡片
    private static Pattern pattern;

    private static Pattern pattern() {
        if (pattern == null) pattern = Pattern.compile("\\{([^{}]+)\\}");
        return pattern;
    }

    public static String resolve(Task context, String value) {
        if (value == null || value.isEmpty()) return value;

        try {
            Matcher matcher = pattern().matcher(value);
            StringBuffer buffer = new StringBuffer();
            while (matcher.find()) {
                String name = matcher.group(1).trim();
                Variable variable = findVariable(context, name);
                String replacement;
                if (variable == null) {
                    AppLog.d("魔法文本", "未找到变量：" + name);
                    replacement = matcher.group(0);
                } else {
                    PinObject saveValue = variable.getSaveValue();
                    replacement = saveValue == null ? "" : saveValue.toString();
                }
                matcher.appendReplacement(buffer, Matcher.quoteReplacement(replacement));
            }
            matcher.appendTail(buffer);
            return buffer.toString();
        } catch (Throwable e) {
            // 替换失败不能带崩动作，按原文输出
            AppLog.e("魔法文本", "变量替换失败，按原文输出", e);
            return value;
        }
    }

    // 先任务树上溯再下溯，最后全局变量
    private static Variable findVariable(Task context, String name) {
        if (context == null || name == null || name.isEmpty()) return null;

        // 上溯：当前任务到根任务，就近优先
        Task task = context;
        Task root = context;
        while (task != null) {
            Variable variable = task.findVariableByName(name);
            if (variable != null) return variable;
            root = task;
            task = task.getParent();
        }

        // 下溯：整棵任务树递归查找
        Variable variable = findDownVariable(root, name);
        if (variable != null) return variable;

        // 全局变量兜底
        for (Variable var : VariableSaver.getInstance().getVars()) {
            if (Objects.equals(var.getTitle(), name)) return var;
        }
        return null;
    }

    private static Variable findDownVariable(Task task, String name) {
        if (task == null) return null;
        Variable variable = task.findVariableByName(name);
        if (variable != null) return variable;
        for (Task child : task.getTasks()) {
            variable = findDownVariable(child, name);
            if (variable != null) return variable;
        }
        return null;
    }
}
