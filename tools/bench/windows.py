"""R15 受控无障碍与应用内悬浮窗。核对真实控件点击、执行路径与释放。"""
import argparse
import gzip
import hashlib
import json
from pathlib import Path

import r0


NAME = "windows"
PKG = "top.bogey.touch_tool.r0"


def report(folder):
    env = json.loads((folder / "windows-env.json").read_text("utf8"))
    if (env.get("fixture") != "R15-windows" or not env.get("serial") or env["serial"].startswith("emulator-")
            or env.get("flags", [])[:6] != ["-e", "suite", NAME, "-e", "class",
                                             "top.bogey.touch_tool.utils.float_window_manager.EngineWindowDeviceTest"]):
        raise ValueError("测试入口或真机标识错误")
    plain, compressed = folder / "windows.jsonl", folder / "windows.jsonl.gz"
    if plain.exists() == compressed.exists():
        raise ValueError("请保留唯一的原始样本")
    data = gzip.decompress(compressed.read_bytes()) if compressed.exists() else plain.read_bytes()
    if hashlib.sha256(data).hexdigest() != env["sha256"]:
        raise ValueError("采集摘要损坏")
    device, *rows, finish = map(json.loads, data.splitlines())
    if device["kind"] != "env" or device["model"] != env["model"] or len(rows) != 2:
        raise ValueError("缺少样本或设备不一致")
    for row, path, node in zip(rows, ("JAVA", "RUST_VM"), ("JAVA", "JAVA_FALLBACK")):
        measured = [row.pop(name) for name in ("paceNs", "nodeNs", "eventNs")]
        if not all(type(ns) is int for ns in measured) or not 0 <= measured[0] < measured[1] <= measured[2]:
            raise ValueError("节点事件时间范围异常")
        if row != dict(kind="panel", type=1000, event=1, package=PKG, movedPx=24, clicks=1,
                       path=path, steps=100, nodePath=node, nodeSteps=2, detached=True):
            raise ValueError("窗口、点击事件或执行路径异常 " + repr(row))
    if finish != dict(kind="release", handles=0):
        raise ValueError("未完成释放")
    print(env["serial"], env["revision"], finish)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("run", "report"))
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("-s", "--serial")
    args = parser.parse_args()
    if args.action == "run":
        if not args.serial:
            parser.error("请指定真机序列号")
        r0.SUITES[NAME] = "utils.float_window_manager.EngineWindowDeviceTest"
        args.rounds, args.seconds, args.only, args.suite = 1, 0, None, NAME
        r0.run(args)
        path = args.out / "windows-env.json"
        meta = json.loads(path.read_text("utf8"))
        meta["fixture"] = "R15-windows"
        r0.write_json(path, meta)
    report(args.out)
