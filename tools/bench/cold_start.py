"""同一真机上交错冷启动 R0/R2 与各阶段的隔离 Release 包。"""
import argparse
import hashlib
import json
import re
import subprocess
import time
import zipfile
from pathlib import Path

import r0


def package(path):
    """核对 arm64 产物，记录可复查的体积、依赖和构建标识。"""
    with zipfile.ZipFile(path) as apk:
        libs = {f.filename.split("/")[-1]: f.file_size for f in apk.infolist()
                if f.filename.startswith("lib/arm64-v8a/") and f.filename.endswith(".so")}
    if "libnative.so" not in libs:
        raise ValueError("C++ 识图库缺失")
    return dict(sha256=hashlib.sha256(path.read_bytes()).hexdigest(), libs=libs, size=path.stat().st_size)


def cold(text):
    """拒绝热启动、超时和启动失败轮。"""
    fields = dict(re.findall(r"^([a-zA-Z]+):\s*(.*)$", text, re.MULTILINE))
    if (fields.get("Status") != "ok" or fields.get("LaunchState") != "COLD" or
            not fields.get("Activity", "").startswith(r0.PKG + "/") or int(fields["TotalTime"]) <= 0):
        raise ValueError("冷启动失败 " + str(fields))
    return {k: int(fields[k]) for k in ("TotalTime", "WaitTime")}


def collect(serial, paths, folder, repeats):
    """各组均做一次预热，按正反序轮换分批安装，逐轮强停后重新启动。"""
    def adb(*args):
        return subprocess.check_output(["adb", "-s", serial, *args], encoding="utf8", timeout=150).strip()

    if (repeats < 2 or repeats % 2 or serial.startswith("emulator-")
            or adb("shell", "getprop", "ro.kernel.qemu") == "1"):
        raise ValueError("使用真机，正式轮数为正偶数")
    builds = {k: package(p) for k, p in paths.items()}
    if len(builds) < 2:
        raise ValueError("至少两份构建")
    folder.mkdir(parents=True, exist_ok=False)
    r0.write_json(folder / "env.json", dict(serial=serial, model=adb("shell", "getprop", "ro.product.model"),
                                            repeats=repeats, builds=builds))
    partial = folder / "cold.partial"
    with partial.open("x", encoding="utf8") as fp:
        for batch, group in enumerate((list(paths), list(reversed(paths)))):
            for label in group:
                if builds[label] != package(paths[label]):
                    raise RuntimeError("构建文件变化 " + label)
                if "Success" not in adb("install", "-r", str(paths[label])):
                    raise RuntimeError("安装失败 " + label)
                for i in range(-1, repeats // 2):
                    for attempt in range(3):
                        adb("shell", "am", "force-stop", r0.PKG)
                        time.sleep(1)
                        if adb("shell", "pidof " + r0.PKG + " || true"):
                            raise RuntimeError("强停后仍存在应用进程")
                        out = adb("shell", "am", "start", "-W", "-n",
                                  r0.PKG + "/top.bogey.touch_tool.ui.MainActivity")
                        if "LaunchState: WARM" not in out or attempt == 2:
                            result = cold(out)
                            break
                        print("忽略系统预热", batch, label, i, flush=True)
                        with (folder / "excluded.txt").open("a", encoding="utf8") as log:
                            print(batch, label, i, out, file=log)
                        time.sleep(3)
                    time.sleep(1.5)
                    battery = adb("shell", "dumpsys", "battery")
                    temp = re.search(r"temperature:\s*(\d+)", battery)
                    print(json.dumps(dict(group=label, batch=batch, index=i,
                                          temperature=int(temp[1]) if temp else None, **result)),
                          file=fp, flush=True)
                    print(batch, label, i, result["TotalTime"], flush=True)
    partial.rename(folder / "cold.jsonl")
    analyze(folder)


def analyze(folder):
    """以正式样本的实际进程冷启动时间为准，保留系统等待时间。"""
    env = json.loads((folder / "env.json").read_text(encoding="utf8"))
    rows = [json.loads(line) for line in (folder / "cold.jsonl").read_text(encoding="utf8").splitlines()]
    expected = [(name, batch, i) for batch, order in enumerate((list(env["builds"]), list(reversed(env["builds"]))))
                for name in order for i in range(-1, env["repeats"] // 2)]
    if [(r["group"], r["batch"], r["index"]) for r in rows] != expected or any(r["TotalTime"] <= 0 for r in rows):
        raise ValueError("冷启动序列不完整")
    result = {}
    for name in env["builds"]:
        group = [r for r in rows if r["group"] == name and r["index"] >= 0]
        result[name] = {k: r0.quantiles(row[k] for row in group) for k in ("TotalTime", "WaitTime", "temperature")}
    r0.write_json(folder / "summary.json", result)
    print(result)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", "--serial")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--repeats", type=int, default=10)
    parser.add_argument("--apk", action="append", default=[], metavar="组名=APK")
    conf = parser.parse_args()
    if conf.apk:
        if not conf.serial:
            parser.error("请指定设备")
        candidates = {name: Path(path) for name, path in (item.split("=", 1) for item in conf.apk)}
        if len(candidates) != len(conf.apk):
            parser.error("组名重复")
        collect(conf.serial, candidates, conf.out, conf.repeats)
    else:
        analyze(conf.out)
