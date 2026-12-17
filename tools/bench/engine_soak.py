"""R15 数值、变量、识图、并行与虚拟屏。安装隔离应用和测试包后，由真机调度方统一执行。"""
import argparse
import csv
import gzip
import hashlib
import json
import subprocess
import time
from pathlib import Path

import r0

DURATION = {"math": 1800, "variables": 1800, "vision": 7200, "parallel": 7200, "display": 7200}
COUNTERS = ("alloc", "gc", "gcMs", "blockingGcMs", "cpuMs", "jniCalls", "jniBytes", "jniNs",
            "rustAllocated", "rustFreed", "rustAllocs", "nativeRuns", "javaRuns", "errors",
            "planHits", "compiles", "steps", "ops", "fallbacks")
GAUGES = ("javaBytes", "nativeBytes", "rustLive", "rustPeak", "cacheBytes", "handles",
          "activeRuns", "threads", "pssKiB", "frequencyKHz", "thermal", "tempTenthsC",
          "currentUA", "chargeUAh", "plugged", "voltageMv")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def collect(options, phase, smoke):
    """按独立进程记录完整测试，任何中断都只能从该项开头重跑。"""
    serial = options.serial
    require(serial and not serial.startswith("emulator-"), "请用 -s 指定真机序列号")
    adb = ["adb", "-s", serial]

    def shell(*args):
        return subprocess.check_output(adb + ["shell", *args], encoding="utf8", timeout=45).strip()

    require(shell("getprop", "ro.kernel.qemu") != "1", "必须使用真机")
    require(r0.RUNNER in shell("pm", "list", "instrumentation"), "未安装隔离压测包")
    hashes = {}
    for package in (r0.PKG, r0.PKG + ".test"):
        path = shell("pm", "path", package).splitlines()[0].removeprefix("package:")
        require(path.startswith("/data/app/") and path.endswith("/base.apk"), "请使用独立安装的压测 APK")
        digest = shell("sha256sum", path).split()[0].lower()
        require(len(digest) == 64 and all(ch in "0123456789abcdef" for ch in digest), "APK 摘要读取失败")
        hashes[package] = digest

    options.out.mkdir(parents=True, exist_ok=True)
    name = ("smoke-" if smoke else "") + phase
    meta = options.out / (name + "-env.json")
    log = options.out / (name + ".log")
    raw = options.out / (name + ".partial")
    dest = options.out / (name + ".jsonl.gz")
    require(not any(p.exists() for p in (meta, log, raw, dest)), "同名采集已存在，请更换 --out")
    duration, period = (10, 5) if smoke else (DURATION[phase], 60)
    test = "EngineCoexistDeviceTest" if phase in ("parallel", "display") else "EngineSoakDeviceTest"
    flags = ["-e", "suite", "enginesoak", "-e", "class", "top.bogey.touch_tool.runtime.engine." + test + "#runLong",
             "-e", "phase", phase, "-e", "seconds", str(duration), "-e", "period", str(period)]
    env = dict(serial=serial, phase=phase, smoke=smoke, duration=duration, period=period, apk=hashes,
               flags=flags, started=time.strftime("%Y-%m-%dT%H:%M:%S%z"))
    r0.write_json(meta, env)
    ok = False
    print(name, "启动", duration, flush=True)
    with subprocess.Popen(adb + ["shell", "am", "instrument", "-w", "-r"] + flags + [r0.RUNNER],
                          stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          encoding="utf8", errors="replace") as process, \
            raw.open("x", encoding="utf8", newline="\n") as fp, log.open("x", encoding="utf8") as diag:
        for line in process.stdout:
            if line.startswith("INSTRUMENTATION_STATUS: r0="):
                row = json.loads(line.split("=", 1)[1])
                print(json.dumps(row, ensure_ascii=False, separators=(",", ":")), file=fp, flush=True)
                print(name, row["kind"], row.get("targetSec", ""), row.get("work", ""), flush=True)
            else:
                print(line.rstrip(), file=diag, flush=True)
                if line.strip() == "OK (1 test)":
                    ok = True
        require(process.wait() == 0 and ok and raw.stat().st_size, "测试中断或跳过，查看 " + str(log))
    blob = gzip.compress(raw.read_bytes(), mtime=0)
    dest.write_bytes(blob)
    env.update(finished=time.strftime("%Y-%m-%dT%H:%M:%S%z"), sha256=hashlib.sha256(blob).hexdigest())
    r0.write_json(meta, env)
    return name


