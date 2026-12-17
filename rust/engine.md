# 执行引擎对照

## 启动与回退

默认不接管用户任务。开发包通过 `EngineOptions.configure(true)` 启用全部候选路径，`EngineOptions.configure(false)` 关闭后续启动并释放空闲计划。两个开关都不改存档。单独试验可向 `configure` 传入 `EnumSet<EngineOptions.Feature>`。对运行中实例修改开关不会重放已经开始的业务。

| 条件 | 结果 |
|---|---|
| 缺少 RUST_DATA、RUST_COMPILER 或 RUST_VM 任一项 | 新启动选 JAVA |
| 关闭 RUST_PLAN_CACHE | 允许编译，运行结束后归还一次性计划 |
| 关闭 RUST_CONTEXT | 顺序链保留 Java 整任务副本。计算与复杂任务回退 |
| 关闭 RUST_COMPUTE | 闭合数值循环回退 |
| 关闭 RUST_COMPLEX_TASK | 系统适配请求、复合控制帧、子任务及并行回退 |
| 配置允许但原生能力或输入不符合 | 首次业务前选 JAVA_FALLBACK。原因由对应实例的 getExecutionFallback 返回 |
| 手动入口与固定延时，或支持的系统请求 | RUST_VM。Rust 批量调度，Java 按业务顺序交付进度、日志、随机数、等待和请求 |
| 单层闭合整数或双精度循环 | RUST_COMPUTE。每批最多 512 个业务步骤，Java 读取一次本批轨迹。变量值和通知按原顺序交付 |
| 顺序、条件、嵌套、子任务或并行 | RUST_FRAMES。Rust 负责控制帧，业务层按需取值。含子任务的根仍需复制整树 |

每次执行从 `TaskRunnable.getExecutionPath()` 取实际路径。关闭 RUST_CORE 或缺库也会导致原生能力不可用。并行分支跟随提交方的请求，过期后停止。RUST_VM 与 RUST_COMPUTE 的计划按根任务 ID 登记，使用完整 TTD1 字节比对版本。布局与纯显示备注不进入载荷。原始 ID、UID、类型、针脚顺序、有效连接、标量值改变会触发新计划。Java 资源只有引用槽位，具体对象来自本次工作副本。每次启动仍须生成并比对快照。帧路径不复用 TTD1 计划。

详见[二进制契约](touch-data/README.md)、[原生协议](README.md)、[逐卡支持矩阵](../docs/reports/performance/R14/actions.md)及[五组持续负载](soak.md)。

## 真机采集

在隔离压测包中执行。设备由主调度独占，避免同时运行识图压测、屏幕录制或其它 UI 自动化。使用 `-Pr0Benchmark=true -PrustCore=true` 构建同版本的 Release 和 AndroidTest。每次运行记录应用与测试包 SHA-256、提交号、机型、序列号、系统和构建参数。状态行需完整保留，不能只保存末尾的 JUnit 汇总。

下表省略公共类前缀 `top.bogey.touch_tool.runtime.`。运行 `engine` 包时，其他 suite 的受控性能用例会跳过，报告需另列实际执行数。五万卡链单独启动，防止其它组的预热缓存混入堆峰值。

