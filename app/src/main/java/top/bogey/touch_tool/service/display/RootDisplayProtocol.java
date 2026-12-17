package top.bogey.touch_tool.service.display;

// Root 常驻显示助手与 App 之间的广播协议
public final class RootDisplayProtocol {
    // 助手把 Binder 通过显式广播交给 App：App 收广播后不需要对自定义服务做 SELinux find
    public static final String ACTION = "top.bogey.touch_tool.ROOT_DISPLAY_BIND";
    public static final String EXTRA_BINDER = "binder";
    public static final String EXTRA_NONCE = "nonce";
    // 助手进程名，便于 ps 排查
    public static final String PROCESS_NAME = "touch_tool_root_display";

    private RootDisplayProtocol() {
    }
}
