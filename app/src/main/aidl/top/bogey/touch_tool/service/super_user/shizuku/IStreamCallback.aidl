// IStreamCallback.aidl
package top.bogey.touch_tool.service.super_user.shizuku;

// 流式 shell 的回调：oneway 避免逐行回调把服务端线程卡住
oneway interface IStreamCallback {
    void onLine(boolean error, String line);

    void onExit(int exitCode);
}
