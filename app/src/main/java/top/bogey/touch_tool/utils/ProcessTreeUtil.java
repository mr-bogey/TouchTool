package top.bogey.touch_tool.utils;

import android.os.Process;

// 进程树清理：应用只能给自己名下的进程发信号；root/shell 通道下的进程由对应通道执行脚本杀掉
public class ProcessTreeUtil {
    // 树深上限，防止异常环境下的死循环
    private final static int MAX_DEPTH = 32;

    private ProcessTreeUtil() {
    }

    // 向进程发送 SIGKILL（仅限本应用权限范围内的进程）
    public static boolean killProcess(int pid) {
        if (pid <= 0) return false;
        try {
            Process.sendSignal(pid, Process.SIGNAL_KILL);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // 生成递归杀进程树的脚本：先按进程组整组杀（子命令用 setsid 起过时），再按父子关系逐个补杀
    public static String buildKillScript(int pid, boolean wholeProcessGroup) {
        StringBuilder builder = new StringBuilder();
        if (wholeProcessGroup) {
            builder.append("kill -9 -").append(pid).append(" 2>/dev/null\n");
        }
        builder.append("__tt_list=\"").append(pid).append("\"\n");
        builder.append("__tt_cur=\"").append(pid).append("\"\n");
        builder.append("__tt_i=0\n");
        builder.append("while [ -n \"$__tt_cur\" ] && [ $__tt_i -lt ").append(MAX_DEPTH).append(" ]; do\n");
        builder.append("  __tt_next=\"\"\n");
        builder.append("  for __tt_dir in /proc/[0-9]*; do\n");
        builder.append("    __tt_p=${__tt_dir#/proc/}\n");
        // stat 的第二列是 PPid；先去掉含空格的进程名（可能带括号）
        builder.append("    __tt_pp=$(sed 's/.*) //' \"$__tt_dir/stat\" 2>/dev/null | cut -d' ' -f2)\n");
        builder.append("    for __tt_c in $__tt_cur; do\n");
        builder.append("      if [ \"$__tt_pp\" = \"$__tt_c\" ]; then __tt_next=\"$__tt_next $__tt_p\"; fi\n");
        builder.append("    done\n");
        builder.append("  done\n");
        builder.append("  __tt_list=\"$__tt_list $__tt_next\"\n");
        builder.append("  __tt_cur=$__tt_next\n");
        builder.append("  __tt_i=$((__tt_i + 1))\n");
        builder.append("done\n");
        builder.append("kill -9 $__tt_list 2>/dev/null\n");
        return builder.toString();
    }
}
