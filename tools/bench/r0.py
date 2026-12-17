"""R0 真机压测。只运行 .r0 测试包，不清数据、修改权限或覆盖其它版本。"""
import argparse
import csv
import hashlib
import json
import math
import gzip
import subprocess
import time
from pathlib import Path

PKG = "top.bogey.touch_tool.r0"
RUNNER = PKG + ".test/androidx.test.runner.AndroidJUnitRunner"
SUITES = {"runtime": "perf.RuntimeBenchTest", "blueprint": "ui.blueprint.BlueprintBenchTest",
          "soak": "perf.EnduranceTest"}
ROOT = Path(__file__).resolve().parents[2]


def write_json(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2, allow_nan=False) + "\n", encoding="utf8")


def run(options):
    """按序独占设备，结果原样落盘。中断的 .partial 与完整样本分开。"""
    adb = ["adb", "-s", options.serial]

    def call(*cmd):
        return subprocess.check_output(adb + list(cmd), timeout=45, encoding="utf8").strip()

    if options.serial.startswith("emulator-") or call("shell", "getprop", "ro.kernel.qemu") == "1":
        raise ValueError("基线必须使用真机")
    if RUNNER not in call("shell", "pm", "list", "instrumentation"):
        raise ValueError("请安装 -Pr0Benchmark=true 构建的 Release 和测试 APK")
    dest = options.out
    dest.mkdir(parents=True, exist_ok=True)
    name = options.suite
    target = dest / (name + ".jsonl")
    raw = dest / (name + ".partial")
    if target.exists() or raw.exists() or (dest / (name + ".jsonl.gz")).exists():
        raise FileExistsError("已有样本，请使用新的 --out 目录")
    case = "top.bogey.touch_tool." + SUITES[name]
    flags = ["-e", "suite", name, "-e", "class", case, "-e", "rounds", str(options.rounds),
             "-e", "seconds", str(options.seconds)]
    if getattr(options, "group", None):
        flags += ["-e", "group", options.group]
    if options.only:
        flags += ["-e", "only", options.only]
    env = dict(serial=options.serial, fixture="R0.1", model=call("shell", "getprop", "ro.product.model"),
               system=call("shell", "getprop", "ro.build.version.release"),
               size=call("shell", "wm", "size"), density=call("shell", "wm", "density"),
               revision=subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
               flags=flags, started=time.strftime("%Y-%m-%dT%H:%M:%S%z"))
    write_json(dest / (name + "-env.json"), env)
    ok = False
    with raw.open("x", encoding="utf8") as fp, (dest / (name + ".log")).open("w", encoding="utf8") as log:
        with subprocess.Popen(adb + ["shell", "am", "instrument", "-w", "-r"] + flags + [RUNNER],
                              stdout=subprocess.PIPE, stderr=subprocess.STDOUT, encoding="utf8",
                              errors="replace") as process:
            for line in process.stdout:
                if line.startswith("INSTRUMENTATION_STATUS: r0="):
                    row = json.loads(line.split("=", 1)[1])
                    print(json.dumps(row, ensure_ascii=False, separators=(",", ":")), file=fp, flush=True)
                    print(name, row.get("case", row["kind"]), row.get("targetSec", row.get("round", "")),
                          row.get("error", ""), flush=True)
                else:
                    print(line.rstrip(), file=log, flush=True)
                    if line.strip() == "OK (1 test)":
                        ok = True
            if process.wait() or not ok or not raw.stat().st_size:
                raise RuntimeError("测试中断或跳过，请检查 " + str(log.name))
    raw.rename(target)
    env.update(finished=time.strftime("%Y-%m-%dT%H:%M:%S%z"),
               sha256=hashlib.sha256(target.read_bytes()).hexdigest())
    write_json(dest / (name + "-env.json"), env)


