"""R2 独立开关、半小时稳定性和 R0/R1 冻结任务矩阵。采集只使用真机专用包。"""
import argparse
import csv
from pathlib import Path
from statistics import median

import r0

CASES = {"compare": "perf.RuntimeCompareTest", "steady": "perf.RuntimeIndexBenchTest"}
HIGH = ["T02/10000", "T02/100000", "T03/10000", "T03/100000", "T05/10", "T05/50", "T05/100"]


def switches(rows):
    """每个固定开关组合预热一轮，统计 30 个独立批次。"""
    summary = []
    if len(rows) != 248:
        raise ValueError("对照总批数不符")
    for case, size, unit in [("dynamic", 1000, 5050), ("lookup", 5000, 4)]:
        for mask in range(4):
            group = [r for r in rows if r["case"] == case and r["mask"] == mask]
            if ([r["round"] for r in group] != list(range(-1, 30)) or
                    any(r["result"] != size * unit or r["n"] != size or r["ns"] <= 0
                        or r["bytes"] < 0 or r["gc"] < 0 for r in group)):
                raise ValueError(f"对照样本缺失或无效 {case} {mask}")
            real = group[1:]
            line = dict(case=case, mask=mask, cache=bool(mask & 1), index=bool(mask & 2),
                        count=len(real), batch=size, gc=sum(r["gc"] for r in real))
            for key in ("bytes", "ns"):
                stats = r0.quantiles(r[key] for r in real)
                for p in ["p50", "p95", "p99"]:
                    line[key + "_" + p] = stats[p]
            for key in ("javaBytes", "nativeBytes", "pssKiB", "tempTenthsC", "thermal"):
                line[key + "_max"] = max(r["resources"][key] for r in real)
            summary.append(line)
    return summary


def steady(rows):
    """拒绝断档、回收缺测和跳过计算。剔除启动分钟，比较首尾五分钟并检查稳态趋势。"""
    if [r["targetSec"] for r in rows] != list(range(0, 1801, 60)):
        raise ValueError("缺少分钟样本")
    for i, row in enumerate(rows):
        if not (i * 60000 <= row["durationMs"] < i * 60000 + 5000 and
                row["calculations"] == i * 600000 and row["sum"] == row["calculations"] * 5050 and
                row["liveJavaBytes"] > 0 and row["gc"] > (rows[i-1]["gc"] if i else 0)):
            raise ValueError(f"第 {i} 分钟的负载、时间或 GC 计数无效")
    live = [r["liveJavaBytes"] for r in rows[1:]]
    blocks = [median(live[i:i+5]) for i in range(0, 30, 5)]
    return dict(minutes=30, calculations=rows[-1]["calculations"], liveMedianBytes=blocks,
                liveDelta=blocks[-1]-blocks[0], livePeak=max(live),
                stable=blocks[-1]-blocks[0] <= max(blocks[0]*.05, 256*1024)
                and not all(a < b for a, b in zip(blocks, blocks[1:])),
                pssPeakKiB=max(r["pssKiB"] for r in rows), gc=rows[-1]["gc"]-rows[0]["gc"],
                alloc=rows[-1]["alloc"]-rows[0]["alloc"], threads=rows[-1]["threads"])


def memory(folder):
    """内存峰值覆盖从进程首次启动到矩阵结束的所有采样，另列去掉预热的值。"""
    env, rows = r0.read_suite(folder, "runtime")
    stats = {}
    for label, batch in (("all", rows), ("formal", [r for r in rows if r["round"] >= 0])):
        resources = [r["resources"] for r in batch if "resources" in r]
        stats[label] = {key: max(item[key] for item in resources)
                        for key in ("javaBytes", "nativeBytes", "pssKiB", "thermal")}
        stats[label]["gc"] = sum(row.get("delta_gc", 0) for row in batch)
    stats["heapLimit"] = env["heapLimit"]
    return stats


