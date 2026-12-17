"""读取隔离压测包的原始输出，核对实际执行路径并汇总 R10～R13 指标。"""
from argparse import ArgumentParser
from collections import defaultdict
import gzip
import json
import math
from pathlib import Path
import re

from r0 import difference, group_result, read_suite


def read_status(path):
    """保留每个 JSON 状态行。测试失败或截断时不产生通过报告。"""
    data = path.read_bytes()
    text = data.decode("utf-16" if data.startswith((b"\xff\xfe", b"\xfe\xff")) else "utf-8-sig")
    if any(s in text for s in ("FAILURES!!!", "INSTRUMENTATION_FAILED:", "Process crashed.")):
        raise ValueError(f"{path} 测试失败，原始输出需要单独留存")
    rows = []
    for line in text.splitlines():
        match = re.search(r"(?:INSTRUMENTATION_STATUS: )?r0=(\{.*\})\s*$", line)
        if match:
            rows.append(json.loads(match.group(1)))
    if not rows and all(line.startswith("{") for line in text.splitlines() if line.strip()):
        rows = [json.loads(line) for line in text.splitlines() if line.strip()]
    if not rows:
        raise ValueError(f"{path} 缺少 r0 状态行")
    if "INSTRUMENTATION_STATUS:" in text and not re.search(r"OK \(\d+ tests?\)", text):
        raise ValueError(f"{path} 输出缺少完成标记")
    return rows


def require(condition, message):
    if not condition:
        raise ValueError(message)


