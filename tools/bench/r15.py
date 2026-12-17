"""R15 真机复核。只统计完成的正式样本，按实际路径拆开显示。"""
import argparse
import collections
import csv
import math
from pathlib import Path

import r0

GROUPS = ("A", "B", "C", "D", "E")
PINS = ("serial", "model", "system", "size", "density", "abi", "api", "heapLimit", "fixture", "refreshHz")
SCENES = ("T09", "T10", "T14")
MOTIONS = ("pan", "zoom", "drag")


def signed_quantiles(values):
    """退出或切换可使 PSS 降低，保留有符号差值，避免只看增长的样本。"""
    seq = sorted(values)
    if not seq:
        return {}
    return dict(count=len(seq), min=seq[0], max=seq[-1],
                **{f"p{p}": seq[math.ceil(len(seq) * p / 100) - 1] for p in (50, 95, 99)})


def frames(samples, refresh_hz):
    """每种手势单独统计。面板刷新周期与产品要求的固定阈值分列。"""
    if not 30 <= refresh_hz <= 240:
        raise ValueError("刷新率缺失或超出预期")
    output = {}
    for motion in MOTIONS:
        key = motion + "FramesNs"
        if not any(key in r for r in samples):
            continue
        if any(not r.get(key) or not all(t > 0 for t in r[key]) for r in samples):
            raise ValueError("手势采样缺失或耗时无效 " + motion)
        times = [t for r in samples for t in r[key]]
        stats = r0.quantiles(times)
        for name, limit in (("framePeriod", 1e9 / refresh_hz), ("8.3ms", 8300000),
                            ("12ms", 12000000), ("16.7ms", 16700000)):
            count = sum(t > limit for t in times)
            stats[name] = {"count": count, "ratio": count / len(times)}
        output[motion] = stats
    return output


def window(samples, refresh_hz):
    """逐次用当前进程打开前的快照作差，失败与预热用例不参与分位数。"""
    valid = [r for r in samples if r["round"] >= 0 and r.get("actual") == r["expected"]
             and not r.get("error") and r.get("ns", 0) > 0]
    if not valid:
        raise ValueError("没有有效的蓝图样本")
    metrics = frames(valid, refresh_hz)
    if valid[0]["case"] != "T14" and set(metrics) != set(MOTIONS):
        raise ValueError("缺失平移、缩放或拖动样本")
    result = dict(frames=metrics, samples=len(valid))
    for key in ("pssKiB", "javaBytes", "nativeBytes", "gc", "gcMs", "blockingGcMs", "alloc", "cpuMs"):
        pairs = [(r["before"].get(key, -1), r["resources"].get(key, -1)) for r in valid]
        if all(min(a, b) >= 0 for a, b in pairs):
            result[key] = signed_quantiles(b - a for a, b in pairs)
    return result


def details(folder):
    """对任意 R0 格式的真机蓝图完整矩阵重算增量内存和超帧比例。"""
    env, rows = r0.read_suite(folder, "blueprint")
    grouped = collections.defaultdict(list)
    for row in rows:
        grouped[f"{row['case']}/{row['n']}"].append(row)
    expected = {f"{name}/{n}" for name in SCENES for n in r0.SIZES[name]}
    if grouped.keys() != expected:
        raise ValueError("蓝图场景不全 " + str(expected ^ grouped.keys()))
    output = {}
    for k, samples in grouped.items():
        group = r0.group_result(samples)
        if not group["complete"] or group["failures"] or group["warmupErrors"]:
            raise ValueError("蓝图测量未通过 " + k)
        output[k] = window(samples, env["refreshHz"])
    return output


def table(folder, output):
    """输出逐场景的手势与资源数据，不将多次重复的内存增量相加。"""
    result = details(folder)
    output.mkdir(exist_ok=True, parents=True)
    r0.write_json(output / "windows.json", result)
    with (output / "frames.csv").open("w", encoding="utf8", newline="") as fp:
        writer = csv.writer(fp, lineterminator="\n")
        writer.writerow(["scene", "motion", "frames", "p50_ns", "p95_ns", "p99_ns",
                         "over_period", "over_8.3ms", "over_12ms", "over_16.7ms"])
        for name, group in result.items():
            for motion, m in group["frames"].items():
                writer.writerow([name, motion, m["count"], m["p50"], m["p95"], m["p99"],
                                 *[m[k]["ratio"] for k in ("framePeriod", "8.3ms", "12ms", "16.7ms")]])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    parser.add_argument("--out", type=Path, required=True)
    options = parser.parse_args()
    table(options.folder, options.out)