def analyze(folder):
    """对照基线的原始计数；不同温区的历史耗时不输出为加速比。"""
    env, samples = r0.read_suite(folder, "compare")
    steady_env, minutes = r0.read_suite(folder, "steady")
    matrix = r0.analyze(folder)
    runtime = matrix["env"]["runtime"]
    for key in ("serial", "system", "model", "api", "abi", "version", "apkBytes", "heapLimit"):
        if len({e[key] for e in (env, steady_env, runtime)}) != 1:
            raise ValueError("R2 构建或设备混用 " + key)
    cases = {k for k in r0.MATRIX if not k.startswith(("T09/", "T10/", "T12/", "T14/"))}
    groups = matrix["groups"]
    if (set(groups) != cases or matrix["incomplete"] or
            any(not r["complete"] or r["warmupErrors"] or r["failures"] for r in groups.values())):
        raise ValueError("运行时矩阵缺项或存在失败")
    summary = switches(samples)
    with (folder / "summary.csv").open("w", encoding="utf8", newline="") as out:
        writer = csv.DictWriter(out, fieldnames=list(summary[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(summary)
    report = dict(env=env, steady=steady(minutes), switches=summary, runtime=runtime,
                  passed=sum(r["passed"] for r in groups.values()), high={}, reductions={})
    # 复测与早期交替负载分别保留，避免把不同顺序的批次混在一起。
    for name in ("repeat", "mixed", "mixed/repeat"):
        other = r0.read_suite(folder / name, "compare")
        if other:
            if any(other[0][k] != env[k] for k in ("serial", "version", "apkBytes")):
                raise ValueError("复测环境不一致")
            report[name] = switches(other[1])
    if r0.read_suite(folder / "repeat", "runtime"):
        repeat = r0.analyze(folder / "repeat")
        if (set(repeat["groups"]) != cases or repeat["incomplete"] or
                any(not r["complete"] or r["warmupErrors"] or r["failures"] for r in repeat["groups"].values())):
            raise ValueError("复测任务矩阵不完整")
        report["repeatPassed"] = sum(r["passed"] for r in repeat["groups"].values())
    for stage in ("R0", "R1", "R2"):
        data = matrix if stage == "R2" else r0.analyze(r0.ROOT / "docs/reports/performance" / stage)
        for key in ("serial", "model", "system", "api", "abi", "fixture", "heapLimit"):
            if runtime[key] != data["env"]["runtime"][key]:
                raise ValueError("历史设备或输入不符 " + key)
        high = report["high"][stage] = {}
        for case in HIGH:
            group = data["groups"][case]
            stats = group["metrics"]
            if (not group["complete"] or group["failures"] or group["expected"] != groups[case]["expected"]
                    or stats["delta_alloc"]["count"] != group["total"]):
                raise ValueError("分配对照无效 " + case)
            high[case] = {k: stats[k] for k in ("delta_alloc", "ns", "delta_gc", "tempTenthsC")}
    for p in ("p50", "p95"):
        allocations = {stage: sum(group["delta_alloc"][p] for group in high.values())
                       for stage, high in report["high"].items()}
        # 一个固定负载包中每个规模各执行一次，避免由轮次数量改变权重。
        report["reductions"][p] = dict(
            totalBytes=allocations, vsR0=1-allocations["R2"]/allocations["R0"],
            vsR1=1-allocations["R2"]/allocations["R1"],
            dynamic=min(1-summary[i+1]["bytes_"+p]/summary[i]["bytes_"+p] for i in (0, 2)),
            lookup=min(1-summary[i+2]["ns_"+p]/summary[i]["ns_"+p] for i in (4, 5)))
    roots = r0.ROOT / "docs/reports/performance"
    report["memory"] = mem = {key: memory(path) for key, path in
                              [("R0", roots / "R0"), ("R1", roots / "R1"), ("R2", folder)]}
    if "repeatPassed" in report:
        mem["repeat"] = memory(folder / "repeat")
    r0.write_json(folder / "summary.json", report)
    print(report["steady"], report["reductions"], report["passed"])
    for key in ("R2", "repeat"):
        if key in mem and (mem[key]["all"]["javaBytes"] > mem[key]["heapLimit"]*.85 or
                           mem[key]["all"]["pssKiB"] > mem["R0"]["all"]["pssKiB"]*1.05):
            raise ValueError("运行时矩阵超出内存预算 " + key)
    if (not report["steady"]["stable"] or
            any(s[i+1]["bytes_"+p] > .50*s[i]["bytes_"+p]
                for s in (summary, report.get("repeat", [])) if s for i in (0, 2) for p in ("p50", "p95")) or
            any(r["dynamic"] < .50 or r["vsR0"] < .25 for r in report["reductions"].values())):
        raise ValueError("R2 稳定性或分配门槛未通过")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("suite", choices=[*CASES, "runtime", "report"])
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("-s", "--serial")
    args = parser.parse_args()
    if args.suite == "report":
        analyze(args.out)
    else:
        if not args.serial:
            parser.error("真机采样需要 -s")
        r0.SUITES.update(CASES)
        args.rounds, args.seconds, args.only = 10, 1800, None
        r0.run(args)