def quantiles(values):
    """最近秩法。缺测与负计数不参与排序。"""
    seq = sorted(v for v in values if isinstance(v, (int, float)) and v >= 0)
    if not seq:
        return {}
    return {"count": len(seq), "max": seq[-1], **{
        f"p{p}": seq[math.ceil(p * len(seq) / 100) - 1] for p in (50, 95, 99)}}


def read_suite(folder, name):
    """压缩与未压缩样本使用同一份原文摘要。中断的进程即使已有成功行也不计入。"""
    path = folder / (name + ".jsonl")
    compressed = folder / (name + ".jsonl.gz")
    if path.exists() and compressed.exists():
        raise ValueError("同组存在多份数据 " + name)
    if not path.exists() and not compressed.exists():
        return None
    data = gzip.decompress(compressed.read_bytes()) if compressed.exists() else path.read_bytes()
    env = json.loads((folder / (name + "-env.json")).read_text(encoding="utf8"))
    if env["sha256"] != hashlib.sha256(data).hexdigest():
        raise ValueError("原始样本摘要不符 " + name)
    header, *rows = [json.loads(line) for line in data.splitlines()]
    if header["kind"] != "env" or not rows or any(r["kind"] != name for r in rows):
        raise ValueError("样本不完整 " + name)
    if env.get("model") and env["model"] != header.get("model"):
        raise ValueError("设备信息与采样头不符 " + name)
    return {**env, **header}, rows


def verify_soak(rows):
    """每分钟都有持续的工作量，不能把掉线、后台冻结或短跑当作八小时。"""
    if [r["targetSec"] for r in rows] != list(range(0, 28801, 60)):
        return False
    for i, r in enumerate(rows):
        sec = r["targetSec"]
        if not (sec * 1000 <= r["durationMs"] < sec * 1000 + 5000 and
                r["sum"] == 100 * r["cycles"] and 0.98 * sec <= r["cycles"] <= sec + 1):
            return False
        if i and not 58 <= r["cycles"] - rows[i - 1]["cycles"] <= 61:
            return False
    return True


def metrics(samples):
    values = {}

    def record(name, val):
        if isinstance(val, (int, float)) and not isinstance(val, bool) and val >= 0:
            values.setdefault(name, []).append(val)

    for r in samples:
        for key, val in r.items():
            if key.endswith("FramesNs"):
                for frame in val:
                    record(key, frame)
            elif key.endswith("Ns") or key.startswith("delta_") or key in (
                    "ns", "views", "mounted", "maxStack", "copies", "logs", "pins", "actions",
                    "jniCalls", "nativeHandles", "nativeRetainedBytes", "nativeAllocBytes"):
                record(key, val)
        for key in ("pssKiB", "javaBytes", "nativeBytes", "threads", "thermal", "tempTenthsC"):
            record(key, r.get("resources", r).get(key))
            if "exit" in r:
                record("exit_" + key, r["exit"].get(key))
                if key in ("pssKiB", "javaBytes", "nativeBytes") and key in r["exit"]:
                    # 连续切换只挂载一次，保留量以第一轮切换前为准。
                    before = samples[0]["before"] if r["case"] == "T14" else r["before"]
                    if key in before:
                        record("retained_" + key, max(0, r["exit"][key] - before[key]))
        if r["kind"] == "runtime":
            for counter, timer in [("actions", "runNs"), ("pins", "pinLookupNs" if "pinLookupNs" in r else "ns"),
                                   ("n", "ns")]:
                if counter in r and r.get(timer, 0) > 0 and r["case"] != "T01-wait":
                    record(("ops" if counter == "n" else counter) + "PerSec", r[counter] * 1e9 / r[timer])
    return {k: quantiles(v) for k, v in sorted(values.items())}


