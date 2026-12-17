# 真机任务长测

[采集与汇总](../tools/bench/engine_soak.py) · [计数口径](README.md)

由真机调度方执行。使用相同提交的隔离 Release、AndroidTest 和原生基准构建。压测阶段独占设备，运行中不更换安装包。采集器只检查现有应用并启动测试。单套件失败时保留已完成阶段与中断进度，修复后在新目录重跑该项。中断时长不能与后一次相加。

```powershell
.\gradlew.bat :app:assembleRelease :app:assembleReleaseAndroidTest -PrustCore=true -Pr0Benchmark=true
python -B tools/bench/engine_soak.py smoke -s <serial> --out build/soak/smoke
python -B tools/bench/engine_soak.py all -s <serial> --out build/soak/full
python -B tools/bench/engine_soak.py report --require-all --out build/soak/full
```

用阶段名替换 `all` 可单独运行，也可以给 `smoke` 或 `all` 添加 `--phases math variables vision` 指定顺序及子集。每个阶段在独立进程运行，应用和测试包的 SHA-256 从已安装的 APK 读取。冒烟各 10 秒，5 秒一次。正式测量总计 7 小时，按每分钟记录，另有启动与释放快照。8 小时挂机另行验收。汇总命令离线核对原始压缩文件与计数，不调用设备。`--require-all` 只接受同一设备和构建的 420 个正式周期。部分复核时去掉此参数。

| 阶段 | 时长 | 每个工作单元 |
|---|---:|---|
| `math` | 30 分钟 | 手动入口进入 1024 轮循环。写入下标，再将原值、下标和 14 个动态常数依次相加。核对最终和及 2049 个业务步。 |
| `variables` | 30 分钟 | 1024 轮循环内每轮写入局部整数 i、读取 i、写入第二个变量。校验两个最终值和真实变量通知队列清空。 |
| `vision` | 2 小时 | 持续运行同一数学任务，独立线程使用现有 C++ 匹配入口在固定 384 × 216 像素图中查找 32 × 32 模板。核对命中矩形、匹配分数、位图所有权与每周期进展。目标速率上限约 30 帧每秒。 |
| `parallel` | 2 小时 | 轮换 2、4、8 个实际分支，替身入口提交到隔离线程池，检查分支路径、完成数和释放。 |
| `display` | 2 小时 | Android 私有虚拟屏与应用读取链路并行处理交替色帧，Rust 执行固定 1000 步顺序任务。 |

## 读数

- 采集器把每组环境、采样、释放结果保存在压缩 JSONL，并记录 SHA-256。每个周期先在应用内核对业务结果和实际执行路径，离线复核时长、周期数、吞吐、回退、错误和最终句柄、计划、实例残留。
- `soak.csv` 的 `work` 为本周期成功根任务次数，`rate` 和 `stepRate` 以实际经过的秒数换算，`variableOps` 和 `addTerms` 分别为局部读写和加法输入项数。识图线程的 `frames` 是本周期已验证帧数，`visionNs` 是原生匹配累计墙钟。数学、变量及识图的根任务包含启动、计算、通知、主线程队列排空和释放。
- CPU 取进程计数，多个核同时工作时可超过 100%。`jniPct` 为受管 JNI 调用墙钟之和除以周期实耗，包含 Rust 内核，分支并发时可超过 100%。它不能用于断言纯传输占比。C++ 的独立识图调用不计入 Rust JNI 计数。
- Java 堆、进程原生堆、PSS、线程数、温度、频率和电池计数均为采样时点值。原生堆包含 Rust 分配。Rust 峰值是自加载以来的请求字节高水位。位图尺寸按 Android `getAllocationByteCount()` 单列，不能据此推算全部 C++ 工作内存。接电时净电流与电量变化不能推算应用耗电。
- `soak.json` 汇总首末各五个周期的中位数、P95 和最大值，并保留释放快照。真实热衰减、内存趋势和功耗要结合每分钟温度、调频、GC、充电状态及基线判断。结构校验成功只说明样本完整且功能对照通过。

## 入口回归