def validate(folder, name):
    """校验整段时长、原始摘要、资源释放与实际执行路径，逐周期按实际时间计算吞吐。"""
    meta = json.loads((folder / (name + "-env.json")).read_text("utf8"))
    phase, period, duration = meta["phase"], meta["period"], meta["duration"]
    require(("smoke-" if meta["smoke"] else "") + phase == name, "长测与冒烟混合")
    require(bool(meta["serial"]) and not meta["serial"].startswith("emulator-"), "无真机记录")
    require(set(meta["apk"]) == {r0.PKG, r0.PKG + ".test"}
            and all(len(d) == 64 and all(ch in "0123456789abcdef" for ch in d)
                    for d in meta["apk"].values()), "缺少安装包摘要")
    expected = (10, 5) if meta["smoke"] else (DURATION[phase], 60)
    require((duration, period) == expected, "测试时长错误")
    blob = (folder / (name + ".jsonl.gz")).read_bytes()
    require(meta["sha256"] == hashlib.sha256(blob).hexdigest(), "原始记录摘要损坏")
    device, *rows, finish = map(json.loads, gzip.decompress(blob).splitlines())
    require(device["kind"] == "env" and len(rows) == 1 + duration // period, "资源时间序列不完整")
    require(finish["kind"] == "finish" and finish["phase"] == phase, "没有正常结束")
    released = finish["resources"]
    require(not (released["activeRuns"] or released["handles"] or released["cacheBytes"]), "结束后仍有在途实例、句柄或计划")
    intervals = []
    cycles = 0
    for i, sample in enumerate(rows):
        stamp = i * period
        error = f"{phase} 第 {stamp} 秒"
        require(sample["kind"] == "soak" and sample["phase"] == phase and sample["targetSec"] == stamp,
                error + " 缺少采样")
        require(sample["elapsedMs"] >= stamp * 1000, error + " 过早结束")
        now = sample["resources"]
        require(now["rustLive"] >= 0 and now["rustPeak"] >= now["rustLive"], error + " Rust 计量不可用")
        if not i:
            require(sample["work"] == sample["cycles"] == sample["elapsedMs"] == 0, "缺少启动基线")
            continue
        prev = rows[i - 1]
        before = prev["resources"]
        seconds = (sample["elapsedMs"] - prev["elapsedMs"]) / 1000
        work = sample["work"]
        cycles += work
        require(seconds > 0 and work > 0 and cycles == sample["cycles"], error + " 工作量或采样间隔异常")
        item = dict(case=name, sec=stamp, elapsedMs=sample["elapsedMs"], work=work, cycles=cycles,
                    rate=work / seconds)
        for key in GAUGES:
            item[key] = now.get(key, -1)
        for key in COUNTERS:
            item[key] = -1 if min(now[key], before[key]) < 0 else now[key] - before[key]
        for key in ("frames", "branches", "visionNs", "activeNs"):
            item[key] = sample.get(key, 0) - prev.get(key, 0)
        item["cpuPct"] = item["cpuMs"] / (10 * seconds)
        item["jniPct"] = item["jniNs"] / (1e7 * seconds)
        item["stepRate"] = item["steps"] / seconds
        item["frameRate"] = item["frames"] / seconds
        item["variableOps"] = 3 * work * sample.get("n", 0) if phase == "variables" else 0
        item["addTerms"] = work * sample.get("n", 0) * sample.get("terms", 0)
        require(item["jniCalls"] > 0 and item["jniNs"] > 0 and item["nativeRuns"] > 0,
                error + " 未实际执行 Rust")
        require(item["errors"] == item["javaRuns"] == item["fallbacks"] == item["activeRuns"] == 0,
                error + " 出错、回退或遗留实例")
        require(all(item[k] >= 0 for k in ("rustAllocs", "rustAllocated", "rustFreed", "ops", "jniBytes")),
                error + " 诊断计数倒退")
        if phase in ("math", "variables", "vision"):
            require(sample["n"] == 1024 and sample["terms"] == (0 if phase == "variables" else 16),
                    error + " 循环规模或运算项数不一致")
            require(item["nativeRuns"] == work and item["steps"] == work * (2 * sample["n"] + 1),
                    error + " 业务步数不一致")
            require(item["handles"] == rows[0]["resources"]["handles"], error + " 资源未归还")
            if phase == "vision":
                require(item["frames"] > 0 and item["visionNs"] > 0 and sample["bitmapBytes"] > 0,
                        error + " 未核验识图帧")
        else:
            require(cycles >= stamp * .98 and item["activeNs"] > 0, error + " 未达到定时吞吐")
            if phase == "parallel":
                expected = sum(2 << (j % 3) for j in range(cycles - work, cycles))
                require(item["branches"] == expected and item["nativeRuns"] == item["steps"] == work + expected,
                        error + " 2/4/8 分支执行或步数不匹配")
            else:
                require(item["frames"] == item["nativeRuns"] == work and item["steps"] == 1000 * work
                        and sample["frameVersion"] > prev["frameVersion"]
                        and sample["displayId"] == prev["displayId"] > 0 and sample["channel"] == "androidPrivate",
                        error + " 虚拟屏归属、帧数或步数不匹配")
        intervals.append(item)

    require(all(released[k] == rows[-1]["resources"][k] for k in
                ("nativeRuns", "javaRuns", "fallbacks", "errors", "steps")), "释放过程出现额外执行或错误")

    def describe(part):
        return {key: r0.quantiles(item[key] for item in part) for key in
                ("rate", "stepRate", "frameRate", "cpuPct", "jniPct", "jniCalls", "jniBytes",
                 "gc", "gcMs", "alloc", "nativeBytes", "javaBytes", "rustLive", "rustPeak",
                 "threads", "frequencyKHz", "thermal", "tempTenthsC", "pssKiB", "handles")}

    k = min(5, max(1, len(intervals) // 2))
    first, last = describe(intervals[:k]), describe(intervals[-k:])
    totals = {key: sum(row[key] for row in intervals) for key in
              ("work", "steps", "frames", "branches", "addTerms", "variableOps", "visionNs", "activeNs", "jniCalls",
               "jniNs", "jniBytes", "nativeRuns", "planHits", "compiles", "rustAllocated", "rustFreed")}
    summary = dict(device=device, smoke=meta["smoke"], seconds=duration, elapsedMs=rows[-1]["elapsedMs"],
                   totals=totals, windows=k, first=first, last=last, whole=describe(intervals),
                   throughputChangePct=100 * (last["rate"]["p50"] / first["rate"]["p50"] - 1),
                   before=rows[0]["resources"], released=released)
    return summary, intervals, (meta["serial"], meta["apk"])


def report(folder, require_all=False):
    """保留原始压缩记录，CSV 的累计项转为区间增量。负读数在分位中排除。"""
    summaries, table, builds = {}, [], []
    for phase in DURATION:
        for name in (phase, "smoke-" + phase):
            if not (folder / (name + ".jsonl.gz")).exists():
                continue
            summary, rows, env = validate(folder, name)
            summaries[name] = summary
            table.extend(rows)
            if env not in builds:
                builds.append(env)
            print(name, summary["elapsedMs"], summary["totals"]["work"], "完成")
    require(table, "未发现完整记录")
    require(len(builds) == 1, "不同真机或构建请分目录归档")
    if require_all:
        require(set(summaries) == set(DURATION), "完整验收必须包含五套正式长测，且不得混入冒烟")
    with (folder / "soak.csv").open("w", newline="", encoding="utf8") as fp:
        writer = csv.DictWriter(fp, list(table[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(table)
    r0.write_json(folder / "soak.json", summaries)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("suite", choices=["smoke", "all", "report", *DURATION])
    parser.add_argument("-s", "--serial")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--phases", nargs="+", choices=list(DURATION))
    parser.add_argument("--require-all", action="store_true", help="汇总时要求五套正式长测齐备")
    args = parser.parse_args()
    if args.suite == "report":
        report(args.out, args.require_all)
    else:
        if args.require_all:
            parser.error("--require-all 仅适用于 report")
        stages = [args.suite] if args.suite in DURATION else args.phases or list(DURATION)
        for stage in stages:
            collect(args, stage, args.suite == "smoke")
            report(args.out)
            time.sleep(3)