def group_result(rows):
    warm = [r for r in rows if r["round"] < 0]
    real = [r for r in rows if r["round"] >= 0]
    if len({r["expected"] for r in rows}) != 1:
        raise ValueError("预期值在组内发生变化")
    name = rows[0]["case"]
    good, failed = [], []
    for r in real:
        error = r.get("error")
        if r.get("actual") != r["expected"] or r.get("ns", 0) <= 0:
            error = error or "校验不符或缺少计时"
        if error:
            failed.append({"round": r["round"], "error": error, "at": r.get("at")})
        else:
            good.append(r)
    minimum = 100 if name in ("T13", "T14") else 30 if name in ("T05", "T01-segments") else 10
    if name in ("T01", "T01-probe") and rows[0]["n"] == 1000:
        minimum = 30
    complete = (len(warm) == 1 and len(real) >= minimum and
                [r["round"] for r in rows] == list(range(-1, len(real))))
    return dict(suite=rows[0]["kind"], expected=rows[0]["expected"], total=len(real),
                passed=len(good), warmups=len(warm), warmupErrors=[r["error"] for r in warm if "error" in r],
                complete=complete, failures=failed, metrics=metrics(good))


def analyze(folder):
    result = {"env": {}, "groups": {}, "incomplete": [f.name for f in sorted(folder.glob("*.partial"))]}
    groups = result["groups"]
    for suite in SUITES:
        loaded = read_suite(folder, suite)
        if not loaded:
            continue
        env, rows = loaded
        result["env"][suite] = env
        if suite == "soak":
            ok = verify_soak(rows)
            groups["T12/28800"] = dict(suite=suite, total=1, passed=int(ok), complete=ok,
                                         expected=28800, metrics=metrics(rows) if ok else {},
                                         failures=[] if ok else [{"error": "时间或负载未达标"}])
            continue
        by_key = {}
        for r in rows:
            key = f"{r['case']}/{r['n']}"
            by_key.setdefault(key, []).append(r)
        for key, group in by_key.items():
            groups[key] = group_result(group)
    result["missing"] = sorted(set(MATRIX) - groups.keys())
    result["observer"] = {}
    for n in SIZES["T01"]:
        plain, probe = (groups.get(f"{name}/{n}") for name in ("T01", "T01-probe"))
        if not plain or not probe or not all(g["complete"] and not g["failures"] for g in (plain, probe)):
            continue
        if not all(g["metrics"].get("runNs", {}).get("p50", 0) > 0 for g in (plain, probe)):
            continue
        result["observer"][str(n)] = {
            q: probe["metrics"]["runNs"][q] / plain["metrics"]["runNs"][q] - 1 for q in ("p50", "p95")
        }
    result["complete"] = (not result["incomplete"] and not result["missing"] and
                          all(g["complete"] for g in groups.values()))
    return result


# 规模为工作量或图规模。T14 的数字为连续切换次数。
SIZES = {
    "T01": [1000, 3000, 10000], "T01-probe": [1000, 3000, 10000],
    "T01-limit": [200001], "T01-segments": [1000], "T01-wait": [5],
    "T02": [10000, 100000], "T03": [10000, 100000], "T04": [10, 50, 100],
    "T05": [10, 50, 100], "T06": [1000, 10000], "T07": [100, 1000],
    "T08": [2, 4, 8], "T08-timeout": [2, 4, 8], "T09": [100, 1000, 3000, 10000],
    "T10": [1000, 5000, 10000], "T11-on": [50], "T11-off": [50],
    "T12": [28800], "T13": [1000], "T14": [100], "T15": [10], "T15-clip": [2],
}
MATRIX = [f"{case}/{n}" for case, sizes in SIZES.items() for n in sizes]
SHORT_CASES = {case.split("-")[0] for case in SIZES} - {"T12"}


