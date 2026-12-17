"""R15 A～E。同设备正反两轮，保留全部预热、失败和安装包哈希。"""
import argparse
import collections
import hashlib
import json
import subprocess
import time
from pathlib import Path

import r0
import r15

ORDER = ("ABCDE", "EDCBA")
SUITES = ("runtime", "blueprint")


def packages(root):
    """A、B 必须来自历史应用，C、D、E 在同一个候选构建内切换。"""
    paths = {key: [root / key / name for name in ("app.apk", "test.apk")]
             for key in ("A", "B", "candidate")}
    digest = {key: [hashlib.sha256(p.read_bytes()).hexdigest() for p in pair] for key, pair in paths.items()}
    if len({pair[0] for pair in digest.values()}) != 3:
        raise ValueError("原始 Java、优化 Java 和候选包必须为三个独立应用构建")
    return paths, digest


def run(args):
    if args.serial.startswith("emulator-"):
        raise ValueError("请指定真机")
    adb = ["adb", "-s", args.serial]
    if subprocess.check_output(adb + ["shell", "getprop", "ro.kernel.qemu"]).strip() == b"1":
        raise ValueError("拒绝模拟器")
    paths, digest = packages(args.builds)
    meta = dict(order=list(ORDER), serial=args.serial, apk=digest, rounds=args.rounds)
    out = args.out
    out.mkdir(parents=True, exist_ok=True)
    manifest = out / "manifest.json"
    if manifest.exists() and json.loads(manifest.read_text("utf8")) != meta:
        raise ValueError("续测时设备、顺序或构建不一致")
    r0.write_json(manifest, meta)
    for i, order in enumerate(ORDER):
        for group in order:
            folder = out / str(i) / group
            key = group if group in ("A", "B") else "candidate"
            installed = False
            for suite in SUITES:
                if r0.read_suite(folder, suite):
                    print(i, group, suite, "已校验原始记录", flush=True)
                    continue
                if not installed:
                    for apk, sha in zip(paths[key], digest[key]):
                        if hashlib.sha256(apk.read_bytes()).hexdigest() != sha:
                            raise ValueError("构建被替换 " + str(apk))
                        subprocess.run(adb + ["install", "-r", str(apk)], check=True)
                    installed = True
                time.sleep(3)
                print(i, group, suite, flush=True)
                r0.run(argparse.Namespace(serial=args.serial, suite=suite, out=folder, rounds=args.rounds,
                                         only="", seconds=0, group=group if key == "candidate" else None))


def verify(group, suite, env, rows):
    """核对期望开关与实际执行，Java 直接业务不会被算成 Rust 样本。"""
    if group in "AB":
        if env.get("group"):
            raise ValueError("历史包不应支持候选开关")
        return
    for r in [env, *rows]:
        if (r.get("group") != group or r.get("canvas") != (group != "D")
                or r.get("rustEnabled") != (group != "C")):
            raise ValueError("应用开关与分组不一致 " + group)
    if suite == "runtime":
        for r in rows:
            if r.get("error"):
                continue
            if r.get("engine") not in {"java", "java-direct", "rust", "mixed"} or r["nativeErrors"]:
                raise ValueError("实际执行路径或错误数异常")
            if group == "C" and (r["nativeRuns"] or r["jniCalls"]):
                raise ValueError("关闭原生引擎后仍有原生任务")
            if group in "DE" and r["case"] in {"T01", "T13"} and not r["nativeRuns"]:
                raise ValueError("目标链意外回退 " + str(r["n"]))


def report(root):
    """每轮输出独立对照，原始失败由基线差异表保留。"""
    manifest = json.loads((root / "manifest.json").read_text("utf8"))
    if manifest["order"] != list(ORDER):
        raise ValueError("顺序异常")
    frozen = None
    for i, order in enumerate(ORDER):
        sets = {}
        for group in order:
            folder = root / str(i) / group
            result = r0.analyze(folder)
            if result["incomplete"] or result["missing"] != ["T12/28800"]:
                raise ValueError("短测缺组 " + str(folder))
            if not all(r["complete"] for r in result["groups"].values()):
                raise ValueError("短测样本量不足 " + str(folder))
            for suite in SUITES:
                env, rows = r0.read_suite(folder, suite)
                pins = {k: env[k] for k in r15.PINS}
                if frozen is None:
                    frozen = pins
                if pins != frozen or env["serial"] != manifest["serial"]:
                    raise ValueError("设备或显示参数变化 " + str(folder))
                verify(group, suite, env, rows)
                if suite == "runtime":
                    paths = collections.defaultdict(collections.Counter)
                    for r in rows:
                        if r["round"] >= 0:
                            key = f'{r["case"]}/{r["n"]}'
                            paths[key]["failed" if r.get("error") else r.get("engine", "java")] += 1
                    result["paths"] = dict(paths)
            r15.table(folder, folder)
            r0.write_json(folder / "matrix.json", result)
            sets[group] = result
        compare = {a + "-" + b: r0.difference(sets[a], sets[b])
                   for a, b in ("AB", "BC", "BD", "CE", "AE")}
        r0.write_json(root / str(i) / "comparison.json", compare)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("-s", "--serial")
    parser.add_argument("--builds", type=Path)
    parser.add_argument("--rounds", type=int, default=10)
    options = parser.parse_args()
    if options.serial:
        if not options.builds or options.rounds < 10:
            parser.error("请指定构建根目录，短测至少 10 轮")
        run(options)
    report(options.out)
