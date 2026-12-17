# R14 动作执行路径

注册表共 242 项，A/B 8 张、B 21 张、C 2 张、D 211 张。内部起点 INNER_START 不在卡片注册表中，只跟随父任务已经确定的路径。任意一项不满足预检，整任务在启动前选择 Java。默认仍关闭 Rust 任务引擎。

A 由 Rust 执行数值或控制指令。B 由 Rust 控制流程并调用 Java 业务。C 沿用 Java 或已有图像能力。D 保持 Java 调度。A/B 表示支持范围随任务形态变化。

表中列出适用范围和用例意图。请求与出口协议只覆盖编译、动作下标、入口针脚、步数、恢复和释放，不执行真实外部操作。测试结果、未覆盖项和真机证据在对应阶段报告中另列。不能据此推断某张卡片在全部设备、针脚配置或异常路径上通过。

| 卡片 | 动作标识 | 业务类 | 路径 | 条件 | 夹具 | 断言或限制 |
|---|---|---|---|---|---|---|
| 手动执行 | `MANUAL_START` | `ManualStartAction` | B | 单入口，无数据连线 | Sequence | 启动、停止、记录定位 |
| 进应用或界面时执行 | `APPLICATION_START` | `ApplicationStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 退出应用时执行 | `APPLICATION_QUIT_START` | `ApplicationQuitStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 应用进入小窗时执行 | `APPLICATION_FREEFORM_START` | `ApplicationFreeformStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 定时执行 | `TIME_START` | `TimeStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 收到新通知时执行 | `NOTIFICATION_START` | `NotificationStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 网络状态变更时执行 | `NETWORK_START` | `NetworkStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 电池状态变更时执行 | `BATTERY_START` | `BatteryStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 屏幕状态变更时执行 | `SCREEN_START` | `ScreenStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 蓝牙连接变更时执行 | `BLUETOOTH_START` | `BluetoothStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 收到分享时执行 | `RECEIVED_SHARE_START` | `ReceivedShareStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 收到广播时执行 | `BROADCAST_START` | `BroadcastStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 外部调用 | `OUT_CALL_START` | `OutCallStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| UDP 接收 | `UDP_RECEIVE_START` | `UdpReceiveStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 变量变化 | `VARIABLE_CHANGE_START` | `VariableChangeStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 本地 HTTP 服务器 | `HTTP_SERVER_START` | `HttpServerStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 倒计时 | `COUNTDOWN_START` | `CountdownStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 日出日落 | `SUNRISE_SUNSET_START` | `SunriseSunsetStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 传感器 | `SENSOR_START` | `SensorStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 倒立开始 | `INVERT_START` | `InvertStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 音量键 | `VOLUME_KEY_START` | `VolumeKeyStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 媒体键 | `MEDIA_BUTTON_START` | `MediaButtonStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 手柄输入 | `GAMEPAD_START` | `GamepadStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 应用安装卸载 | `APPLICATION_INSTALLED_START` | `ApplicationInstalledStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| Logcat 日志 | `LOGCAT_START` | `LogcatStartAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| cron 定时 | `CRON_TRIGGER` | `CronTriggerAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 自定义开始 | `CUSTOM_START` | `CustomStartAction` | B | 子任务或分支帧通过预检 | Frames | 嵌套、传参、返回出口和作用域 |
| 自定义结束 | `CUSTOM_END` | `CustomEndAction` | B | 子任务或分支帧通过预检 | Frames | 嵌套、传参、返回出口和作用域 |
| 执行任务 | `EXECUTE_TASK` | `ExecuteTaskAction` | B | 子任务或分支帧通过预检 | Frames | 嵌套、传参、返回出口和作用域 |
| 停止任务 | `STOP_TASK` | `StopTaskAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 开关任务 | `SWITCH_TASK` | `SwitchTaskAction` | B | 仅执行连线，固定针脚 | Adapter / Business | 目标任务不存在，无存档改动 |
| 任务是否运行中 | `IS_TASK_RUNNING` | `IsTaskRunningAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取所有运行中的任务 | `GET_ALL_RUNNING_TASK` | `GetAllRunningTaskAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取%s | `GET_VARIABLE` | `GetVariableAction` | A/B | 局部数值闭环或帧内 Java 变量 | Compute / Scope | 值、作用域、持久化回退 |
| 设置%s | `SET_VARIABLE` | `SetVariableAction` | A/B | 局部数值闭环或帧内 Java 变量 | Compute / Scope | 值、作用域、持久化回退 |
| %s变量-%s | `GET_OR_SET_VARIABLE` | `GetOrSetVariableAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 如果…就… | `IF_LOGIC` | `IfConditionAction` | B | 控制帧，Java 按需取值 | Frames | 顺序与分支、嵌套与短路 |
| 等待条件成立 | `WAIT_IF_LOGIC` | `WaitConditionAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 等待控件 | `WAIT_NODE` | `WaitNodeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 脚本 | `SCRIPT` | `ScriptAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 选择执行 | `SWITCH_LOGIC` | `SwitchAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 手动选择执行 | `CHOICE_LOGIC` | `ChoiceExecuteAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 手动选择元素 | `LIST_CHOICE` | `ListChoiceAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 循环执行…次 | `FOR_LOGIC` | `ForLoopAction` | A/B | 闭合数值循环或帧内 Java 求值 | Compute / Frames | 正倒序、零步长、算术结果 |
| 条件循环执行 | `WHILE_LOGIC` | `WhileLoopAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 顺序执行 | `SEQUENCE_LOGIC` | `SequenceExecuteAction` | B | 控制帧，Java 按需取值 | Frames | 顺序与分支、嵌套与短路 |
| 随机执行 | `RANDOM_LOGIC` | `RandomExecuteAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 并行执行 | `PARALLEL_LOGIC` | `ParallelExecuteAction` | B | 子任务或分支帧通过预检 | Frames | 完成数、超时、拒绝、早停、父级停止 |
| 延时 | `DELAY` | `DelayAction` | B | 固定范围或帧内 Java 延时 | Sequence | 等待、暂停、超限、错误 |
| 等待屏幕变化 | `WAIT_SCREEN_CHANGE` | `WaitScreenChangeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 输出日志 | `LOG` | `LoggerAction` | B | 仅执行连线，固定针脚 | Adapter / Business | 关闭悬浮提示，逐次核对记录 |
| 贴图到屏幕上 | `STICK` | `StickScreenAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 关闭贴图 | `CLOSE_STICK` | `StickCloseAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 阻塞式选择 | `SELECTION_DIALOG` | `SelectionDialogAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 加锁 | `MUTEX_LOCK` | `MutexLockAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 解锁 | `MUTEX_UNLOCK` | `MutexUnlockAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 原子累加 | `ATOMIC_ADD` | `AtomicAddAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 异步执行 | `ASYNC` | `AsyncAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 等待完成 | `AWAIT_ASYNC` | `AwaitAsyncAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 取消子任务 | `CANCEL_ASYNC` | `CancelAsyncAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 配置面板 | `INPUT_CONFIG` | `InputConfigAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 区域备注 | `SHOW_TEXT` | `ShowTextAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 打开应用 | `OPEN_APP` | `OpenAppAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 打开链接 | `OPEN_URI_SCHEME` | `OpenUriSchemeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 打开快捷方式 | `OPEN_SHORTCUT` | `OpenShortcutAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取当前应用 | `GET_CURRENT_APPLICATION` | `GetCurrentAppAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 是否在应用内 | `CHECK_IN_APPLICATION` | `CheckInAppAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 文本转应用或界面 | `STRING_TO_APP` | `StringToAppAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 等待在应用内 | `WAIT_IN_APPLICATION` | `WaitInAppAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 等待应用进入小窗 | `WAIT_FREEFORM` | `WaitFreeformAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 移动应用到屏幕 | `MOVE_APP_DISPLAY` | `MoveAppDisplayAction` | B | 仅执行连线，固定针脚 | Adapter | 主出口、失败出口、异常替身 |
| 回桌面时托管应用 | `HOME_TAKEOVER` | `HomeTakeoverAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 应用流转（投到虚拟屏并保持） | `CAST_APP` | `CastAppAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 执行Shell命令 | `SHELL` | `ExecuteShellAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 分享到 | `SHARE_TO` | `ShareToAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 模拟按键 | `SYSTEM_KEY` | `SystemKeyAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 发送手柄输入 | `SEND_GAMEPAD_INPUT` | `SendGamepadAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 播放铃声 | `PLAY_RINGTONE` | `PlayRingtoneAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 停止铃声 | `STOP_RINGTONE` | `StopRingtoneAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 文本转语音 | `TEXT_TO_SPEECH` | `TextToSpeechAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 震动 | `VIBRATE` | `VibrateAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 发送通知 | `SEND_NOTIFICATION` | `SendNotificationAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 发送广播 | `SEND_BROADCAST` | `SendBroadcastAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 弹出提示 | `SEND_TOAST` | `SendToastAction` | B | 仅执行连线，固定针脚 | Adapter | 请求与出口协议 |
| 复制到剪贴板 | `WRITE_TO_CLIPBOARD` | `WriteToClipboardAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 从剪贴板读取 | `READ_FROM_CLIPBOARD` | `ReadFromClipboardAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 开关屏幕 | `SWITCH_SCREEN` | `SwitchScreenAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 熄屏 | `SCREEN_OFF` | `ScreenOffAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 倒立状态 | `INVERT_STATE` | `InvertStateAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取屏幕状态 | `GET_SCREEN_STATUS` | `GetScreenStatusAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 屏幕录制开关 | `SWITCH_CAPTURE` | `SwitchCaptureAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 屏幕录制状态 | `CHECK_CAPTURE_READY` | `CheckCaptureReadyAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取电池状态 | `GET_BATTERY_STATUS` | `GetBatteryStatusAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取网络状态 | `GET_NETWORK_STATUS` | `GetNetworkStatusAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取WiFi信息 | `GET_WIFI_INFO` | `GetWifiInfoAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取蓝牙设备 | `GET_BLUETOOTH_DEVICES` | `GetBluetoothDevicesAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 连接 WiFi | `CONNECT_WIFI` | `ConnectWifiAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 连接蓝牙设备 | `CONNECT_BLUETOOTH` | `ConnectBluetoothAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取日期 | `GET_CURRENT_DATE` | `GetDateAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取时间 | `GET_CURRENT_TIME` | `GetTimeAction` | B | 控制帧内 Java 按需求值 | Leaves | 按需读取时间戳，短路时不读取 |
| 获取音量 | `GET_VOLUME` | `GetVolumeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 设置音量 | `SET_VOLUME` | `SetVolumeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 等待传感器 | `SENSOR_WATCH` | `SensorWatchAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| HTTP 请求 | `HTTP_REQUEST` | `HttpRequestAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| UDP 发送 | `UDP_SEND` | `UdpSendAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 服务器响应 | `HTTP_SERVER_RESPONSE` | `HttpServerResponseAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 系统设置 | `SYSTEM_SETTING` | `SystemSettingAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 通知回复 | `NOTIFICATION_REPLY` | `NotificationReplyAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 通知按钮 | `NOTIFICATION_BUTTON` | `NotificationButtonAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 清除通知 | `NOTIFICATION_CLEAR` | `NotificationClearAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 云端 LLM | `LLM_QUERY` | `LlmQueryAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| WebSocket 连接 | `WS_CONNECT` | `WebSocketConnectAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| WebSocket 发送 | `WS_SEND` | `WebSocketSendAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| WebSocket 接收 | `WS_RECEIVE` | `WebSocketReceiveAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| WebSocket 关闭 | `WS_CLOSE` | `WebSocketCloseAction` | B | 仅执行连线，固定针脚 | Adapter / Business | 关闭不存在的连接，无网络流量 |
| 数值相加 | `NUMBER_ADD` | `NumberAddAction` | A/B | 闭合数值循环或帧内 Java 求值 | Compute / Frames | 正倒序、零步长、算术结果 |
| 数值相减 | `NUMBER_SUB` | `NumberSubAction` | A/B | 闭合数值循环或帧内 Java 求值 | Compute / Frames | 正倒序、零步长、算术结果 |
| 数值相乘 | `NUMBER_MUL` | `NumberMulAction` | A/B | 闭合数值循环或帧内 Java 求值 | Compute / Frames | 正倒序、零步长、算术结果 |
| 数值相除 | `NUMBER_DIV` | `NumberDivAction` | A/B | 闭合数值循环或帧内 Java 求值 | Compute / Frames | 正倒序、零步长、算术结果 |
| 取余数 | `NUMBER_MOD` | `NumberModAction` | A/B | 闭合数值循环或帧内 Java 求值 | Compute / Frames | 正倒序、零步长、算术结果 |
| 取绝对值 | `NUMBER_ABS` | `NumberAbsAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 数值比较 | `NUMBER_GREATER` | `NumberGreaterAction` | B | 控制帧内 Java 按需求值 | Leaves | 六种比较与双精度带符号零 |
| 随机数 | `NUMBER_RANDOM` | `NumberRandomAction` | B | 控制帧内 Java 按需求值 | Leaves | 按需求值次数、取值范围和顺序 |
| 取整 | `NUMBER_TO_INT` | `NumberToIntegerAction` | B | 控制帧内 Java 按需求值 | Leaves | 四舍五入、上取整、下取整及超界 |
| 数值范围判断 | `CHECK_NUMBER_IN_VALUE_AREA` | `CheckNumberInValueArea` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 组合为数值范围 | `NUMBER_TO_VALUE_AREA` | `NumberToValueArea` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 数学公式 | `MATH_EXPRESSION` | `MathExpressionAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 转换为文本 | `STRING_FROM_OBJECT` | `StringFromObjectAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 文本转数值 | `STRING_TO_NUMBER` | `StringToNumberAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 文本拼接 | `STRING_APPEND` | `StringAppendAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 文本截取 | `STRING_SUBSTRING` | `StringSubStringAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 文本正则匹配 | `STRING_REGEX` | `StringMatchAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 文本分割 | `STRING_SPLIT` | `StringSplitAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 文本比较 | `STRING_EQUAL` | `StringEqualAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 文本替换 | `STRING_REPLACE` | `StringReplaceAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 文本编码 | `STRING_ENCODE` | `StringEncodeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 文本解码 | `STRING_DECODE` | `StringDecodeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 文本加密 | `STRING_ENCRYPT` | `StringEncryptAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 通用加解密 | `CRYPTO` | `CryptoAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| OCR识别文本 | `GET_OCR_TEXT` | `GetOcrTextAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| OCR文本是否存在 | `IS_OCR_TEXT_EXIST` | `IsOcrTextExistAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| OCR查找文本 | `FIND_OCR_TEXT` | `FindOcrTextAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| JSON解析 | `PARSE_JSON` | `ParseJsonAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 新建单选 | `STRING_TO_SINGLE_SELECT` | `StringToSingleSelectAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 读取屏幕文本 | `READ_SCREEN_TEXT` | `ReadScreenTextAction` | C | 仅执行连线，固定针脚 | Adapter / Business | 服务未连接时返回空文本 |
| 语音识别 | `SPEECH_RECOGNIZE` | `SpeechRecognizeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 条件组合 | `BOOLEAN_AND` | `BooleanAndAction` | B | 控制帧内 Java 按需求值 | Leaves | 与、或、短路开启及关闭 |
| 反转条件 | `BOOLEAN_NOT` | `BooleanNotAction` | B | 控制帧内 Java 按需求值 | Leaves | 否定结果及真假分支选择 |
| 查找控件 | `FIND_NODE` | `FindNodeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 控件是否存在 | `IS_NODE_EXIST` | `IsNodeExistAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取控件信息 | `GET_NODE_INFO` | `GetNodeInfoAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取子控件 | `GET_NODE_CHILDREN` | `GetNodeChildrenAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取父控件 | `GET_NODE_PARENT` | `GetNodeParentAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取所有窗口 | `GET_WINDOWS` | `GetWindowsAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 是有效控件? | `CHECK_NODE_VALID` | `CheckNodeValidAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 点击控件 | `NODE_TOUCH` | `NodeTouchAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 输入框输入文本 | `EDITTEXT_INPUT` | `EditTextInputAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 输入框粘贴 | `EDITTEXT_PASTE` | `EditTextPasteAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 手动选择控件 | `PICK_NODE` | `PickNodeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 滚动容器 | `SCROLL_CONTAINER` | `ScrollContainerAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 查找并点击 | `TOUCH_NODE_FIND` | `TouchNodeFindAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 按 ViewId 取文本 | `GET_VIEW_TEXT` | `GetViewTextAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 导出 UI 树 | `EXPORT_UI_TREE` | `ExportUiTreeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取屏幕界面 | `GET_IMAGE` | `GetImageAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 加载图片 | `LOAD_IMAGE` | `LoadImageAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 裁剪图片 | `CROP_IMAGE` | `CropImageAction` | C | 仅执行连线，固定针脚 | Adapter / Business | 合成图片裁剪、颜色、偏移 |
| 缩放图片 | `RESIZE_IMAGE` | `ResizeImageAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 保存图片 | `SAVE_IMAGE` | `SaveImageAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 识别图片 | `FIND_IMAGE` | `FindImageAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 识别所有匹配图片 | `FIND_IMAGES` | `FindImagesAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 批量识别图片 | `FIND_IMAGE_BATCH` | `FindImageBatchAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 图片是否存在 | `IS_IMAGE_EXIST` | `IsImageExistAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 点击图片 | `TOUCH_IMAGE` | `TouchImageAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 生成二维码 | `CREATE_QRCODE` | `CreateQRCodeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 解析二维码 | `PARSE_QRCODE` | `ParseQRCodeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 条码识别 | `PARSE_BARCODE` | `ParseBarcodeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 目标识别 | `YOLO_DETECT` | `YoloDetectAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取颜色 | `GET_COLOR` | `GetColorAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 识别颜色 | `FIND_COLORS` | `FindColorsAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 多点找色 | `FIND_MULTI_COLORS` | `FindMultiColorsAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 颜色是否存在 | `IS_COLOR_EXIST` | `IsColorExistAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 颜色比较 | `COLOR_EQUAL` | `ColorEqualAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 点击颜色 | `TOUCH_COLOR` | `TouchColorAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 区域转数值 | `AREA_TO_INT` | `AreaToIntegerAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 数值转区域 | `AREA_FROM_INT` | `AreaFromIntegerAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 区域偏移 | `AREA_OFFSET` | `AreaOffsetAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 位置是否在区域里 | `CHECK_AREA_CONTAIN_POS` | `CheckAreaContainPosAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 区域关系 | `CHECK_AREA_RELATION` | `CheckAreaRelationAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 取区域交集 | `GET_AREA_INTERSECTION` | `GetAreaIntersectionAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 取区域中心 | `GET_AREA_CENTER` | `GetAreaCenterAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 取区域随机位置 | `GET_AREA_RANDOM` | `GetAreaRandomAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 手动选择区域 | `PICK_AREA` | `PickAreaAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 标记区域 | `MARK_AREA` | `MarkAreaAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 位置转数值 | `POINT_TO_INT` | `PointToIntegerAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 数值转位置 | `POINT_FROM_INT` | `PointFromIntegerAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 位置偏移 | `POINT_OFFSET` | `PointOffsetAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 位置转为手势 | `POINT_TO_TOUCH` | `PointToTouchAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 位置列表转为手势 | `POINTS_TO_TOUCH` | `PointsToTouchAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 执行手势 | `TOUCH` | `TouchAction` | B | 仅执行连线，固定针脚 | Adapter / Business | 屏幕不可用替身，未注入手势 |
| 点击位置 | `TOUCH_POINT` | `TouchPointAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 手势滑动 | `GESTURE` | `GestureAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 双指手势 | `MULTI_TOUCH_GESTURE` | `MultiTouchGestureAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 新建列表 | `LIST_MAKE` | `MakeListAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 列表长度 | `LIST_SIZE` | `ListSizeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 列表是否为空 | `LIST_IS_EMPTY` | `ListIsEmptyAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 是否包含元素 | `LIST_CONTAIN` | `ListContainAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 添加元素 | `LIST_ADD` | `ListAddAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 移除索引元素 | `LIST_REMOVE` | `ListRemoveAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 移除元素对象 | `LIST_REMOVE_OBJECT` | `ListRemoveObjectAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 列表拼接 | `LIST_APPEND` | `ListAppendAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 清空列表 | `LIST_CLEAR` | `ListClearAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取元素 | `LIST_GET` | `ListGetAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 设置元素 | `LIST_SET` | `ListSetAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 元素索引 | `LIST_INDEX_OF` | `ListIndexOfAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取子列表 | `LIST_SUBLIST` | `ListSubListAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 遍历列表 | `LIST_FOREACH` | `ListForeachAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 列表排序 | `LIST_SORT` | `ListSortAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 列表翻转 | `LIST_REVERSE` | `ListReverseAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 新建字典 | `MAP_MAKE` | `MakeMapAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 字典长度 | `MAP_SIZE` | `MapSizeAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 字典是否为空 | `MAP_IS_EMPTY` | `MapIsEmptyAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 字典是否包含键 | `MAP_CONTAIN_KEY` | `MapContainKeyAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 字典是否包含值 | `MAP_CONTAIN_VALUE` | `MapContainValueAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 添加或替换值 | `MAP_SET` | `MapSetAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 移除键值对 | `MAP_REMOVE` | `MapRemoveAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 字典拼接 | `MAP_APPEND` | `MapAppendAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 清空字典 | `MAP_CLEAR` | `MapClearAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取值 | `MAP_GET` | `MapGetAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取所有键 | `MAP_KEYS` | `MapGetKeysAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 获取所有值 | `MAP_VALUES` | `MapGetValuesAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 遍历字典 | `MAP_FOREACH` | `MapForeachAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 编辑行 | `WRITE_FILE_LINE` | `WriteFileLineAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 读取一行 | `READ_FILE_LINE` | `ReadFileLineAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 读取所有行 | `READ_ALL_FILE_LINES` | `ReadAllFileLinesAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 创建 | `CREATE_FILE` | `CreateFileAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 读取文件 | `READ_FILE` | `ReadFileAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 写入文件 | `WRITE_FILE` | `WriteFileAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 文件是否存在 | `FILE_EXISTS` | `FileExistsAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 删除文件 | `DELETE_FILE` | `DeleteFileAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 列出目录 | `LIST_DIR` | `ListDirAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
| 复制文件 | `COPY_FILE` | `CopyFileAction` | B | 仅执行连线，固定针脚 | Adapter / Business | 私有目录复制和源文件缺失 |
| 压缩/解压 | `ZIP_ARCHIVE` | `ZipArchiveAction` | D | 完整 Java 任务 | 注册表 | 未迁移，未逐卡真机操作 |