def difference(base, current):
    """按规模和失败原因分类。缺数据或环境变化时不产生加速比。"""
    output = {}
    keys = ("serial", "model", "system", "size", "density", "api", "abi", "heapLimit", "fixture", "refreshHz")
    for case in sorted(base["groups"].keys() | current["groups"].keys()):
        old, new = base["groups"].get(case), current["groups"].get(case)
        if not old or not new:
            output[case] = {"state": "added" if new else "missing"}
            continue
        env1, env2 = base["env"][old["suite"]], current["env"][new["suite"]]
        mismatch = [key for key in keys if env1.get(key) != env2.get(key)]
        if old["expected"] != new["expected"]:
            mismatch.append("expected")
        if mismatch or not (old["complete"] and new["complete"]):
            output[case] = {"state": "incompatible", "mismatch": mismatch}
            continue
        # 温度差异只阻止性能对比，确定性的结果断言仍需报告。
        for key, tolerance in (("thermal", 0), ("tempTenthsC", 30)):
            a, b = old["metrics"].get(key), new["metrics"].get(key)
            if a and b and abs(a["p50"] - b["p50"]) > tolerance:
                mismatch.append(key)
        hist = {r["error"] for r in old["failures"]}
        cand = {r["error"] for r in new["failures"]}
        item = dict(newFailures=sorted(cand-hist), historical=sorted(cand & hist), resolved=sorted(hist-cand),
                    baselinePassed=old["passed"], baselineTotal=old["total"],
                    candidatePassed=new["passed"], candidateTotal=new["total"])
        item["state"] = ("new_failure" if cand-hist else "historical_failure" if cand else
                         "resolved" if hist else "comparable")
        if mismatch:
            item["mismatch"] = mismatch
            if item["state"] == "comparable":
                item["state"] = "incompatible"
        elif not hist and not cand:
            for metric, stats in new["metrics"].items():
                if metric not in old["metrics"]:
                    continue
                baseline = old["metrics"][metric]
                deltas = {}
                for q in ("p50", "p95", "p99", "max"):
                    a, b = baseline[q], stats[q]
                    delta = {"absolute": b-a}
                    if a and metric.endswith("PerSec"):
                        delta["multiple"] = b/a
                    elif a and metric not in ("tempTenthsC", "thermal", "logs", "pins", "actions", "copies"):
                        delta["reduction"] = (a-b)/a
                    deltas[q] = delta
                item[metric] = deltas
        output[case] = item
    return output


def report(folder, compare):
    result = analyze(folder)
    if not result["env"] and not result["incomplete"]:
        raise ValueError("没有压测结果")
    write_json(folder / "summary.json", result)
    with (folder / "summary.csv").open("w", encoding="utf8", newline="") as out:
        writer = csv.writer(out, lineterminator="\n")
        writer.writerow(["case", "passed", "total", "complete", "metric", "samples", "p50", "p95", "p99", "max"])
        for case, group in sorted(result["groups"].items()):
            for metric, stats in (group["metrics"] or {"failed": {}}).items():
                writer.writerow([case, group["passed"], group["total"], group["complete"], metric] +
                                [stats.get(k) for k in ("count", "p50", "p95", "p99", "max")])
    if compare:
        write_json(folder / "diff.json", difference(analyze(compare), result))
    print(f"组数 {len(result['groups'])}，采样完整 {result['complete']}，"
          f"失败 {sum(len(g['failures']) for g in result['groups'].values())}，缺少 {result['missing']}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("suite", choices=[*SUITES, "report"])
    parser.add_argument("-s", "--serial")
    parser.add_argument("--out", type=Path, default=ROOT / "build" / "r0" / "samples")
    parser.add_argument("--compare", type=Path)
    parser.add_argument("--only", help="仅执行指定用例，例如 T01")
    parser.add_argument("--rounds", type=int, default=10)
    parser.add_argument("--seconds", type=int, default=28800)
    options = parser.parse_args()
    if options.suite == "report":
        report(options.out, options.compare)
    elif not options.serial or options.rounds < 1 or not 1 <= options.seconds <= 28800:
        parser.error("请指定真机 -s、正数 --rounds 以及 1～28800 秒")
    elif options.only and (options.only not in SHORT_CASES or options.suite == "soak" or
                           (options.only in ("T09", "T10", "T14")) != (options.suite == "blueprint")):
        parser.error("--only 仅用于对应短测套件的 T 编号")
    else:
        run(options)


if __name__ == "__main__":
    main()
