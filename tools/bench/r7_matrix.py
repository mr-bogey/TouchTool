#!/usr/bin/env python3
"""从实际注册项生成蓝图浏览与编辑支持矩阵。"""

import argparse
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / "app/src/main/java/top/bogey/touch_tool"
TARGET = ROOT / "docs/reports/performance/R7/支持矩阵.md"


def source(path):
    return (JAVA / path).read_text(encoding="utf-8")


def matrix():
    actions = re.findall(r"new ActionInfo\(ActionType\.(\w+),\s*(\w+)\.class,.*?,\s*(\w+)\.class\)",
                         source("bean/action/ActionInfo.java"))
    pins = [list(map(str.strip, args.split(","))) for args in
            re.findall(r"new PinInfo\((.*?)\);", source("bean/pin/PinInfo.java"))]
    renderer = source("ui/blueprint/BlueprintRenderer.java")
    scope = re.search(r"return switch \(action.getType\(\)\) \{\s*case (.*?) -> true;", renderer, re.S)
    if not scope:
        raise ValueError("无法读取自绘类型")
    layers = set(map(str.strip, scope[1].split(",")))
    if not layers.issubset({a[0] for a in actions}) or len(set(a[0] for a in actions)) != len(actions):
        raise ValueError("自绘清单含未注册项或动作类型重复")
    if not all(len(pin) == 10 for pin in pins):
        raise ValueError("针脚注册格式变化")
    dynamic = sum(card == "DynamicPinsActionCard" for _, _, card in actions)
    rows = [
        "# 蓝图卡片与针脚支持矩阵", "",
        f"注册表含 {len(actions)} 种动作、{len(pins)} 种针脚组合。普通卡片中 {len(layers)} 种进入自绘候选，"
        f"其余 {len(actions) - len(layers)} 种保留原生卡片，其中 {dynamic} 种共用动态针脚列表。", "",
        "表中自绘指大任务在编辑倍率下的浏览路径。需要原生编辑、存在检查提示、命中类型回退、"
        "内容不适合复用、低版本系统或从右向左排版时，使用同一行的原生控件。"
        "动态卡片在进入加载窗口时按需挂载列表，退出窗口时移除，选中项随选择保留。", "",
        "## 卡片", "",
        "| 类型 | 动作类 | 浏览 | 编辑 |", "|---|---|---|---|",
    ]
    for kind, model, card in actions:
        route = "自绘候选" if kind in layers else "原生"
        if kind in {"GET_VARIABLE", "SET_VARIABLE", "GET_OR_SET_VARIABLE"}:
            route = "变量作用域绑定后原生"
        rows.append(f"| {kind} | {model} | {route} | {card} |")
    rows += ["", "## 针脚", "",
             "针脚在原生编辑时使用各自注册的值控件。无值控件的针脚保留名称和槽位交互。", "",
             "| 类型 | 子类型 | 值类 | 槽位 | 值控件 |", "|---|---|---|---|---|"]
    for pin in pins:
        fields = [pin[i].replace(".class", "").split(".")[-1] for i in (0, 1, 2, 3, 7)]
        if fields[-1] == "null":
            fields[-1] = "无"
        rows.append("| " + " | ".join(fields) + " |")
    return "\n".join(rows) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    options = parser.parse_args()
    content = matrix()
    if options.check:
        if not TARGET.exists() or content != TARGET.read_text(encoding="utf-8"):
            raise SystemExit("蓝图支持矩阵与注册项不一致")
    else:
        TARGET.parent.mkdir(exist_ok=True, parents=True)
        TARGET.write_text(content, encoding="utf-8")
    print(TARGET.relative_to(ROOT))


if __name__ == "__main__":
    main()
