package top.bogey.touch_tool.service.display;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

// 按屏执行命令（E3）：只放行白名单前缀，并把目标屏参数注入到对应命令里。
// 命令注入防护：拒绝换行与 shell 元字符（; | & $ ` > < ( ) { } * ? ! ~ ^ \），不把用户输入拼进 shell。
public final class DisplayCommand {
    // 白名单：只允许这几类与屏相关的系统命令。
    // screencap 不在这里：它的 -d 要的是 SurfaceFlinger 物理 display id，不是逻辑 displayId，
    // 直接注入必然截不到（实测 `screencap -d 92` 报 "Display Id '92' is not valid"）。
    // 虚拟屏截图走 ImageReader 的帧，不要从这条命令通道截。
    public static final Set<String> ALLOWED = Set.of("am", "input", "wm", "dumpsys");

    public static final class Result {
        public final boolean allowed;
        public final String command;
        public final String reason;

        private Result(boolean allowed, String command, String reason) {
            this.allowed = allowed;
            this.command = command;
            this.reason = reason;
        }

        public static Result ok(String command) {
            return new Result(true, command, null);
        }

        public static Result reject(String reason) {
            return new Result(false, null, reason);
        }
    }

    private DisplayCommand() {
    }

    // 生成按屏命令：displayId 为 -1/主屏时按原命令执行（仍受白名单约束）
    public static Result build(int displayId, String rawCommand) {
        if (rawCommand == null) return Result.reject("命令为空");
        String command = rawCommand.trim();
        if (command.isEmpty()) return Result.reject("命令为空");
        if (!isSafe(command)) return Result.reject("命令包含不允许的字符，可能造成命令注入");
        List<String> tokens = tokenize(command);
        if (tokens.isEmpty()) return Result.reject("命令为空");
        String head = tokens.get(0);
        // 单独给出原因，避免被当成普通「非白名单命令」而不清楚怎么改
        if ("screencap".equals(head)) {
            return Result.reject("screencap 需要 SurfaceFlinger display id，按屏命令通道暂不支持；虚拟屏截图请走 ImageReader");
        }
        if (!ALLOWED.contains(head)) return Result.reject("非白名单命令：" + head);

        boolean inject = displayId >= 0;
        return switch (head) {
            case "am" -> Result.ok(injectAmDisplay(command, tokens, displayId, inject));
            case "input" -> Result.ok(injectFlag(command, tokens, "input", "-d", displayId, inject));
            case "wm" -> Result.ok(injectFlag(command, tokens, "wm", "-d", displayId, inject));
            // dumpsys 没有统一的按屏参数：原样执行，由调用方从输出里筛对应 displayId 段
            default -> Result.ok(command);
        };
    }

    // 特权侧二次校验：收到的命令必须是白名单前缀且不含 shell 元字符
    public static boolean validateRaw(String command) {
        if (command == null) return false;
        String trimmed = command.trim();
        if (trimmed.isEmpty() || !isSafe(trimmed)) return false;
        List<String> tokens = tokenize(trimmed);
        return !tokens.isEmpty() && ALLOWED.contains(tokens.get(0));
    }

    // 是否包含 shell 元字符/换行：任何一项出现都拒绝
    static boolean isSafe(String command) {
        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t' || c == 0) return false;
            if (c == ';' || c == '|' || c == '&' || c == '$' || c == '`'
                    || c == '>' || c == '<' || c == '(' || c == ')' || c == '{' || c == '}'
                    || c == '*' || c == '?' || c == '!' || c == '~' || c == '^' || c == '\\') {
                return false;
            }
        }
        return true;
    }

    // am 只有 start/start-activity 等启动类子命令支持 --display；其它子命令原样执行
    private static String injectAmDisplay(String command, List<String> tokens, int displayId, boolean inject) {
        if (!inject || tokens.size() < 2) return command;
        String subCommand = tokens.get(1);
        if (!subCommand.startsWith("start")) return command;
        if (tokens.contains("--display")) return command;
        return replaceFirstToken(command, subCommand, subCommand + " --display " + displayId);
    }

    // 在命令名之后插入按屏参数（input -d N tap ...）
    private static String injectFlag(String command, List<String> tokens, String commandName,
                                     String flag, int displayId, boolean inject) {
        if (!inject) return command;
        if (tokens.contains(flag) || tokens.contains("--display")) return command;
        return replaceFirstToken(command, commandName, commandName + " " + flag + " " + displayId);
    }

    // 只替换第一次出现的命令名 token，保留后面的原样参数
    private static String replaceFirstToken(String command, String token, String replacement) {
        int index = indexOfToken(command, token);
        if (index < 0) return command;
        return command.substring(0, index) + replacement + command.substring(index + token.length());
    }

    private static int indexOfToken(String command, String token) {
        int from = 0;
        while (from <= command.length() - token.length()) {
            int index = command.indexOf(token, from);
            if (index < 0) return -1;
            boolean leftOk = index == 0 || Character.isWhitespace(command.charAt(index - 1));
            int end = index + token.length();
            boolean rightOk = end == command.length() || Character.isWhitespace(command.charAt(end));
            if (leftOk && rightOk) return index;
            from = index + 1;
        }
        return -1;
    }

    // 简单按空白切分：命令里不允许元字符，不做完整 shell 词法也能安全判断
    static List<String> tokenize(String command) {
        List<String> tokens = new ArrayList<>();
        for (String token : command.split("\\s+")) {
            if (!token.isEmpty()) tokens.add(token);
        }
        return tokens;
    }
}
