# 同算法对照

隔离包使用 `-Pr0Benchmark=true` 和相同的版本号、签名。A、B、X 的台架、Android Test 入口和样本矩阵需保持一致。正式构建不含 `touch-bench` 原生入口。下列命令在仓库根目录运行，采集时会反复覆盖安装隔离应用与测试包，只能由负责真机的人执行。

```powershell
.\gradlew.bat :app:assembleRelease :app:assembleReleaseAndroidTest -Pr0Benchmark=true -PrustCore=true
python -B tools/bench/r9.py short -s <serial> --a <R0应用> --b <R2应用> --app <X应用> --test <X测试> --out build/rust/results
python -B tools/bench/r9.py soak -s <serial> --app <X应用> --test <X测试> --out build/rust/results
python -B tools/bench/r9.py report --out build/rust/results
```

采集按 ABX、BXA、XAB、AXB 切换应用。每个进程完成所有工作量，每个工作量第 0 轮直接计时，第 1～3 轮各预热一次再测量。首轮是该工作量初次调用，不等于应用冷启动。X 各轮切换 J/C 先后顺序。每个进程单列加载、自检耗时和无效输入断言。原始 JSONL 压缩保存并记录 SHA-256，按组断点续测。汇总前校验环境、样本全集、摘要、重复执行返回值、四实现结果以及 30 分钟混合计算中的资源计数。短测可独立汇总。每档只有三个热样本，最近秩 P95、P99 均为样本最大值。

## 口径

- A 和 B 按各自 APK 的 Java 针脚、集合和任务存档对象完成等量工作。例外是 N12 的模拟指令数组和 N13 的数组复制。N06/N07 均建立对象哈希索引，不能据此推断旧引擎每条连线的实际查询时间。
- X 中的 J、C 共享由同一 Java 方法生成的只读输入。J 用紧凑数组和简化指令循环，C 在 Rust 中按相同顺序计算。N01～N05 涵盖整数回绕、双精度原始位、布尔、槽位读写和复制。N06/N07 用 10000 个槽位按步距 37 取值或沿连线跳转。N08 遍历连续槽，N09 建开放寻址表并查询，N10 按 UTF-16 码元计算摘要。N11 的 J/C 只校验预提取的链式索引，A/B 还含 Gson 反序列化，三者差异不能替代正式计划的编译测量。N12 反复解释 1024 条混合指令，不改业务步数上限。N14 混合运算按分钟交替重复 J/C。N15 预先建线程池，每实例各算 100 万次，校验所有实例输出一致。
- 时间均以纳秒记录，端到端 `ns` 包含调度、结果封装和 JNI，排除公共输入生成和资源采样。`kernelNs` 只含实现内部运算。C 的 `jniNs` 为含运算、输入复制、输出回写的整次调用，不能与内核时间相加。N15 并发计时用墙钟、最长单实例内核耗时及 JNI 累计值。N13 单列 Java 编码、TTCR 往返、Java 逐字节核验和摘要时间，Java 对照为数组复制加摘要，无独立 Rust 计算内核。
- `nativeAllocBytes` 是原生代码显式分配的输入和工作缓冲区字节数，不含分配器元数据和 JVM 内部支出。Java 分配、GC、CPU 取 ART 和进程计数差，原生堆、Java 堆、PSS 取测量结束快照，峰值仅指采样点最大值。频率取可读取策略当前值的最大值。负数标记缺测。APK 增量按环境记录中的安装包字节数计算。
- `totalPct`、`kernelPct` 为 J 到 C 的热样本中位耗时降幅。负数表示变慢。短调用、未覆盖数据和有外部副作用的路径须单独验证，不能直接套用同算法批处理收益。