def summarize(rows):
    """分批核验。保留预热原始行，统计最近秩 P50/P95 和最大值。"""
    grouped = defaultdict(dict)
    result = {}
    for row in rows:
        kind = row.get("kind")
        if kind == "env":
            continue
        if kind == "memory":
            require(row["handles"] == 0, "清理后句柄仍存活")
            require("memory" not in result, "重复原生内存采样")
            result["memory"] = row
            continue
        require(kind in {"engine", "loop", "startup", "equivalent"}, f"未知数据 {kind}")
        n, case, index = row["n"], row["case"], row["round"]
        require("error" not in row and (kind == "equivalent" or row["actual"] == n), f"{case} 输出不符")
        if kind == "engine":
            require(row["steps"] == row["sleeps"] == n, f"{case} 步数不符")
            require(row["nativeRuns"] == 1 and row["path"] == "RUST_VM", f"{case} 执行路径不符")
            require(0 <= row["cachedBytes"] <= 16 * 1024**2, "超过计划预算")
            if case == "T13" and index >= 0:
                require(row["hits"] == 1 and row["compiles"] == 0, "重复启动未命中")
            if case == "compile":
                require(row["compiles"] == 1, "冷编译未执行")
            if case == "depth":
                require(abs(row["firstDepth"] - row["lastDepth"]) <= 2, "顺序栈深异常")
        elif kind == "equivalent":
            path = row["path"]
            require(case in ("T02", "T03") and n in (10000, 100000), "等量对照工作量有误")
            require(row["result"] == (n if case == "T02" else n * (n - 1) // 2), "累加结果不符")
            require(path in ("java", "rust", "direct") or (path in ("vm", "reuse") and case == "T02"), "未知测量路径")
            require(row["nativeRuns"] == int(path == "rust") and row["javaRuns"] == int(path in ("java", "reuse")),
                    "等量测试业务路径不符")
            require(row["steps"] == (n + 1 if path == "rust" else 0), "等量测试业务步数不符")
            require(0 < row["ns"] <= row["drainedNs"], "排空计时不符")
            native = path in ("rust", "vm")
            if native:
                require(0 < row["jniCalls"] <= 8 + 3 * ((n + 512) // 512) and row["bytes"] > 0,
                        "等量测试 JNI 批次不符")
            else:
                require(row["jniCalls"] == row["bytes"] == 0, "等量测试 Java 路径含 JNI")
            require(0 <= row["compileNs"] <= row["prepareNs"] <= row["ns"], "编译计时不符")
            case += "/" + path
        elif kind == "startup":
            require(row["engine"] in ("java", "rust"), "缺少启动执行路径")
            native = row["engine"] == "rust"
            require(row["path"] == ("RUST_VM" if native else "JAVA"), "启动发生回退")
            require(row["hits"] == int(native) and 0 <= row["startupAlloc"] <= row["alloc"],
                    "启动命中或分配计数不符")
            case += "/" + row["engine"]
        else:
            require(row["engine"] in ("java", "reuse", "rust"), "缺少循环执行路径")
            expected = "RUST_COMPUTE" if row["engine"] == "rust" else "JAVA"
            require(row["path"] == expected, f"{case} 发生回退")
            require(case in ("writes", "reads", "mixed", "batch"), "未知循环工作量")
            require(row["steps"] == n * (1 if case == "writes" else 2) + 1, "循环进度不符")
            require((row["jniCalls"] > 0) == (row["engine"] == "rust"), "循环 JNI 调用与路径不符")
            case += "/" + row["engine"]
        name = f"{case}/{n}"
        require(index not in grouped[name], f"{name} 重复样本 {index}")
        item = row.copy()
        if kind == "engine" and "toStackNs" in row:
            item["endToEndNs"] = row["toStackNs"] + row["executeNs"] + row["finishNs"]
            require(item["endToEndNs"] == row["ns"], f"{name} 计时分段边界不一致")
        if "jniNs" in row:
            require(row["ns"] > 0 and row["jniNs"] >= 0, f"{name} 计时缺失")
            # 计入 JNI 内部 Rust 的全部工作，不能视为纯传输耗时。
            item["nativeTimeRatio"] = row["jniNs"] / row["ns"]
        resources = row.get("resources", {})
        for field in ("thermal", "tempTenthsC", "pssKiB", "javaBytes", "nativeBytes", "threads"):
            if field in resources:
                item[field] = resources[field]
        grouped[name][index] = item
    require(grouped, "无性能样本")
    for name, samples in sorted(grouped.items()):
        warm = samples.pop(-1, None)
        count = len(samples)
        require(count > 0 and sorted(samples) == list(range(count)), f"{name} 轮次缺失")
        item = {"rounds": count, "warmed": warm is not None}
        for key in sorted(samples[0]):
            if key in {"round", "n"} or type(samples[0][key]) not in (int, float):
                continue
            values = sorted(row[key] for row in samples.values())
            item[key] = {"p50": values[math.ceil(count * 0.5) - 1],
                         "p95": values[math.ceil(count * 0.95) - 1], "max": values[-1]}
        result[name] = item
    return result


def validate(summary):
    """正式样本达到指定规模才允许归入完整阶段报告。"""
    for n in (1000, 3000, 10000):
        for case in ("compile", "T01-probe"):
            row = summary[f"{case}/{n}"]
            minimum = 30 if case == "T01-probe" and n == 1000 else 10
            require(row["warmed"] and row["rounds"] >= minimum, f"{case}/{n} 缺少轮次或预热")
    require(summary["T13/1000"]["warmed"] and summary["T13/1000"]["rounds"] >= 100,
            "T13 至少预热 1 次并启动 100 次")
    for side in ("java", "rust"):
        row = summary[f"T13-start/{side}/1000"]
        require(row["warmed"] and row["rounds"] >= 10, f"{side} 独立启动分配轮次不足")
    require(summary["depth/50000"]["rounds"] >= 1, "五万张链未验证")
    require(summary["memory"]["n"] == 10000 and summary["memory/10000"]["rounds"] >= 5,
            "缺少万卡内存采样")


def load_baseline(folder):
    """各阶段报告格式不同，按原始数据的哈希复核后取相同子集。"""
    env, records = read_suite(folder, "runtime")
    grouped = defaultdict(list)
    for row in records:
        if row["case"] in ("T01-probe", "T13"):
            if "error" not in row:
                row["endToEndNs"] = row["toStackNs"] + row["executeNs"] + row["finishNs"]
            grouped[f"{row['case']}/{row['n']}"].append(row)
    return {"env": {"runtime": env}, "groups": {k: group_result(v) for k, v in grouped.items()}}


def compare_chains(rows, metadata, baseline):
    """复用 R0 的采样口径和温度门槛。只比较时间边界相同的分段与整轮分配。"""
    headers = [row for row in rows if row.get("kind") == "env"]
    require(headers, "缺少设备环境")
    env = {field: metadata[field] for field in ("serial", "system", "size", "fixture")}
    for key in ("model", "api", "abi", "refreshHz", "heapLimit", "density"):
        require(len({row[key] for row in headers}) == 1, f"采集环境发生变化 {key}")
        env[key] = headers[0][key]
    grouped = defaultdict(list)
    for row in rows:
        if row.get("case") not in ("T01-probe", "T13", "compile"):
            continue
        for field in ("tempTenthsC", "thermal"):
            require(row.get("resources", {}).get(field, -1) >= 0, f"缺少 {field}")
        key = f"{row['case']}/{row['n']}"
        # R0.ns 包含外部测量包装与校验。另用三个互斥区间还原构造至 run.run() 返回。
        entry = {field: row[field] for field in ("case", "n", "round", "actual", "ns", "runNs",
                                                 "toStackNs", "executeNs", "finishNs", "resources")}
        entry["endToEndNs"] = row["toStackNs"] + row["executeNs"] + row["finishNs"]
        entry.update(kind="runtime", expected=row["n"], delta_alloc=row["alloc"], delta_gc=row["gc"])
        grouped[key].append(entry)
    require(grouped, "未选中顺序链")
    candidate = {"env": {"runtime": env}, "groups": {}}
    metrics = {"endToEndNs", "runNs", "toStackNs", "executeNs", "finishNs", "delta_alloc", "delta_gc",
               "thermal", "tempTenthsC", "pssKiB", "javaBytes", "nativeBytes"}
    for key, group in grouped.items():
        current = group_result(group)
        current["metrics"] = {k: v for k, v in current["metrics"].items() if k in metrics}
        candidate["groups"][key] = current
    # Java 每轮复制任务，没有 Rust 计划。冷编译与命中组都与相同工作量的探针轮对照。
    reference = {"env": baseline["env"], "groups": {}}
    for key in grouped:
        base_key = key.replace("compile/", "T01-probe/")
        if base_key in baseline["groups"]:
            reference["groups"][key] = baseline["groups"][base_key]
    return difference(reference, candidate)


def validate_mix(rows, matched=False):
    """两种负载、每轮两侧齐全，且热等级和中位温度满足 R0 标准。"""
    workloads = ("writes", "reads", "mixed", "batch") if matched else ("writes", "mixed")
    sides = ("java", "reuse", "rust") if matched else ("java", "rust")
    names = {(work, side) for work in workloads for side in sides}
    grouped = defaultdict(list)
    for row in rows:
        if row.get("kind") == "loop":
            grouped[row["case"], row["engine"]].append(row)
    require(grouped.keys() == names, "循环对照组不完整")
    require(len({row["n"] for group in grouped.values() for row in group}) == 1, "循环规模不一致")
    rounds = len(grouped["writes", "java"]) - 1
    require(rounds >= (12 if matched else 10), "循环采样轮次不足")
    if matched:
        for work in workloads:
            group = [row for row in rows if row.get("case") == work]
            expected = [sides[(index + side) % 3] for index in range(-1, rounds) for side in range(3)]
            require([row["engine"] for row in group] == expected, "三组对照未按轮旋转")
    for group in grouped.values():
        require([v["round"] for v in group] == list(range(-1, rounds)), "循环预热或轮次不一致")
    for work in workloads:
        for key, tolerance in (("thermal", 0), ("tempTenthsC", 30)):
            medians = []
            for side in sides:
                values = sorted(row["resources"][key] for row in grouped[work, side][1:])
                require(values[0] >= 0, f"缺少 {key}")
                medians.append(values[(rounds - 1) // 2])
            require(max(medians) - min(medians) <= tolerance, f"{work} 环境不可比 {key}")


def validate_equivalent(rows):
    """检查 T02、T03 同轮旋转、设备、预热和热环境，避免混合不同路径与工作量。"""
    require(len([r for r in rows if r["kind"] == "env"]) == 1, "需且仅需一份采集环境")
    series = [r for r in rows if r["kind"] != "env"]
    expected = []
    for n in (10000, 100000):
        for case, paths in (("T02", ("direct", "java", "reuse", "rust", "vm")), ("T03", ("direct", "java", "rust"))):
            rounds = 15 if case == "T02" else 12
            for index in range(-1, rounds):
                for pos in range(len(paths)):
                    expected.append((case, n, index, paths[(index + pos) % len(paths)]))
            by_case = [r for r in series if r["n"] == n and r["case"] == case and r["round"] >= 0]
            for key, tolerance in (("thermal", 0), ("tempTenthsC", 30)):
                medians = []
                for path in paths:
                    values = sorted(r["resources"][key] for r in by_case if r["path"] == path)
                    require(len(values) == rounds and values[0] >= 0, f"{case}/{n}/{path} 样本缺失")
                    medians.append(values[(rounds - 1) // 2])
                require(max(medians) - min(medians) <= tolerance, f"{case}/{n} 环境不可比 {key}")
    require(all(r["kind"] == "equivalent" for r in series), "不接受其他测量范围")
    require([(r["case"], r["n"], r["round"], r["path"]) for r in series] == expected, "等量对照轮换不符")


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("logs", type=Path, nargs="+")
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--full", action="store_true")
    parser.add_argument("--mix", action="store_true")
    parser.add_argument("--matched", action="store_true")
    parser.add_argument("--equivalent", action="store_true")
    parser.add_argument("--env", type=Path, help="采集设备 serial、system、size 和 fixture 的 JSON")
    parser.add_argument("--baseline", action="append", type=Path, default=[], help="已有 R0 格式报告目录，可多次指定")
    args = parser.parse_args()
    rows = [row for log in args.logs for row in read_status(log)]
    summary = summarize(rows)
    if args.full:
        validate(summary)
    if args.equivalent:
        validate_equivalent(rows)
    if args.mix or args.matched:
        validate_mix(rows, args.matched)
    comparisons = {}
    if args.baseline:
        require(args.env is not None, "跨阶段对照需要提供 --env")
        env = json.loads(args.env.read_text(encoding="utf-8-sig"))
        for folder in args.baseline:
            baseline = load_baseline(folder)
            label = folder.parent.name if folder.name == "runtime" else folder.name
            require(label not in comparisons, "重复基线目录")
            comparisons[label] = compare_chains(rows, env, baseline)
    args.out.mkdir(parents=True, exist_ok=True)
    if comparisons:
        (args.out / "comparison.json").write_text(json.dumps(comparisons, indent=2) + "\n",
                                                   encoding="utf-8", newline="\n")
    body = "".join(json.dumps(row, ensure_ascii=False, separators=(",", ":")) + "\n" for row in rows)
    (args.out / "samples.jsonl.gz").write_bytes(gzip.compress(body.encode(), mtime=0))
    (args.out / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n",
                                            encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
