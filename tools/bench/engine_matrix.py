"""从 ActionInfo 和系统业务适配登记表核对每个动作的可选路径。"""
from argparse import ArgumentParser
from collections import Counter
from pathlib import Path
import re
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / "app/src/main/java/top/bogey/touch_tool"
REPORT = ROOT / "docs/reports/performance/R14/actions.md"
FORMULAS = {"NUMBER_ADD", "NUMBER_SUB", "NUMBER_MUL", "NUMBER_DIV", "NUMBER_MOD"}
FRAME_LEAVES = {
    "BOOLEAN_AND": "与、或、短路开启及关闭",
    "BOOLEAN_NOT": "否定结果及真假分支选择",
    "NUMBER_GREATER": "六种比较与双精度带符号零",
    "NUMBER_RANDOM": "按需求值次数、取值范围和顺序",
    "GET_CURRENT_TIME": "按需读取时间戳，短路时不读取",
    "NUMBER_TO_INT": "四舍五入、上取整、下取整及超界",
}


def text(path):
    return (JAVA / path).read_text(encoding="utf-8")


def registry():
    """校验枚举、卡片反射类与业务注册项的对应关系。"""
    enum = re.sub(r"//.*", "", text("bean/action/ActionType.java"))
    names = set(re.findall(r"\b[A-Z][A-Z0-9_]+\b", enum))
    pattern = r"new ActionInfo\(ActionType\.(\w+),\s*(\w+)\.class,\s*[^,]+,\s*R.string\.(\w+),"
    rows = re.findall(pattern, text("bean/action/ActionInfo.java"))
    classes = {key: cls for key, cls, _ in rows}
    if set(classes) != names - {"INNER_START"} or len(classes) != len(rows):
        raise ValueError("枚举与注册表发生变化，请核对例外和重复项")
    adapters = dict(re.findall(r"\(ActionType\.(\w+),\s*(\w+)\.class,\s*\d+\)",
                               text("runtime/adapter/ActionAdapters.java")))
    if any(classes.get(key) != cls for key, cls in adapters.items()):
        raise ValueError("业务适配类与卡片注册表不一致")
    frame_plan = text("runtime/adapter/FramePlan.java")
    branches = re.findall(r"case\s+([A-Z][A-Z_,0-9\s]+)\s*->\s*\{\s*\}", frame_plan)
    leaves = {name.strip() for branch in branches for name in branch.split(",")}
    if leaves != (FORMULAS | FRAME_LEAVES.keys()) or not leaves.issubset(classes):
        raise ValueError("控制帧允许的按需求值动作与矩阵不一致")
    titles = {}
    for path in sorted((ROOT / "app/src/main/res/values").glob("*.xml")):
        for item in ElementTree.parse(path).getroot().findall("string"):
            titles[item.get("name")] = "".join(item.itertext()).replace("|", "\\|").strip()
    return rows, adapters, titles


def classify(key, adapters):
    """标记允许尝试的路径，不能据此推断该卡的全部配置已支持。"""
    if key in adapters:
        path = "C" if key in {"CROP_IMAGE", "READ_SCREEN_TEXT"} else "B"
        checks = {
            "MOVE_APP_DISPLAY": "主出口、失败出口、异常替身",
            "TOUCH": "屏幕不可用替身，未注入手势",
            "LOG": "关闭悬浮提示，逐次核对记录",
            "COPY_FILE": "私有目录复制和源文件缺失",
            "WS_CLOSE": "关闭不存在的连接，无网络流量",
            "SWITCH_TASK": "目标任务不存在，无存档改动",
            "CROP_IMAGE": "合成图片裁剪、颜色、偏移",
            "READ_SCREEN_TEXT": "服务未连接时返回空文本",
        }
        fixture = "Adapter / Business" if key in checks and key != "MOVE_APP_DISPLAY" else "Adapter"
        return path, "仅执行连线，固定针脚", fixture, checks.get(key, "请求与出口协议")
    if key == "MANUAL_START":
        return "B", "单入口，无数据连线", "Sequence", "启动、停止、记录定位"
    if key == "DELAY":
        return "B", "固定范围或帧内 Java 延时", "Sequence", "等待、暂停、超限、错误"
    if key in {"CUSTOM_START", "CUSTOM_END", "EXECUTE_TASK", "PARALLEL_LOGIC"}:
        checks = "完成数、超时、拒绝、早停、父级停止" if key == "PARALLEL_LOGIC" else "嵌套、传参、返回出口和作用域"
        return "B", "子任务或分支帧通过预检", "Frames", checks
    if key in {"GET_VARIABLE", "SET_VARIABLE"}:
        return "A/B", "局部数值闭环或帧内 Java 变量", "Compute / Scope", "值、作用域、持久化回退"
    if key in {"IF_LOGIC", "SEQUENCE_LOGIC"}:
        return "B", "控制帧，Java 按需取值", "Frames", "顺序与分支、嵌套与短路"
    if key in FRAME_LEAVES:
        return "B", "控制帧内 Java 按需求值", "Leaves", FRAME_LEAVES[key]
    if key == "FOR_LOGIC" or key in FORMULAS:
        return "A/B", "闭合数值循环或帧内 Java 求值", "Compute / Frames", "正倒序、零步长、算术结果"
    return "D", "完整 Java 任务", "注册表", "未迁移，未逐卡真机操作"


def build():
    rows, adapters, titles = registry()
    table = []
    counts = Counter()
    for key, cls, resource in rows:
        path, scope, fixture, checks = classify(key, adapters)
        counts[path] += 1
        table.append(f"| {titles[resource]} | `{key}` | `{cls}` | {path} | {scope} | {fixture} | {checks} |")
    summary = "、".join(f"{key} {counts[key]} 张" for key in sorted(counts))
    return f"""# R14 动作执行路径

注册表共 {len(rows)} 项，{summary}。内部起点 INNER_START 不在卡片注册表中，只跟随父任务已经确定的路径。任意一项不满足预检，整任务在启动前选择 Java。默认仍关闭 Rust 任务引擎。

A 由 Rust 执行数值或控制指令。B 由 Rust 控制流程并调用 Java 业务。C 沿用 Java 或已有图像能力。D 保持 Java 调度。A/B 表示支持范围随任务形态变化。

表中列出适用范围和用例意图。请求与出口协议只覆盖编译、动作下标、入口针脚、步数、恢复和释放，不执行真实外部操作。测试结果、未覆盖项和真机证据在对应阶段报告中另列。不能据此推断某张卡片在全部设备、针脚配置或异常路径上通过。

| 卡片 | 动作标识 | 业务类 | 路径 | 条件 | 夹具 | 断言或限制 |
|---|---|---|---|---|---|---|
""" + "\n".join(table) + "\n"


if __name__ == "__main__":
    parser = ArgumentParser()
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    output = build()
    if args.check:
        if output != REPORT.read_text(encoding="utf-8"):
            raise SystemExit("R14 动作路径表与注册信息不一致")
    else:
        REPORT.parent.mkdir(exist_ok=True, parents=True)
        REPORT.write_text(output, encoding="utf-8", newline="\n")
