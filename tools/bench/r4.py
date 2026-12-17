#!/usr/bin/env python3
"""R4 在同一 Android 环境下对照计算结果与真实排版。"""
import argparse
import csv
from pathlib import Path

import r0


def report(folder):
    """按注册表核对每一类的路由与逐项偏差，遗漏类型、重复样本与超限均失败。"""
    env, rows = r0.read_suite(folder, "geometry")
    registry = [r for r in rows if r["case"] == "registry"]
    measured = [r for r in rows if r["case"] != "registry"]
    routes = {r["type"]: r["route"] for r in registry}
    cases = {r["case"]: r for r in measured}
    if (not registry or len(registry) != len(routes) or len(cases) != len(measured)
            or not set(routes.values()) <= {"geometry", "internal", "view"}):
        raise ValueError("注册表或测量数据不完整")
    expected = {t for t, route in routes.items() if route == "geometry"}
    expected.update(f"{font}/{land}/{mode}" for font in ("0.85", "1.0", "1.3")
                    for land in ("true", "false") for mode in ("NONE", "HALF", "FULL", "filter"))
    if expected != cases.keys():
        raise ValueError("缺少或重复测量 " + str(expected ^ cases.keys()))
    metrics = ["sizeDp", "endpointDp", "labelDp", "buttonDp", "hitDp"]
    for key, row in cases.items():
        if row["width"] <= 0 or row["height"] <= 0 or not all(0 <= row[m] <= 1 for m in metrics):
            raise ValueError("排版偏差超限 " + key)
    for name, data in (("registry", registry), ("diff", measured)):
        with (folder / (name + ".csv")).open("w", encoding="utf8", newline="") as out:
            writer = csv.DictWriter(out, list(data[0]), lineterminator="\n")
            writer.writeheader()
            writer.writerows(data)
    result = dict(env=env, registered=len(registry), cases=len(measured),
                  pins=sum(r["pins"] for r in measured),
                  routes={k: list(routes.values()).count(k) for k in sorted(set(routes.values()))},
                  maxDp={m: max(r[m] for r in measured) for m in metrics})
    r0.write_json(folder / "summary.json", result)
    print(result)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("suite", choices=["geometry", "report"])
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("-s", "--serial")
    args = parser.parse_args()
    if args.suite == "report":
        report(args.out)
    else:
        if not args.serial:
            parser.error("真机采样需要 -s")
        r0.SUITES["geometry"] = "ui.blueprint.GeometryDeviceTest#registryAndConfigurations"
        args.rounds, args.seconds, args.only = 1, 0, None
        r0.run(args)
        report(args.out)
