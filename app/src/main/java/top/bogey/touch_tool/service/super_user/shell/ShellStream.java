package top.bogey.touch_tool.service.super_user.shell;

// 流式 shell 进程：stdout/stderr 分行回调，可写 stdin、可按超时等待、可强杀
public abstract class ShellStream {
    public interface Listener {
        // error 为 true 表示 stderr
        void onLine(boolean error, String line);

        void onExit(int exitCode);
    }

    // 单行长度上限：超长按行截断，避免一条巨行把内存打满
    public final static int MAX_LINE_LENGTH = 8192;

    public abstract boolean write(String text);

    // 进程 pid，拿不到时返回 -1（API 26 以下没有 Process.pid）
    public abstract long getPid();

    // 强杀：先尽力清理子孙进程，再杀本体
    public abstract void kill();

    // 等待结束，返回是否在超时前结束
    public abstract boolean waitFor(long timeoutMs);

    public abstract boolean isAlive();

    // 结束后的退出码，未结束时为 -1
    public abstract int getExitCode();
}
