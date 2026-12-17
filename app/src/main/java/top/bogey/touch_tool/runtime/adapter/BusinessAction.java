package top.bogey.touch_tool.runtime.adapter;

import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.service.TaskRunnable;

/** 同步业务出口。由当前运行线程调用，业务执行一次并交还控制，不再推进后续卡片。 */
public interface BusinessAction {
    Pin perform(TaskRunnable runnable);
}
