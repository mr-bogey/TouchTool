"""R3 真机空间索引采集和离线核对。与 R0 共用独立测试包及校验摘要。"""
import argparse
import csv
from pathlib import Path

import r0


def spatial(folder):
    """核对交错样本和稳定命中数。分配和耗时按批统计。"""
    env, samples = r0.read_suite(folder, "spatial")
    memory = [s for s in samples if s["case"] == "memory"]
    if (len(memory) != 6 or {(m["cell"], m["dense"]) for m in memory} !=
            {(cell, dense) for cell in (32, 64, 128) for dense in (True, False)}):
        raise ValueError("缺少分区尺寸对照")
    if any(m["savedTaskCount"] for m in memory):
        raise ValueError("专用压测包内有任务存档，先核对其来源，不混用不同初始状态")
    output = []
    for case in ("sparse", "dense", "whole"):
        rows = [s for s in samples if s["case"] == case]
        count = 16 if case == "whole" else 128
        if ([(r["round"], r["index"]) for r in rows] !=
                [(i, bool((i+j) % 2)) for i in range(30) for j in (0, 1)] or
                len({r["hits"] for r in rows}) != 1 or
                any(r["ns"] <= 0 or r["queries"] != count or r["hits"] <= 0 or
                    r["bytes"] < 0 or r["gc"] < 0 for r in rows)):
            raise ValueError("命中数、交错顺序或样本不符 " + case)
        line = dict(case=case, pairs=30, queries=count, hits=rows[0]["hits"])
        for flag, label in [(False, "scan"), (True, "index")]:
            part = [r for r in rows if r["index"] == flag]
            for key in ("ns", "bytes", "candidates", "scanned"):
                stats = r0.quantiles(r[key] for r in part)
                for q in ("p50", "p95", "p99"):
                    line[f"{label}_{key}_{q}"] = stats[q]
            line[label+"_gc"] = sum(r["gc"] for r in part)
        for q in ("p50", "p95"):
            line["reduction_"+q] = 1-line["index_ns_"+q]/line["scan_ns_"+q]
        output.append(line)
    return dict(env=env, memory=memory, measurements=output)


def peaks(folder):
    """所有规模含预热，逐项取样本中的进程峰值。"""
    env, rows = r0.read_suite(folder, "blueprint")
    result = {}
    for row in rows:
        k = f"{row['case']}/{row['n']}"
        item = result.setdefault(k, {})
        for key in ("pssKiB", "javaBytes", "nativeBytes"):
            item[key] = max(item.get(key, 0), row["resources"][key])
    start = next(r for r in rows if r["case"] == "T14" and r["round"] == 0)
    result["T14/100"]["retainedPssKiB"] = rows[-1]["exit"]["pssKiB"] - start["before"]["pssKiB"]
    return result


def report(folder):
    """分开统计专项和含加载、手势、窗口回收的真机矩阵。"""
    result = [spatial(folder), spatial(folder / "repeat")]
    scene = r0.analyze(folder)
    expected = {k for k in r0.MATRIX if k.startswith(("T09/", "T10/", "T14/"))}
    if (set(scene["groups"]) != expected or scene["incomplete"] or
            any(not v["complete"] or v["failures"] or v["warmupErrors"] for v in scene["groups"].values())):
        raise ValueError("蓝图回归不完整或存在失败")
    for k in ("serial", "model", "version", "api", "abi", "apkBytes", "heapLimit"):
        if any(group["env"][k] != scene["env"]["blueprint"][k] for group in result):
            raise ValueError("构建或环境不一致 " + k)
    labels = list(result[0]["measurements"][0])
    with (folder / "summary.csv").open("w", encoding="utf8", newline="") as fp:
        writer = csv.DictWriter(fp, ["run", *labels], lineterminator="\n")
        writer.writeheader()
        for run, group in enumerate(result, 1):
            for row in group["measurements"]:
                writer.writerow(dict(run=run, **row))
                print(run, row["case"], "P50", round(row["reduction_p50"], 4),
                      "P95", round(row["reduction_p95"], 4))
    baseline = peaks(r0.ROOT / "docs/reports/performance/R0")
    live = peaks(folder)
    output = dict(runs=result, blueprint=scene["groups"], r0Peaks=baseline, peaks=live)
    if r0.read_suite(folder / "scan", "blueprint"):
        scan = r0.analyze(folder / "scan")
        if (set(scan["groups"]) != expected or scan["incomplete"] or
                any(not v["complete"] or v["failures"] or v["warmupErrors"] for v in scan["groups"].values())):
            raise ValueError("回退蓝图矩阵未通过")
        for key in ("serial", "model", "version", "api", "abi", "apkBytes"):
            if scan["env"]["blueprint"][key] != scene["env"]["blueprint"][key]:
                raise ValueError("全量遍历对照环境不一致 " + key)
        output["scan"] = scan["groups"]
    for name in ("T09", "T10"):
        for mode in ("scan", "index"):
            sub = folder / "reverse" / name / mode
            if not r0.read_suite(sub, "blueprint"):
                continue
            extra = r0.analyze(sub)
            if (set(extra["groups"]) != {k for k in expected if k.startswith(name+"/")} or
                    extra["incomplete"] or any(not v["complete"] or v["failures"] or v["warmupErrors"]
                                               for v in extra["groups"].values())):
                raise ValueError("反序复测异常 " + name + mode)
            output.setdefault("reverse", {}).setdefault(mode, {}).update(extra["groups"])
    r0.write_json(folder / "summary.json", output)
    if (any(row["pssKiB"] > baseline[case]["pssKiB"] * 1.05 or
            row["javaBytes"] > scene["env"]["blueprint"]["heapLimit"] * .85 for case, row in live.items())
            or live["T14/100"]["retainedPssKiB"] > 32*1024):
        raise ValueError("进程内存超预算")
    for group in result:
        if any(not 0 < row["retained"] <= 8*1024*1024 for row in group["memory"] if row["cell"] == 64):
            raise ValueError("64 格索引超出常驻内存预算或缺测")
        if any(group["measurements"][0]["reduction_"+q] < .70 for q in ("p50", "p95")):
            raise ValueError("稀疏查询降幅未达标")
    for i in (1, 2):
        for q in ("p50", "p95"):
            if all(group["measurements"][i]["reduction_"+q] < -.05 for group in result):
                raise ValueError("密集或全图查询重复退化")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("suite", choices=["spatial", "blueprint", "scan", "report"])
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("-s", "--serial")
    parser.add_argument("--only", choices=["T09", "T10", "T14"])
    args = parser.parse_args()
    if args.suite == "report":
        report(args.out)
    else:
        if not args.serial:
            parser.error("真机采样需要 -s")
        r0.SUITES["spatial"] = "ui.blueprint.SpatialBenchTest"
        if args.suite == "scan":
            args.suite = "blueprint"
            r0.SUITES["blueprint"] = "ui.blueprint.SpatialFallbackTest"
        args.rounds = 30 if args.suite == "spatial" else 10
        args.seconds = 28800
        r0.run(args)
