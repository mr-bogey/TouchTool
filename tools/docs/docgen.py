#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""文档校验流水线：结构 lint + 基线校验 + 模板生成（纯离线，只依赖 Python 3 标准库）。

本仓库的 更新日志/README 是单语言手写文档，没有 AutoJs6 那种 lang JSON 可做翻译对齐，
所以这里对应的是「结构校验 + SHA-256 基线 + 模板生成」：
- 更新日志.md 里 `<!-- docgen:auto -->` 之后的条目由 doc_data.json + 模板渲染生成，
  --check 会把生成结果与工作区文件逐字节比对，手改生成段会报错；
- 标记之前的旧条目原样作为归档段，改归档段仍由 SHA-256 基线拦截。

用法：
  python tools/docs/docgen.py --check         # 结构 + 基线 + 生成一致性校验
  python tools/docs/docgen.py --record-sync   # 人工审核后重录基线
  python tools/docs/docgen.py --generate      # 按模板与数据重新生成 更新日志.md
  python tools/docs/docgen.py --stats         # 输出文档规模统计
"""

import argparse
import hashlib
import json
import re
import string
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TOOLS = ROOT / "tools" / "docs"
BASELINE = TOOLS / "doc_baseline.json"
DATA = TOOLS / "doc_data.json"
TEMPLATE = TOOLS / "templates" / "changelog.md.tpl"
CHANGES = ROOT / "更新日志.md"
DOCS = ["更新日志.md", "README.md"]

# 生成段标记：之前的文本是归档段（原样保留），之后的条目由模板 + 数据渲染
MARKER = "<!-- docgen:auto -->"

LINK_RE = re.compile(r"\[[^\]]*\]\(([^)]+)\)")


class Report:
    def __init__(self):
        self.errors = []
        self.notes = []

    def error(self, path, line, message):
        self.errors.append(f"{path}:{line}: {message}")

    def note(self, message):
        self.notes.append(message)


def is_external(target):
    return bool(re.match(r"^[a-z][a-z0-9+.-]*:", target, re.I)) or target.startswith("#")


def check_structure(path, report):
    """结构 lint：标题层级、空章节、代码块闭合、行尾空白、文件结尾换行。"""
    text = path.read_text(encoding="utf-8")
    if not text.endswith("\n"):
        report.error(path.name, 0, "文件末尾缺少换行")
    if "\r\n" not in text and "\r" in text:
        report.error(path.name, 0, "存在裸 CR 换行，请统一为 LF 或 CRLF")

    lines = text.splitlines()
    in_code = False
    fence_start = 0
    headings = []   # (行号, 级别, 标题)
    prev_level = 0
    seen = {}

    for number, line in enumerate(lines, start=1):
        stripped = line.rstrip()
        if line != stripped:
            report.error(path.name, number, "行尾存在多余空白")

        if line.lstrip().startswith("```"):
            if not in_code:
                in_code = True
                fence_start = number
            else:
                in_code = False
            continue
        if in_code:
            continue

        match = re.match(r"^(#{1,6})\s+(.*)$", line)
        if not match:
            continue

        level = len(match.group(1))
        title = match.group(2).strip()
        if not title:
            report.error(path.name, number, "标题内容为空")
        if level > prev_level + 1 and prev_level > 0:
            report.error(path.name, number, f"标题层级跳跃（{prev_level} → {level}）")
        prev_level = level
        if title in seen:
            report.error(path.name, number, f"标题重复：{title}（首次出现在第 {seen[title]} 行）")
        else:
            seen[title] = number
        headings.append((number, level, title))

    if in_code:
        report.error(path.name, fence_start, "代码块未闭合")

    # 章节正文：到下一个同级或更高级标题之前，至少要有一行非空内容（子标题也算）
    for index, (number, level, title) in enumerate(headings):
        end = len(lines) + 1
        for next_number, next_level, _ in headings[index + 1:]:
            if next_level <= level:
                end = next_number
                break
        if not any(line.strip() for line in lines[number:end - 1]):
            report.error(path.name, number, f"章节没有正文：{title}")


def check_links(path, report):
    """相对链接必须指向存在的文件，避免改名后文档指向幽灵路径。"""
    text = path.read_text(encoding="utf-8")
    for number, line in enumerate(text.splitlines(), start=1):
        for target in LINK_RE.findall(line):
            target = target.strip()
            if not target or is_external(target):
                continue
            target = target.split("#", 1)[0]
            if not target:
                continue
            resolved = (path.parent / target).resolve()
            if not resolved.exists():
                report.error(path.name, number, f"链接指向不存在的路径：{target}")


def digest(path):
    """按 LF 归一化后取 SHA-256：autocrlf 下工作树可能是 CRLF，归一化后与索引 LF 一致。"""
    raw = path.read_bytes().replace(b"\r\n", b"\n")
    return hashlib.sha256(raw).hexdigest()


def load_baseline(report):
    if not BASELINE.exists():
        report.error(BASELINE.relative_to(ROOT).as_posix(), 0, "基线文件缺失，请先执行 --record-sync")
        return {}
    try:
        return json.loads(BASELINE.read_text(encoding="utf-8"))
    except json.JSONDecodeError as error:
        report.error(BASELINE.relative_to(ROOT).as_posix(), 0, f"基线不是合法 JSON：{error}")
        return {}


def check_baseline(report):
    if not BASELINE.exists():
        report.error(BASELINE.relative_to(ROOT).as_posix(), 0, "基线文件缺失，请先执行 --record-sync")
        return
    baseline = load_baseline(report)
    for name in DOCS:
        path = ROOT / name
        if not path.exists():
            report.error(name, 0, "文档不存在")
            continue
        recorded = baseline.get(name)
        if recorded is None:
            report.error(name, 0, "基线里没有该文档，请执行 --record-sync")
        elif recorded != digest(path):
            report.error(name, 0, "内容与基线不一致：审核改动后执行 --record-sync 重录")


def record_sync():
    data = {name: digest(ROOT / name) for name in DOCS if (ROOT / name).exists()}
    BASELINE.parent.mkdir(parents=True, exist_ok=True)
    BASELINE.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")
    print(f"已重录基线：{BASELINE.relative_to(ROOT).as_posix()}")
    for name, value in data.items():
        print(f"  {name}  {value[:16]}...")


def stats():
    for name in DOCS:
        path = ROOT / name
        if not path.exists():
            print(f"{name}: 缺失")
            continue
        text = path.read_text(encoding="utf-8")
        lines = text.splitlines()
        headings = sum(1 for line in lines if re.match(r"^#{1,6}\s+", line))
        bullets = sum(1 for line in lines if line.lstrip().startswith("- "))
        print(f"{name}: {len(lines)} 行 / {len(text)} 字符 / {headings} 个标题 / {bullets} 条条目")


# ---------------------------------------------------------------- 模板生成

def find_line_of(text, needle):
    """在数据文本里定位指定键值所在行（1 起），找不到返回 0。"""
    for number, line in enumerate(text.splitlines(), start=1):
        if needle in line:
            return number
    return 0


def load_data(report):
    """读取并校验 doc_data.json：id/title/points 必填、id 唯一，错误带行号。"""
    if not DATA.exists():
        report.error(DATA.relative_to(ROOT).as_posix(), 0, "数据文件缺失")
        return []
    text = DATA.read_text(encoding="utf-8")
    try:
        data = json.loads(text)
    except json.JSONDecodeError as error:
        report.error(DATA.relative_to(ROOT).as_posix(), error.lineno, f"数据不是合法 JSON：{error.msg}")
        return []
    entries = data.get("entries")
    if not isinstance(entries, list):
        report.error(DATA.relative_to(ROOT).as_posix(), 0, "数据里缺少 entries 数组")
        return []

    seen = {}
    result = []
    for index, entry in enumerate(entries):
        where = f"第 {index + 1} 条"
        entry_id = entry.get("id") if isinstance(entry, dict) else None
        if not isinstance(entry, dict):
            report.error(DATA.relative_to(ROOT).as_posix(), 0, f"{where} 不是对象")
            continue
        if not isinstance(entry_id, str) or not entry_id.strip():
            report.error(DATA.relative_to(ROOT).as_posix(), 0, f"{where} 缺少 id")
            continue
        line = find_line_of(text, f'"id": "{entry_id}"') or (index + 1)
        if entry_id in seen:
            first = seen[entry_id]
            report.error(DATA.relative_to(ROOT).as_posix(), line or 0,
                         f"版本 id 重复：{entry_id}（首次在第 {first} 条）")
            continue
        seen[entry_id] = index + 1
        title = entry.get("title")
        if not isinstance(title, str) or not title.strip():
            report.error(DATA.relative_to(ROOT).as_posix(), line or 0, f"{where}（{entry_id}）缺少 title")
            continue
        points = entry.get("points")
        if not isinstance(points, list) or not points or not all(isinstance(p, str) for p in points):
            report.error(DATA.relative_to(ROOT).as_posix(), line or 0, f"{where}（{entry_id}）points 必须是非空字符串数组")
            continue
        for key in ("verify", "device"):
            value = entry.get(key)
            if value is not None and not isinstance(value, str):
                report.error(DATA.relative_to(ROOT).as_posix(), line or 0, f"{where}（{entry_id}）{key} 必须是字符串")
        result.append(entry)
    return result


def render_entry(entry):
    lines = [f"## {entry['id']}. {entry['title']}", ""]
    lines.extend(entry["points"])
    if entry.get("verify"):
        lines.extend(["", f"- 验证：{entry['verify']}"])
    if entry.get("device"):
        lines.extend(["", f"- 待真机验证：{entry['device']}"])
    return "\n".join(lines)


def render_document(archive, entries):
    """按模板渲染整份 更新日志.md：头部 + 归档段 + 标记 + 生成段，末尾统一单换行。"""
    template = string.Template(TEMPLATE.read_text(encoding="utf-8"))
    entries_text = "\n\n".join(render_entry(entry) for entry in entries)
    rendered = template.substitute(archive=archive, entries=entries_text)
    return rendered.rstrip("\n") + "\n"


def split_document(report):
    """把当前 更新日志.md 拆成（归档段、生成段原文）：归档段=模板头部之后的标记前文本。"""
    if not CHANGES.exists():
        report.error(CHANGES.name, 0, "文档不存在")
        return None, None
    text = CHANGES.read_text(encoding="utf-8")
    template_prefix = TEMPLATE.read_text(encoding="utf-8").split("$archive")[0]
    if not text.startswith(template_prefix):
        report.error(CHANGES.name, 0, "文件头部与模板不一致，请用 --generate 重新生成")
        return None, None
    marker_at = text.find(MARKER)
    if marker_at < 0:
        report.error(CHANGES.name, 0, f"缺少生成段标记 {MARKER}")
        return None, None
    archive = text[len(template_prefix):marker_at].rstrip("\n")
    generated = text[marker_at + len(MARKER):]
    if generated.startswith("\n"):
        generated = generated[1:]
    return archive, generated


def check_generated(report):
    entries = load_data(report)
    if report.errors:
        return
    archive, _ = split_document(report)
    if archive is None:
        return
    expected = render_document(archive, entries)
    current = CHANGES.read_text(encoding="utf-8")
    if current != expected:
        report.error(CHANGES.name, 0, "文件与模板生成结果不一致（生成段被手改或数据未同步），执行 --generate 更新")


def generate():
    report = Report()
    entries = load_data(report)
    if report.errors:
        for error in report.errors:
            print(f"错误：{error}", file=sys.stderr)
        return 1
    archive, _ = split_document(report)
    if report.errors:
        for error in report.errors:
            print(f"错误：{error}", file=sys.stderr)
        return 1
    rendered = render_document(archive, entries)
    CHANGES.write_text(rendered, encoding="utf-8", newline="\n")
    print(f"已按模板重新生成：{CHANGES.relative_to(ROOT).as_posix()}")
    print(f"  归档段 {len(archive)} 字符 / 生成条目 {len(entries)} 条")
    return 0


def main():
    parser = argparse.ArgumentParser(description="更新日志/README 结构校验、基线与模板生成")
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--check", action="store_true", help="校验结构、基线并确认生成段一致")
    group.add_argument("--record-sync", action="store_true", help="人工审核后重录基线")
    group.add_argument("--generate", action="store_true", help="按模板与 doc_data.json 重新生成 更新日志.md")
    group.add_argument("--stats", action="store_true", help="输出文档规模统计")
    args = parser.parse_args()

    if args.record_sync:
        record_sync()
        return 0
    if args.generate:
        return generate()
    if args.stats:
        stats()
        return 0

    report = Report()
    for name in DOCS:
        path = ROOT / name
        if not path.exists():
            report.error(name, 0, "文档不存在")
            continue
        check_structure(path, report)
        check_links(path, report)
    check_generated(report)
    check_baseline(report)

    for note in report.notes:
        print(f"提示：{note}")
    if report.errors:
        for error in report.errors:
            print(f"错误：{error}", file=sys.stderr)
        print(f"\n校验失败：{len(report.errors)} 个问题", file=sys.stderr)
        return 1
    print("文档校验通过")
    return 0


if __name__ == "__main__":
    sys.exit(main())