| suite | 目标 | 检查范围 |
|---|---|---|
| engine | package engine | 结构、作用域、计划、执行、等待、停止、回退、业务请求与资源 |
| engine | class adapter.TaskFramesDeviceTest | 调用、并行、短路、嵌套与过期回调 |
| engineperf | class engine.EnginePerfDeviceTest#chainMatrix | 清空缓存后编译 10 轮。T01-probe 分别 30、10、10 轮。T13 热启动 100 轮 |
| engineperf | class engine.EnginePerfDeviceTest#startupAllocation | 交错 Java 与 Rust，每侧 10 轮热启动，仅此组在压栈位置读分配计数 |
| engineperf | class engine.EnginePerfDeviceTest#nativeMemory | 万卡冷计划 5 轮，总 Native 堆每 5 ms 轮询一次，另列 Rust 采样 |
| engineperf | class engine.EnginePerfDeviceTest#distinctLongChain | 50,000 张独立延时卡，核对首末 JVM 栈深 |
| enginemix | class engine.EngineComputePerfDeviceTest#compare | 写变量与闭合累加各 10 轮，交错两侧，含创建和执行，另报主线程排空时间 |
| enginematched | class engine.EngineComputePerfDeviceTest#matched | 普通 Java、同格式器 Java、Rust 三路轮换。单写、写读回写、混合累加、34 输入累加各 12 轮 |
| engineequivalent | class top.bogey.touch_tool.perf.EngineEquivalentDeviceTest#compare | 此类用完整包名。对齐 T02 独立加一和 T03 单写单读求和，1 万与 10 万次 |

## 汇总与解释

`--env` 指向本轮采集设备的 JSON，含 `serial`、`system`、`size` 和 `fixture`。前三者按 R0 记录命令读取，只有沿用同版 `Bench.chain` 与零延时配置时才能填写同样的输入版本。其余字段直接读取 APK 发出的环境行。每组从轮号 0 起统计，-1 只作预热。压缩归档可解压为 JSONL，直接交给脚本重新计算。

```powershell
python -B tools/bench/engine_report.py chain.log allocation.log memory.log depth.log --full --out result/chain --env device.json --baseline docs/reports/performance/R0 --baseline docs/reports/performance/R2 --baseline docs/reports/performance/R3/runtime
python -B tools/bench/engine_report.py mix.log --mix --out result/mix
python -B tools/bench/engine_report.py matched.log --matched --out result/matched
python -B tools/bench/engine_report.py equivalent.log --equivalent --out result/equivalent
python -B tools/bench/engine_matrix.py --check
```

- `toStackNs` 从构造运行器至压栈，`executeNs` 从压栈至最后一次动作日志出口，`finishNs` 为其余收尾。候选 `prepareNs` 是准备执行器的区间，`compileNs` 仅覆盖原生计划编译和重量查询。区间可能包含彼此，不能相加。整轮相同边界的对照使用 `runNs`。
- `startupAlloc` 只含构造至压栈。R0 只有整轮 `delta_alloc`，不能据此推算 R0 的独立启动分配。候选本轮整体分配用 `alloc`，按同口径分别列出。
- `nativeTimeRatio` 是每轮 `jniNs / ns`，包括实际 Rust 执行时间。它是传输费用的保守上界。Rust 内存按请求字节计量，峰值为进程累计峰值。与总 Native 堆有重叠，不相加。
- `mixed` 含两次赋值、两次取值及一次算术更新，`writes` 是单次变量写入。两组均包含通知开销，工作量与 R0 独立针脚测试不同。对照只解释当前任务，不替代 T02、T03 的原指标。三路轮换中的 reuse 由 Java 实例提供与 Rust 路径相同的通知格式器，仍按每次赋值向主线程发通知。
- `--equivalent` 的 direct 在候选包里沿用 R0 工作量。T02 的 direct 调用 `Bench.sum`，FOR 图每步执行 GET + 1 和 SET，包括通知。T03 每步执行一次 SET 和独立 GET，逐次检查 0 至 n−1 并求和，避免多出第二次写回。T03 的 GET 在 Java、Rust 两端都通过 Java 卡片读取已交付值。
- T02 额外提供 vm 范围，从任务快照至取回全部轨迹、释放句柄，未触发 Java 通知、停止和进度，只作耗时分解。完整图各轮从空缓存开始，`ns` 包含创建、编译、运行及检查结果，`drainedNs` 额外包含主线程队列屏障。每轮通知均保留原触发时序。
- 温度中位数差超过 3 ℃、热等级、设备或输入不一致时，不报跨组收益。保留不完整的原始输出与复测记录，勿将回退或失败混入性能分位。
