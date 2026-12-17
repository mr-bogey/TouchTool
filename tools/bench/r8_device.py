"""R8 独立进程验证 Rust、C++ 双库和无 Rust 构建。"""
import argparse
import json
import subprocess
import time
from pathlib import Path

import cold_start
import r0

PREFIX = "top.bogey.touch_tool."
TEST = PREFIX + "runtime.nativecore.RustCoreDeviceTest"


def run(serial, builds, out, variants):
    """从固定目录安装同一变体的应用和测试包，向设备明确传递预期。"""
    def adb(*args):
        return subprocess.check_output(["adb", "-s", serial, *args], encoding="utf8",
                                       errors="replace", timeout=180).strip()

    if serial.startswith("emulator-") or adb("shell", "getprop", "ro.kernel.qemu") == "1":
        raise ValueError("需要使用在线真机")
    out.mkdir(parents=True, exist_ok=False)
    env = dict(serial=serial, model=adb("shell", "getprop", "ro.product.model"),
               abi=adb("shell", "getprop", "ro.product.cpu.abi"),
               sdk=adb("shell", "getprop", "ro.build.version.sdk"), packages={})
    for variant in variants:
        path = builds / variant
        app = path / "app.apk"
        test = path / "test.apk"
        expect = variant != "off"
        info = cold_start.package(app)
        if ("libtouch_core.so" in info["libs"]) != expect:
            raise ValueError("安装包与目标模式不一致 " + variant)
        env["packages"][variant] = info
        r0.write_json(out / "env.json", env)
        for apk in (app, test):
            if "Success" not in adb("install", "-r", str(apk)):
                raise RuntimeError("安装失败 " + str(apk))
        package = PREFIX + ("debug" if variant == "debug" else "r0")
        raw = out / (variant + ".partial")
        with raw.open("x", encoding="utf8") as fp:
            for index in range(10 if variant == "release" else 1):
                # 等待前一轮的进程和内容提供者退出，避免短时间连续拉起被系统限流。
                time.sleep(3)
                data = adb("shell", "am", "instrument", "-w", "-r", "-e", "expectRust", str(expect).lower(),
                           "-e", "class", TEST, package + ".test/androidx.test.runner.AndroidJUnitRunner")
                lines = [line.split("=", 1)[1] for line in data.splitlines()
                         if line.startswith("INSTRUMENTATION_STATUS: r0=")]
                if len(lines) != 1 or "OK (1 test)" not in data:
                    (out / (variant + "-error.log")).write_text(data, encoding="utf8")
                    raise RuntimeError("未完成 JNI 验证 " + variant)
                row = json.loads(lines[0])
                print(lines[0], file=fp, flush=True)
                print(variant, index, row.get("pingNs"), row.get("live"), flush=True)
        raw.rename(out / (variant + ".jsonl"))
    analyze(out)


def analyze(folder):
    """分离进程初始化、JNI 简单往返、批量编码解码和存活句柄数。"""
    env = json.loads((folder / "env.json").read_text(encoding="utf8"))
    summary = {}
    for name, info in env["packages"].items():
        enabled = name != "off"
        samples = [json.loads(line) for line in (folder / (name + ".jsonl")).read_text(encoding="utf8").splitlines()]
        if len(samples) != (10 if name == "release" else 1):
            raise ValueError("样本数不符 " + name)
        package = PREFIX + ("debug" if name == "debug" else "r0")
        for sample in samples:
            if (sample["kind"] != "r8" or sample["pkg"] != package or sample["enabled"] != enabled
                    or sample["apkBytes"] != info["size"] or sample["initNs"] <= 0):
                raise ValueError("安装或模式不符 " + name)
            if enabled and (sample["calls"] != 1000000 or sample["cycles"] != 10000
                            or sample["live"] or min(sample[k] for k in ("encodeNs", "decodeJniNs", "pingNs")) <= 0):
                raise ValueError("句柄或传输验证失败 " + name)
        summary[name] = {k: r0.quantiles(s[k] for s in samples) for k in samples[0]
                         if k.endswith("Ns") or k.startswith("native")}
        summary[name]["initNativeDeltaBytes"] = [s["nativeAfter"] - s["nativeBefore"] for s in samples]
    r0.write_json(folder / "summary.json", summary)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", "--serial")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--builds", type=Path)
    parser.add_argument("--variants", nargs="+", default=["off", "release", "debug"],
                        choices=["off", "release", "debug"])
    args = parser.parse_args()
    if args.builds:
        if not args.serial:
            parser.error("需指定设备")
        run(args.serial, args.builds, args.out, args.variants)
    else:
        analyze(args.out)
