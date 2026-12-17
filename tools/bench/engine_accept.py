"""R15 真机专项。运行已安装的隔离测试包，分开保留导入、系统等待和前后台事件。"""
import argparse
import gzip
import hashlib
import json
import time
from pathlib import Path

import r0

CASES = {"persistence": 1, "waits": 4, "switches": 100}
CLASS = "runtime.engine.EngineAcceptanceDeviceTest"


def require(ok, msg):
    if not ok:
        raise ValueError(msg)


def read(folder, case):
    """校验执行入口、采样摘要、真实路由与退出清理。"""
    meta = json.loads((folder / (case + "-env.json")).read_text("utf8"))
    raw = folder / (case + ".jsonl")
    archive = folder / (case + ".jsonl.gz")
    require(raw.exists() != archive.exists(), "须保留唯一原始样本 " + case)
    blob = raw.read_bytes() if raw.exists() else gzip.decompress(archive.read_bytes())
    require(hashlib.sha256(blob).hexdigest() == meta["sha256"], "采样摘要错误")
    env, *rows, finish = map(json.loads, blob.splitlines())
    require(env["kind"] == "env" and env["model"] == meta["model"] and meta["serial"]
            and not meta["serial"].startswith("emulator-"), "设备不匹配")
    require(finish == {"kind": "release", "handles": 0}, "资源未释放")
    count = min(CASES[case], 2) if meta["smoke"] else CASES[case]
    require(meta["fixture"] == "R15-engine" and meta["flags"][:9] == [
        "-e", "suite", case, "-e", "class", "top.bogey.touch_tool." + CLASS + "#" + case,
        "-e", "rounds", str(count)], "测试入口或工作量错误")
    if case == "switches":
        stats = switches(rows, count)
    elif case == "waits":
        stats = waits(rows, count)
    else:
        stats = persistence(rows)
    return stats, (meta["serial"], meta["revision"], meta["smoke"], env)


def persistence(rows):
    require(len(rows) == 3, "缺少导入或运行编辑结果")
    archive, *edits = rows
    require(archive["kind"] == "archive" and archive["roots"] == archive["copies"] == 2
            and archive["encryptedBytes"] > archive["plainBytes"] > 0, "文件导入或引用改写不完整")
    for row, path in zip(edits, ["JAVA", "RUST_VM"]):
        require(row["kind"] == "edit" and row["steps"] == 3 and row["path"] == path
                and row["oldMs"] == 4 and row["newMs"] == 11, "新旧快照串扰")
    return dict(archive=archive, edits=edits)


def switches(rows, count):
    require(len(rows) == count, "前后台次数不完整")
    for i, row in enumerate(rows, 1):
        require(row["kind"] == "switch" and row["cycle"] == i and row["steps"] == 1000
                and row["path"] == "RUST_VM" and 0 <= row["handles"] <= 1
                and min(row["backgroundMs"], row["foregroundMs"]) >= 0, "前后台结果错误 " + str(i))
    return dict(rounds=len(rows), sameActivity=sum(row["sameActivity"] for row in rows),
                foregroundMs=r0.quantiles(row["foregroundMs"] for row in rows),
                backgroundMs=r0.quantiles(row["backgroundMs"] for row in rows),
                resources={key: r0.quantiles(row["resources"][key] for row in rows)
                           for key in ("pssKiB", "nativeBytes", "javaBytes", "threads", "thermal")})


def waits(rows, count):
    require(rows and rows[0].get("kind") == "wait" and isinstance(rows[0].get("network"), bool), "等待次序不符")
    network = rows[0]["network"]
    ordered = []
    for i in range(count):
        for side in range(2):
            rust = (i + side) % 2
            ordered.append(("wait", i, "RUST_VM" if rust else "JAVA"))
            if network:
                ordered.append(("network", i, "JAVA_FALLBACK" if rust else "JAVA"))
    require([(row["kind"], row["round"], row["path"]) for row in rows] == ordered, "缺少系统等待或次序不符")
    groups = {}
    for row in rows:
        wall = row["wallNs"]
        if row["kind"] == "wait":
            require(row["steps"] == 3 and row["network"] == network
                    and min(row[k] for k in ("sleepNs", "copyStepNs", "pixelCopyNs")) > 0,
                    "等待、文件或图像采样不完整")
            row["remainderNs"] = wall - row["sleepNs"] - row["copyStepNs"]
        else:
            require(row["steps"] == 1 and 0 < row["awaitNs"] <= wall and 0 < row["peerNs"] <= wall,
                    "回环请求未完成")
            row["remainderNs"] = wall - row["awaitNs"]
        require(row["remainderNs"] >= 0, "时间区间重叠")
        groups.setdefault(row["kind"] + "-" + row["path"], []).append(row)
    return dict(network=network, rounds=count, groups={
        group: {k: r0.quantiles(row[k] for row in items) for k in items[0] if k.endswith("Ns")}
        for group, items in groups.items()})


def report(folder, require_all=False):
    data, sources = {}, []
    for case in CASES:
        if not any((folder / (case + suffix)).exists() for suffix in (".jsonl", ".jsonl.gz")):
            continue
        result, source = read(folder, case)
        data[case] = result
        sources.append(source)
    require(data and all(item == sources[0] for item in sources), "无记录或混用不同环境")
    serial, revision, smoke, env = sources[0]
    if require_all:
        require(set(data) == set(CASES) and not smoke, "三项正式结果须完整且不能混入冒烟")
    r0.write_json(folder / "acceptance.json", dict(serial=serial, revision=revision, smoke=smoke, env=env, cases=data))
    print(serial, revision, "冒烟" if smoke else "正式", list(data), flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["run", "report"])
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("-s", "--serial")
    parser.add_argument("--phases", nargs="+", choices=list(CASES))
    parser.add_argument("--smoke", action="store_true")
    parser.add_argument("--require-all", action="store_true")
    args = parser.parse_args()
    if args.action == "run":
        if not args.serial:
            parser.error("请指定真机序列号")
        for case in args.phases or CASES:
            r0.SUITES[case] = CLASS + "#" + case
            args.rounds = min(CASES[case], 2) if args.smoke else CASES[case]
            args.seconds, args.only, args.suite = 0, None, case
            r0.run(args)
            path = args.out / (case + "-env.json")
            meta = json.loads(path.read_text("utf8"))
            meta.update(fixture="R15-engine", smoke=args.smoke)
            r0.write_json(path, meta)
            report(args.out)
            time.sleep(3)
    report(args.out, args.require_all)
