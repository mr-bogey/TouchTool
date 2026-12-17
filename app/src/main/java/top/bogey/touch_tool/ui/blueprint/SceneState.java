package top.bogey.touch_tool.ui.blueprint;

public enum SceneState {
    EMPTY,     // 无任务
    LOADING,   // 首批可见卡构建中
    PARTIAL,   // 首屏可用，后台补齐其余
    READY      // 全部建完，checkCards 已跑一次
}
