"""R15 受控入口。采集仅限隔离真机包，离线 report 核对业务次数、路径和清理。"""
import argparse
import gzip
import hashlib
import json
from pathlib import Path

import r0


NAME = "triggers"
ROUTES = ("mcp", "httpRun", "httpResponse", "timer", "notification1", "notification2", "broadcast", "battery")


def report(folder):
    env = json.loads((folder / "triggers-env.json").read_text("utf8"))
    if (env.get("fixture") != "R15-triggers" or not env.get("serial") or env["serial"].startswith("emulator-")
            or env.get("flags", [])[:6] != ["-e", "suite", NAME, "-e", "class",
                                             "top.bogey.touch_tool.service.TriggerDeviceTest"]):
        raise ValueError("测试入口或真机标识错误")
    plain, compressed = folder / "triggers.jsonl", folder / "triggers.jsonl.gz"
    if plain.exists() == compressed.exists():
        raise ValueError("请保留唯一的原始样本")
    data = gzip.decompress(compressed.read_bytes()) if compressed.exists() else plain.read_bytes()
    if hashlib.sha256(data).hexdigest() != env["sha256"]:
        raise ValueError("采集摘要损坏")
    device, *rows, finish = map(json.loads, data.splitlines())
    if device["kind"] != "env" or device["model"] != env["model"] or [r["route"] for r in rows] != list(ROUTES):
        raise ValueError("入口缺失、重复或设备不一致")
    for i, row in enumerate(rows):
        expected = "RUST_VM" if i < 2 else "JAVA_FALLBACK"
        if row["kind"] != "trigger" or row["steps"] != 1 or row["path"] != expected:
            raise ValueError("路径或步数异常 " + row["route"])
    tasks = [row["task"] for row in rows]
    if not all(tasks) or len(set(tasks)) != 6 or tasks[0] != tasks[1] or tasks[4] != tasks[5]:
        raise ValueError("测试任务绑定不符")
    if finish != dict(kind="triggerFinish", routes=8, native=2, fallback=6, alarmReschedules=1,
                      fixturesRemoved=6, handles=0):
        raise ValueError("未完成清理或入口计数不一致")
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
        r0.SUITES[NAME] = "service.TriggerDeviceTest"
        args.rounds, args.seconds, args.only, args.suite = 1, 0, None, NAME
        r0.run(args)
        path = args.out / "triggers-env.json"
        meta = json.loads(path.read_text("utf8"))
        meta["fixture"] = "R15-triggers"
        r0.write_json(path, meta)
    report(args.out)
