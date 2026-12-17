package top.bogey.touch_tool.service.super_user.shell;

// 超时后用来执行杀进程脚本的独立通道：不能复用持久会话，会话这时正阻塞在挂起的命令上
public interface ShellKiller {
    void kill(String script);
}