同一隔离构建可独立运行 `top.bogey.touch_tool.service.TriggerDeviceTest`。该组不计入上面的长测时长。

```powershell
python -B tools/bench/triggers.py run -s <serial> --out build/rust/triggers-01
python -B tools/bench/triggers.py report --out build/rust/triggers-01
```

只在独占的 `.r0` 应用沙箱启动，已有实际无障碍服务连接时拒绝运行。六个独立任务使用临时内存条目，结束后移除测试任务和对应日志，恢复原事件状态及服务引用。主线程接收派发，独立线程运行实际 TaskRunnable。用替身接管无障碍服务的提交及闹钟重排，测试不更改系统权限。

| 场景 | 证据与边界 |
|---|---|
| MCP、HTTP 手动启动 | 仅绑定 127.0.0.1 随机端口，确认对端是本测试的客户端。由原 HTTP 处理器读取请求，拒绝错误方法、未知任务或工具。等待式 MCP 与手动启动各执行一次 Rust 顺序链。 |
| HTTP 服务器卡 | 入口检查端口和前缀。真实请求正文经针脚连到响应卡，回写含中文和补充字符的原文。 |
| 定时 | Android 主线程按计划时刻调用系统接收器对应入口。验证禁用拦截、任务副本、运行和重排次数。精确闹钟授权和设备休眠唤醒能力不在这一用例中。 |
| 通知、广播、电量 | 合成事件验证通知类型过滤、两次连续正文、广播动作匹配和重复电量事件只触发一次。没有读取真实通知或向其它应用发送广播。 |

后六次事件使用 Java 兼容路径。每次核对任务 ID、路径、实际动作步数与完成状态。归档 `triggers-env.json`、`triggers.jsonl`、`triggers.log` 和所用构建摘要，使用 `report` 离线校验结果。进程中断会留下 `.partial`，须在新目录完整重跑。另用 `python -B tools/bench/test_triggers.py` 验证汇总器能拒绝错误证据。

## 文件、等待和前后台

专用隔离包运行 `top.bogey.touch_tool.runtime.engine.EngineAcceptanceDeviceTest`。三个测试分进程启动。脚本只面向已安装的 `.r0` 应用和对应测试包。

```powershell
python -B tools/bench/engine_accept.py run -s <serial> --smoke --out build/rust/accept-smoke
python -B tools/bench/engine_accept.py run -s <serial> --out build/rust/accept-full --require-all
python -B tools/bench/engine_accept.py report --out build/rust/accept-full --require-all
```

用 `--phases persistence waits switches` 选择子集和顺序。完整汇总要求三套正式数据的设备、版本及构建一致。每个阶段需要完整运行，失败或中断后更换目录重新采集该项。

- `persistence` 在专用沙箱中将两项唯一任务导出为 `.tt` 与加密 `.ttp`，经私有 FileProvider 读回、解密、预检和实际导入组件写入，再加载存档确认。复制时核对标题、引用及原任务未被覆盖。两个引擎各运行一次，在首次进度通知后应用任务代码，确认已启动实例保留旧延时，新实例读取新值，非法根 ID 被拒绝。执行结束只删除本轮新增的任务和文件。不测试外部文档提供商与系统分享。
- `waits` 四轮交错。任务依次执行 35 ms 延时、复制自有 256 KiB 文件及零延时，核验每步 ID 和文件字节，分别记录等待和复制动作进入至下一步的墙钟。PixelCopy 只读自身窗口的黑色遮罩，单独计时，结果随即释放。系统允许直接访问本机 HTTP 且无代理时另测真实 HTTP 请求卡。服务器只绑定 127.0.0.1，收到请求后等 40 ms 再答复。请求卡仍由 Java 处理。若 `network=false`，该项未执行。时间余量包含启动、调度与收尾，不能视作纯内核时间。
- `switches` 仅让隔离 Activity 退到后台并重新拉起，按实际停止与恢复回调逐次核对。每次回前台跑 1000 步 Rust 计划，采集内存、句柄及耗时，完整执行 100 次。期间不读取其它应用页面。冒烟只执行两轮，不能据此确认 100 次切换稳定性。
