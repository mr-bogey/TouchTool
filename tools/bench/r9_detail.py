"""T11 的无探针主样本、实时窗口与分项诊断独立汇总。"""
import argparse
import gzip
import hashlib
import json
import time
from pathlib import Path

import r0


def analyze(folder, rounds):
    """检查两个进程的交错顺序与完整读回断言，预热不计入正式分位数。"""
    result = {}
    processes = set()
    for order in range(2):
        root = folder / str(order)
        file = root / "detail.jsonl"
        content = file.read_bytes() if file.exists() else gzip.decompress(file.with_suffix(".jsonl.gz").read_bytes())
        env = json.loads((root / "detail-env.json").read_text("utf8"))
        if hashlib.sha256(content).hexdigest() != env["sha256"]:
            raise ValueError("原始采样哈希不符")
        rows = [json.loads(line) for line in content.splitlines()]
        if rows.pop(0)["kind"] != "env":
            raise ValueError("缺少设备信息")
        official = [r for r in rows if r["kind"] == "detail" and not r["probe"]]
        expected = [(n, i, "original" if (i + order + j) % 2 else "off")
                    for n in [50, 1000] for i in range(-2, rounds) for j in range(2)]
        if expected != [(r["n"], r["round"], r["case"]) for r in official]:
            raise ValueError("顺序、模式或样本量不符")
        pids = {r["pid"] for r in official}
        if len(pids) != 1 or pids & processes:
            raise ValueError("需要两次独立进程")
        processes.update(pids)
        for r in official:
            if (r["logs"] != (r["n"] + 2 if r["case"] == "original" else 0)
                    or r["live"] or r["committedNs"] <= 0 or r["alloc"] <= 0):
                raise ValueError("日志数量、耗时或分配异常")
        for n in [50, 1000]:
            for mode in ("off", "original"):
                samples = [r for r in official if r["case"] == mode and r["n"] == n and r["round"] >= 0]
                result[f"{order}/{n}/{mode}"] = {
                    k: r0.quantiles(r[k] for r in samples)
                    for k in ("returnNs", "readableNs", "committedNs", "alloc", "gc")}
            for live in (False, True):
                diagnostic = [r for r in rows if r["kind"] == "detail" and r["probe"]
                              and r["n"] == n and r["live"] == live]
                if [r["round"] for r in diagnostic] != list(range(3)):
                    raise ValueError("分项诊断缺失")
                result[f"{order}/{n}/probe-{live}"] = {
                    k: r0.quantiles(r[k] for r in diagnostic)
                    for k in ("snapshotNs", "thumbNs", "serializeNs", "lockNs", "writeNs", "notifyNs", "records")}
        fixtures = [r for r in rows if r["kind"] == "fixture"]
        if ([r["case"] for r in fixtures] != ["loop", "mutable-image", "child", "parallel"]
                or fixtures[1]["thumbNs"] <= 0 or fixtures[3]["total"] != 5):
            raise ValueError("扩展夹具不完整")
        result[f"{order}/fixtures"] = fixtures
    r0.write_json(folder / "summary.json", result)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", "--serial")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--rounds", type=int, default=30)
    args = parser.parse_args()
    if args.serial:
        r0.SUITES["detail"] = "perf.DetailLogBenchTest"
        for i in range(2):
            time.sleep(3)
            r0.run(argparse.Namespace(serial=args.serial, suite="detail", rounds=args.rounds,
                                      seconds=0, only=str(i), out=args.out / str(i)))
    analyze(args.out, args.rounds)
