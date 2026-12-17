"""R1 复制专项。测量和重算共用同一个校验入口。"""
import argparse
import csv
from pathlib import Path

import r0

CASES = ("PinInteger", "PinLong", "PinFloat", "PinDouble", "PinBoolean",
         "PinString", "PinValueArea", "PinPoint", "PinArea")


def analyze(folder):
    env, rows = r0.read_suite(folder, "copy")
    traces = [r for r in rows if r["case"] == "trace"]
    if (len(traces) != 2 or any(not r["pinBase"] or r["fast"] != r["copier"] or
                                r["fast"] == r["gson"] for r in traces)
            or {r["fast"] for r in traces} != {True, False}):
        raise ValueError("缺少有效的正反向调用跟踪")
    summary = []
    for reset in (False, True):
        for name in CASES:
            line = dict(name=name, operation="newCopy" if reset else "copy", count=30, copies=1000)
            for fast in (False, True):
                group = [r for r in rows if r["case"] == name and r["fast"] == fast and r["reset"] == reset]
                if ([r["round"] for r in group] != list(range(-1, 30)) or
                        any(r["n"] != 1000 or r["ns"] <= 0 or r["bytes"] < 0 for r in group)):
                    raise ValueError(f"样本缺失或无效 {name}")
                for metric in ("ns", "bytes", "gc"):
                    stats = r0.quantiles(r[metric] for r in group[1:])
                    for key in ("p50", "p95", "p99"):
                        line[("fast_" if fast else "old_") + metric + "_" + key] = stats[key]
            for metric in ("ns", "bytes"):
                for key in ("p50", "p95"):
                    suffix = metric + "_" + key
                    line["reduction_" + suffix] = 1 - line["fast_" + suffix] / line["old_" + suffix]
            summary.append(line)
    r0.write_json(folder / "summary.json", dict(env=env, traces=traces, groups=summary))
    with (folder / "summary.csv").open("w", encoding="utf8", newline="") as out:
        writer = csv.DictWriter(out, fieldnames=list(summary[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(summary)
    for metric in ("ns", "bytes"):
        for key in ("p50", "p95"):
            reduction = min(r["reduction_" + metric + "_" + key] for r in summary)
            print(f"{metric} {key} 最小降幅 {reduction:.2%}")
            if reduction < .60:
                raise ValueError("未达到 60% 门槛")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", "--serial", help="省略时只重算现有样本")
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    if args.serial:
        r0.SUITES["copy"] = "perf.CopyBenchTest"
        args.suite, args.rounds, args.seconds, args.only = "copy", 30, 28800, None
        r0.run(args)
    analyze(args.out)
