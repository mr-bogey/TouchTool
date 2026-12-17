#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""虚拟屏使用说明生成：代码事实 + 数据文件 → docs/虚拟屏使用说明.md（纯离线，只依赖 Python 3 标准库）。

自动同步的范围（改代码后重新生成即可）：
- 设置页分组、设置项标题/说明/控件、选项与默认值：activity_display_setting.xml + strings.xml + SettingKeys.java；
- 建屏参数预设与取值范围：DisplayProfile.java；
- flags 三档预设的文案：DisplayFlags.java；
- 屏生命周期的档位文案：DisplayKeepAlivePolicy.java；
- 失败原因对照表：DisplayFailureReason.java；
- 虚拟屏动作卡标题与作用：ActionInfo.java；
- 任务菜单入口：popup_blueprint_menu.xml；
- 预览/录制/窗口化参数：DisplayPreviewFloatView.java / DisplayRecorder.java / DisplayWindowFloatView.java；
- 最低系统版本：DisplayCapability.java。

行为说明、使用建议、常见问题在 tools/docs/display_guide_data.json 里维护；数据里的键与代码事实一一对应，
代码增删档位而数据没跟上时，--check 会报错并指出要补哪一项。

用法：
  python tools/docs/gen_display_guide.py --generate   # 重新生成 docs/虚拟屏使用说明.md
  python tools/docs/gen_display_guide.py --check      # 校验产物与代码/数据是否同步
  python tools/docs/gen_display_guide.py --stats      # 输出产物规模
"""

import argparse
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]

OUT_REL = "docs/虚拟屏使用说明.md"
DATA_REL = "tools/docs/display_guide_data.json"

STRINGS_REL = "app/src/main/res/values/strings.xml"
ARRAYS_REL = "app/src/main/res/values/string_array.xml"
LAYOUT_REL = "app/src/main/res/layout/activity_display_setting.xml"
MENU_LAYOUT_REL = "app/src/main/res/layout/popup_blueprint_menu.xml"
ACTIVITY_REL = "app/src/main/java/top/bogey/touch_tool/ui/setting/DisplaySettingActivity.java"
SETTING_KEYS_REL = "app/src/main/java/top/bogey/touch_tool/bean/save/setting/SettingKeys.java"
PROFILE_REL = "app/src/main/java/top/bogey/touch_tool/service/display/DisplayProfile.java"
FLAGS_REL = "app/src/main/java/top/bogey/touch_tool/service/display/DisplayFlags.java"
KEEP_ALIVE_REL = "app/src/main/java/top/bogey/touch_tool/service/display/DisplayKeepAlivePolicy.java"
REASONS_REL = "app/src/main/java/top/bogey/touch_tool/service/display/DisplayFailureReason.java"
CAPABILITY_REL = "app/src/main/java/top/bogey/touch_tool/service/display/DisplayCapability.java"
POOL_REL = "app/src/main/java/top/bogey/touch_tool/service/display/DisplaySessionPool.java"
LEASE_REL = "app/src/main/java/top/bogey/touch_tool/service/display/DisplayLease.java"
ACTION_INFO_REL = "app/src/main/java/top/bogey/touch_tool/bean/action/ActionInfo.java"
PREVIEW_REL = "app/src/main/java/top/bogey/touch_tool/ui/custom/float_view/DisplayPreviewFloatView.java"
SESSION_REL = "app/src/main/java/top/bogey/touch_tool/service/display/DisplaySession.java"
RECORDER_REL = "app/src/main/java/top/bogey/touch_tool/service/display/DisplayRecorder.java"

ANDROID = "{http://schemas.android.com/apk/res/android}"
APP = "{http://schemas.android.com/apk/res-auto}"
WIDGET_PREFIX = "top.bogey.touch_tool.ui.setting.widget.SettingWidget"

# Build.VERSION_CODES 里会用到的代号；MIN_SDK 变了但这里没收录时会报错，提醒补映射
VERSION_CODES = {
    "Q": ("Android 10", 29),
    "R": ("Android 11", 30),
    "S": ("Android 12", 31),
    "S_V2": ("Android 12L", 32),
    "TIRAMISU": ("Android 13", 33),
    "UPSIDE_DOWN_CAKE": ("Android 14", 34),
    "VANILLA_ICE_CREAM": ("Android 15", 35),
    "BAKLAVA": ("Android 16", 36),
}

AUTO_BLOCKS = {"settings", "profiles", "flags", "keepalive", "failure_reasons", "actions", "task_menu"}
BLOCK_KINDS = {"text", "bullets", "steps", "table", "auto", "heading"}
LINK_RE = re.compile(r"\[[^\]]*\]\(([^)]+)\)")
PLACEHOLDER_RE = re.compile(r"\{\{(\w+)\}\}")


class GuideError(Exception):
    """可读的校验错误：主流程捕获后打印并返回 1。"""


def read(rel):
    path = ROOT / rel
    if not path.exists():
        raise GuideError(f"缺少源文件：{rel}")
    return path.read_text(encoding="utf-8")


def require(condition, message):
    if not condition:
        raise GuideError(message)


def line_of(text, needle):
    """在源文件里定位 needle 所在行（1 起），找不到返回 0。"""
    for number, line in enumerate(text.splitlines(), start=1):
        if needle in line:
            return number
    return 0


def function_body(text, name):
    """截取 `public static ... NAME(...) { ... }` 的方法体，用于读 switch/标签分支。"""
    match = re.search(r"public\s+(?:static\s+)?[^{;\n]+\b" + re.escape(name) + r"\s*\([^)]*\)\s*\{(.*?)\n    \}",
                      text, re.S)
    require(match is not None, f"找不到方法 {name}()，源码结构可能已改动")
    return match.group(1)


# ---------------------------------------------------------------- 解析：资源与设置页

def parse_strings(rel):
    root = ET.parse(ROOT / rel).getroot()
    result = {}
    for element in root.findall("string"):
        name = element.get("name")
        if name:
            result[name] = "".join(element.itertext())
    require(result, f"{rel} 里没有解析到任何 string")
    return result


def parse_arrays(rel):
    root = ET.parse(ROOT / rel).getroot()
    result = {}
    for array in root.findall("string-array"):
        name = array.get("name")
        if name:
            result[name] = ["".join(item.itertext()) for item in array.findall("item")]
    require(result, f"{rel} 里没有解析到任何 string-array")
    return result


SETTING_DEF_RE = re.compile(
    r'SettingDef<([^>]+)>\s+(\w+)\s*=\s*new SettingDef<>\(\s*"([^"]+)"\s*,\s*"([^"]*)"\s*,\s*(.+?)\s*,\s*(?:R\.string\.(\w+)|0)\s*\);')


def parse_default(type_name, raw):
    raw = raw.strip()
    if type_name == "Boolean":
        return raw == "true"
    if type_name in ("Integer", "Long"):
        try:
            return int(raw, 0)
        except ValueError:
            # 少数默认值写成 Color.BLACK 这类常量；本说明只展示虚拟屏相关项，原样保留即可
            return raw
    if type_name == "String":
        if raw.startswith('"'):
            return json.loads(raw)
        return raw
    # 其它类型（Point/Color）只在数据表里做占位，不参与本说明的默认值展示
    return raw


def parse_setting_defs(rel):
    text = read(rel)
    defs = {}
    for match in SETTING_DEF_RE.finditer(text):
        type_name, name, key, category, raw_default, title_res = match.groups()
        defs[name] = {
            "name": name,
            "key": key,
            "category": category,
            "type": type_name,
            "default": parse_default(type_name, raw_default),
            "title": title_res,
        }
    require(defs, f"{rel} 里没有解析到 SettingDef，源码结构可能已改动")
    return defs


def res_name(value):
    if not value:
        return None
    if value.startswith("@string/"):
        return value[len("@string/"):]
    if value.startswith("@array/"):
        return value[len("@array/"):]
    return None


def parse_layout(rel):
    root = ET.parse(ROOT / rel).getroot()
    groups = []
    current = None
    for element in root.iter():
        text = element.get(ANDROID + "text", "")
        if text.startswith("@string/display_group_"):
            current = {"res": text[len("@string/"):], "rows": []}
            groups.append(current)
            continue
        if not element.tag.startswith(WIDGET_PREFIX):
            continue
        require(current is not None, f"{rel}: 设置行不在任何分组标题之后")
        row_id = (element.get(ANDROID + "id") or "").replace("@+id/", "")
        current["rows"].append({
            "id": row_id,
            "widget": element.tag[len(WIDGET_PREFIX):],
            "title": res_name(element.get(APP + "title")),
            "desc": res_name(element.get(APP + "description")),
            "options": res_name(element.get(APP + "options")),
            "collapsible": (element.get(APP + "collapsible") or "").strip() == "true",
        })
    require(groups, f"{rel} 里没有解析到虚拟屏设置分组")
    for group in groups:
        require(group["rows"], f"{rel}: 分组 {group['res']} 没有设置项")
    return groups


def parse_activity_usage(rel):
    text = read(rel)

    def collect(suffix):
        return set(re.findall(r"binding\.(\w+)\." + suffix, text))

    ranges = {}
    for match in re.finditer(
            r"SettingInputDialog\.showNumber\(\s*(?:this|requireContext\(\)|getContext\(\))\s*,\s*"
            r"R\.string\.(\w+)\s*,\s*SettingSaver\.(\w+)\.get\(\)\s*,\s*(-?\d+)\s*,\s*(-?\d+)", text):
        title, key, low, high = match.groups()
        ranges[key] = (int(low), int(high))
    return {
        "clicks": collect("setOnClickListener"),
        "descriptions": collect("setDescription"),
        "selects": collect("setOnButtonCheckedListener"),
        "switches": collect("setSwitchClickListener"),
        "ranges": ranges,
    }


# ---------------------------------------------------------------- 解析：显示能力参数

def parse_profile(rel):
    text = read(rel)
    presets = [(int(w), int(h), int(d)) for w, h, d in
               re.findall(r"new Preset\((\d+),\s*(\d+),\s*(\d+)\)", text)]
    require(len(presets) >= 1, f"{rel} 里没有解析到建屏预设")

    def number(name):
        match = re.search(r"\b" + name + r"\s*=\s*(\d+)\s*;", text)
        require(match is not None, f"{rel} 里找不到常量 {name}")
        return int(match.group(1))

    return {
        "presets": presets,
        "min_size": number("MIN_SIZE"),
        "max_size": number("MAX_SIZE"),
        "min_dpi": number("MIN_DPI"),
        "max_dpi": number("MAX_DPI"),
    }


def parse_flags(rel):
    text = read(rel)
    body = function_body(text, "presetName")
    labels = {}
    for match in re.finditer(r'case PRESET_(\w+) -> "([^"]*)";', body):
        labels["PRESET_" + match.group(1)] = match.group(2)
    default_match = re.search(r'default -> "([^"]*)";', body)
    require(default_match is not None, f"{rel}: presetName() 缺少 default 分支")
    default_label = default_match.group(1)
    presets = {}
    for match in re.finditer(r"PRESET_(\w+)\s*=\s*(\d+);", text):
        presets["PRESET_" + match.group(1)] = int(match.group(2))
    require(presets, f"{rel} 里没有解析到 PRESET_* 常量")
    ordered = []
    for name, value in sorted(presets.items(), key=lambda item: item[1]):
        ordered.append({"const": name, "value": value, "label": labels.get(name, default_label)})
    return ordered


def parse_keepalive(rel, default_minutes):
    text = read(rel)
    body = function_body(text, "label")
    labels = {}
    for match in re.finditer(r"(?:case MODE_(\w+)|default) -> (.+?);", body, re.S):
        key = "MODE_" + match.group(1) if match.group(1) else "MODE_DESTROY"
        expression = match.group(2).strip()
        if re.fullmatch(r'"[^"]*"', expression):
            labels[key] = expression[1:-1]
        elif "minutes" in expression:
            labels[key] = f"保留 {default_minutes} 分钟"
        else:
            raise GuideError(f"{rel}: 无法识别生命周期标签表达式 {expression}")
    modes = {}
    for match in re.finditer(r"MODE_(\w+)\s*=\s*(\d+);", text):
        modes["MODE_" + match.group(1)] = int(match.group(2))
    require(modes, f"{rel} 里没有解析到 MODE_* 常量")
    ordered = []
    for name, value in sorted(modes.items(), key=lambda item: item[1]):
        require(name in labels, f"{rel}: label() 缺少 {name} 的文案")
        ordered.append({"const": name, "value": value, "label": labels[name]})
    return ordered


def parse_failure_reasons(rel):
    text = read(rel)
    reasons = []
    for match in re.finditer(r"^\s{4}([A-Z_]+)\((\d+),\s*\"([^\"]*)\",\s*\"([^\"]*)\"\)\s*[;,]\s*$", text, re.M):
        name, code, label, advice = match.groups()
        reasons.append({"const": name, "code": int(code), "label": label, "advice": advice})
    require(reasons, f"{rel} 里没有解析到失败原因枚举")
    return reasons


def parse_capability(rel):
    text = read(rel)
    match = re.search(r"MIN_SDK\s*=\s*Build\.VERSION_CODES\.(\w+)\s*;", text)
    if match:
        code = match.group(1)
        require(code in VERSION_CODES,
                f"{rel}: 未收录 Build.VERSION_CODES.{code}，请在 gen_display_guide.py 的 VERSION_CODES 里补充")
        name, api = VERSION_CODES[code]
        return api, name
    match = re.search(r"MIN_SDK\s*=\s*(\d+)\s*;", text)
    require(match is not None, f"{rel} 里找不到 MIN_SDK")
    api = int(match.group(1))
    name = next((version for version, level in VERSION_CODES.values() if level == api), f"API {api}")
    return api, name


def parse_pool(rel):
    text = read(rel)
    match = re.search(r"MAX_SCREENS\s*=\s*(\d+)\s*;", text)
    require(match is not None, f"{rel}: 找不到 MAX_SCREENS")
    return int(match.group(1))


def parse_lease(rel):
    text = read(rel)
    match = re.search(r"IDLE_TIMEOUT_MS\s*=\s*(\d+)\s*\*\s*60_000L", text)
    require(match is not None, f"{rel} 里找不到 IDLE_TIMEOUT_MS")
    return int(match.group(1))


def parse_preview(rel):
    text = read(rel)
    require("addFrameListener" in text, f"{rel} 里找不到帧监听注册")
    session = read(SESSION_REL)
    values = {}
    for name in ("PREVIEW_MAX_FPS", "GPU_READBACK_FPS", "FIRST_FRAME_WAIT_MS"):
        match = re.search(r"\b" + name + r"\s*=\s*(\d+)\s*;", session)
        require(match is not None, f"{SESSION_REL} 里找不到 {name}")
        values[name] = int(match.group(1))
    return values


def parse_rates(rel):
    """提取非预览时的采集档位与空闲阈值。"""
    text = read(rel)
    rates = {}
    for name in ("IDLE", "NORMAL", "ACTIVE", "IDLE_AFTER_MS"):
        match = re.search(r"\b" + name + r"\s*=\s*(\d[\d_]*)\s*;", text)
        require(match is not None, f"{rel} 里找不到常量 {name}")
        rates[name] = int(match.group(1).replace("_", ""))
    return rates


def parse_recorder(rel):
    text = read(rel)

    def number(name):
        match = re.search(r"\b" + name + r"\s*=\s*(\d[\d_]*)\s*;", text)
        require(match is not None, f"{rel} 里找不到常量 {name}")
        return int(match.group(1).replace("_", ""))

    return {"fps": number("MAX_FPS"), "edge": number("MAX_FRAME_EDGE"), "quality": number("JPEG_QUALITY")}


def parse_action_info(rel):
    text = read(rel)
    actions = {}
    pattern = re.compile(
        r"new ActionInfo\(ActionType\.(\w+),\s*([\w.]+)\.class,\s*([\w.]+),\s*"
        r"R\.string\.(\w+),\s*R\.string\.(\w+),\s*\d+,\s*([\w.]+)\.class\)")
    for match in pattern.finditer(text):
        action_type, _, _, title, desc, _ = match.groups()
        actions[action_type] = {"title": title, "desc": desc}
    require(actions, f"{rel} 里没有解析到 ActionInfo 声明")
    return actions


def parse_task_menu(rel):
    root = ET.parse(ROOT / rel).getroot()
    rows = []
    for element in root.iter():
        row_id = (element.get(ANDROID + "id") or "").replace("@+id/", "")
        if not row_id.startswith("rowTaskDisplay"):
            continue
        title = None
        for child in element.iter():
            text = child.get(ANDROID + "text") or ""
            if text.startswith("@string/"):
                title = text[len("@string/"):]
                break
        require(title is not None, f"{rel}: 任务菜单行 {row_id} 没有标题")
        rows.append({"id": row_id, "title": title})
    require(rows, f"{rel} 里没有解析到任务菜单的虚拟屏入口")
    return rows


# ---------------------------------------------------------------- 汇总事实

def build_sources():
    strings = parse_strings(STRINGS_REL)
    arrays = parse_arrays(ARRAYS_REL)
    groups = parse_layout(LAYOUT_REL)
    activity = parse_activity_usage(ACTIVITY_REL)
    defs = parse_setting_defs(SETTING_KEYS_REL)
    defs_by_title = {item["title"]: item for item in defs.values() if item["title"]}
    profile = parse_profile(PROFILE_REL)
    keepalive = parse_keepalive(KEEP_ALIVE_REL, defs["TASK_DISPLAY_KEEP_ALIVE_MINUTES"]["default"])
    sources = {
        "strings": strings,
        "arrays": arrays,
        "groups": groups,
        "activity": activity,
        "defs": defs,
        "defs_by_title": defs_by_title,
        "profile": profile,
        "flags": parse_flags(FLAGS_REL),
        "keepalive": keepalive,
        "reasons": parse_failure_reasons(REASONS_REL),
        "min_sdk": parse_capability(CAPABILITY_REL),
        "pool_max": parse_pool(POOL_REL),
        "lease_idle_minutes": parse_lease(LEASE_REL),
        "preview": parse_preview(PREVIEW_REL),
        "rates": parse_rates(SESSION_REL.replace("DisplaySession.java", "DisplayFrameRate.java")),
        "recorder": parse_recorder(RECORDER_REL),
        "actions": parse_action_info(ACTION_INFO_REL),
        "task_menu": parse_task_menu(MENU_LAYOUT_REL),
    }
    # 设置页用到的文案必须都能解析到，避免表里出现空标题/空说明
    for group in groups:
        require(group["res"] in strings, f"{LAYOUT_REL}: 分组文案 {group['res']} 不在 {STRINGS_REL} 里")
        for row in group["rows"]:
            require(row["title"] in strings, f"{LAYOUT_REL}: 设置项文案 {row['title']} 不在 {STRINGS_REL} 里")
            if row["desc"]:
                require(row["desc"] in strings, f"{LAYOUT_REL}: 设置项说明 {row['desc']} 不在 {STRINGS_REL} 里")
            if row["options"]:
                require(row["options"] in arrays,
                        f"{LAYOUT_REL}: 选项数组 {row['options']} 不在 {ARRAYS_REL} 里")
    return sources


def build_facts(sources):
    profile = sources["profile"]
    presets = " / ".join(f"{w}×{h}@{d}" for w, h, d in profile["presets"])
    reasons = sources["reasons"]
    preview = sources["preview"]
    recorder = sources["recorder"]
    api, android_name = sources["min_sdk"]
    keepalive_minutes = sources["defs"]["TASK_DISPLAY_KEEP_ALIVE_MINUTES"]["default"]
    takeover = sources["defs"]["TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT"]["default"]
    takeover_range = sources["activity"]["ranges"].get("TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT", (0, 0))
    away_delay = sources["defs"]["TASK_DISPLAY_AUTO_MOVE_DELAY"]["default"]
    away_range = sources["activity"]["ranges"]["TASK_DISPLAY_AUTO_MOVE_DELAY"]
    small_window_delay = sources["defs"]["TASK_DISPLAY_SMALL_WINDOW_DELAY"]["default"]
    small_window_range = sources["activity"]["ranges"].get("TASK_DISPLAY_SMALL_WINDOW_DELAY", (0, 10))
    small_window_switch = "开" if sources["defs"]["TASK_DISPLAY_SMALL_WINDOW_TAKEOVER"]["default"] else "关"
    keepalive_range = sources["activity"]["ranges"].get("TASK_DISPLAY_KEEP_ALIVE_MINUTES", (1, 120))
    return {
        "min_sdk": f"{android_name}（API {api}）",
        "max_screens_max": str(sources["pool_max"]),
        "keepalive_minutes_default": str(keepalive_minutes),
        "keepalive_minutes_min": str(keepalive_range[0]),
        "keepalive_minutes_max": str(keepalive_range[1]),
        "keepalive_idle_minutes": str(sources["lease_idle_minutes"]),
        "takeover_timeout_default": str(takeover),
        "takeover_timeout_min": str(takeover_range[0]),
        "takeover_timeout_max": str(takeover_range[1]),
        "away_delay": str(away_delay),
        "away_min": str(away_range[0]),
        "away_max": str(away_range[1]),
        "small_window_switch_default": small_window_switch,
        "small_window_delay_default": str(small_window_delay),
        "small_window_delay_min": str(small_window_range[0]),
        "small_window_delay_max": str(small_window_range[1]),
        "preview_max_fps": str(preview["PREVIEW_MAX_FPS"]),
        "gpu_readback_fps": str(preview["GPU_READBACK_FPS"]),
        "first_frame_wait_ms": str(preview["FIRST_FRAME_WAIT_MS"]),
        "idle_fps": str(sources["rates"]["IDLE"]),
        "normal_fps": str(sources["rates"]["NORMAL"]),
        "active_fps": str(sources["rates"]["ACTIVE"]),
        "idle_seconds": f'{sources["rates"]["IDLE_AFTER_MS"] / 1000:g}',
        "record_max_fps": str(recorder["fps"]),
        "record_max_edge": str(recorder["edge"]),
        "record_quality": str(recorder["quality"]),
        "profile_min_size": str(profile["min_size"]),
        "profile_max_size": str(profile["max_size"]),
        "profile_min_dpi": str(profile["min_dpi"]),
        "profile_max_dpi": str(profile["max_dpi"]),
        "profile_presets": presets,
        "profile_preset_count": str(len(profile["presets"])),
        "settings_group_count": str(len(sources["groups"])),
        "settings_row_count": str(sum(len(group["rows"]) for group in sources["groups"])),
        "failure_reason_count": str(len([item for item in reasons if item["const"] != "NONE"])),
    }


# ---------------------------------------------------------------- 数据文件

def load_data():
    text = read(DATA_REL)
    try:
        data = json.loads(text)
    except json.JSONDecodeError as error:
        raise GuideError(f"{DATA_REL}:{error.lineno}: JSON 不是合法格式：{error.msg}")
    require(isinstance(data, dict), f"{DATA_REL}: 顶层必须是对象")
    require(isinstance(data.get("title"), str) and data["title"].strip(), f"{DATA_REL}: 缺少 title")
    require(isinstance(data.get("summary"), str) and data["summary"].strip(), f"{DATA_REL}: 缺少 summary")
    intro = data.get("intro")
    require(isinstance(intro, list) and all(isinstance(item, str) and item.strip() for item in intro),
            f"{DATA_REL}: intro 必须是非空字符串数组")
    sections = data.get("sections")
    require(isinstance(sections, list) and sections, f"{DATA_REL}: sections 必须是非空数组")

    seen = set()
    for index, section in enumerate(sections, start=1):
        where = f"{DATA_REL}: 第 {index} 个章节"
        require(isinstance(section, dict), f"{where} 不是对象")
        section_id = section.get("id")
        require(isinstance(section_id, str) and section_id.strip(), f"{where} 缺少 id")
        require(section_id not in seen, f"{where}: id 重复：{section_id}")
        seen.add(section_id)
        require(isinstance(section.get("title"), str) and section["title"].strip(), f"{where}（{section_id}）缺少 title")
        blocks = section.get("blocks")
        require(isinstance(blocks, list) and blocks, f"{where}（{section_id}）blocks 必须是非空数组")
        for block_index, block in enumerate(blocks, start=1):
            validate_block(block, f"{where}（{section_id}）第 {block_index} 个 block")

    for key in ("group_notes", "profile_notes", "row_notes", "flags_advice", "keepalive_notes", "task_menu_notes"):
        value = data.get(key)
        require(isinstance(value, dict), f"{DATA_REL}: {key} 必须是对象")
        for item_key, item_value in value.items():
            require(isinstance(item_value, str) and item_value.strip(),
                    f"{DATA_REL}: {key}.{item_key} 必须是非空字符串")

    action_cards = data.get("action_cards")
    require(isinstance(action_cards, list) and action_cards, f"{DATA_REL}: action_cards 必须是非空数组")
    for index, card in enumerate(action_cards, start=1):
        where = f"{DATA_REL}: action_cards 第 {index} 项"
        require(isinstance(card, dict), f"{where} 不是对象")
        require(isinstance(card.get("type"), str) and card["type"].strip(), f"{where} 缺少 type")
        require(isinstance(card.get("when"), str) and card["when"].strip(), f"{where} 缺少 when")

    related = data.get("related_docs")
    require(isinstance(related, list) and related, f"{DATA_REL}: related_docs 必须是非空数组")
    for index, doc in enumerate(related, start=1):
        where = f"{DATA_REL}: related_docs 第 {index} 项"
        require(isinstance(doc, dict), f"{where} 不是对象")
        require(isinstance(doc.get("title"), str) and doc["title"].strip(), f"{where} 缺少 title")
        require(isinstance(doc.get("path"), str) and doc["path"].strip(), f"{where} 缺少 path")
    return data


def validate_block(block, where):
    require(isinstance(block, dict), f"{where} 不是对象")
    kind = block.get("kind")
    require(kind in BLOCK_KINDS, f"{where} 的 kind 必须是 {'/'.join(sorted(BLOCK_KINDS))}")
    if kind == "text":
        lines = block.get("lines")
        require(isinstance(lines, list) and lines and all(isinstance(line, str) and line.strip() for line in lines),
                f"{where}: text.lines 必须是非空字符串数组")
    elif kind in ("bullets", "steps"):
        items = block.get("items")
        require(isinstance(items, list) and items and all(isinstance(item, str) and item.strip() for item in items),
                f"{where}: {kind}.items 必须是非空字符串数组")
    elif kind == "table":
        header = block.get("header")
        rows = block.get("rows")
        require(isinstance(header, list) and header and all(isinstance(cell, str) for cell in header),
                f"{where}: table.header 必须是非空字符串数组")
        require(isinstance(rows, list) and rows, f"{where}: table.rows 必须是非空数组")
        for row in rows:
            require(isinstance(row, list) and len(row) == len(header) and all(isinstance(cell, str) for cell in row),
                    f"{where}: table 每行必须是 {len(header)} 个字符串")
        verify = block.get("verify")
        if verify is not None:
            require(isinstance(verify, list) and all(isinstance(name, str) for name in verify),
                    f"{where}: table.verify 必须是字符串数组")
    elif kind == "heading":
        require(isinstance(block.get("text"), str) and block["text"].strip(), f"{where}: heading.text 必须非空")
        require(block.get("level") in (2, 3, 4), f"{where}: heading.level 只能是 2/3/4")
        extra = set(block) - {"kind", "text", "level"}
        require(not extra, f"{where}: heading block 不支持字段 {sorted(extra)}")
    elif kind == "auto":
        name = block.get("name")
        require(name in AUTO_BLOCKS, f"{where}: auto.name 必须是 {'/'.join(sorted(AUTO_BLOCKS))}")
        extra = set(block) - {"kind", "name"}
        require(not extra, f"{where}: auto block 不支持字段 {sorted(extra)}")


def check_keys(actual_keys, expected_keys, data_key, hint):
    """数据里的键必须与代码事实一一对应；多一个少一个都报错，避免文档静默过时。"""
    actual = set(actual_keys)
    expected = set(expected_keys)
    missing = sorted(expected - actual)
    extra = sorted(actual - expected)
    if missing:
        raise GuideError(f"{DATA_REL}: {data_key} 缺少 {', '.join(missing)}（{hint}）")
    if extra:
        raise GuideError(f"{DATA_REL}: {data_key} 多出 {', '.join(extra)}（代码里已不存在，{hint}）")


# ---------------------------------------------------------------- 渲染

def fill(text, facts, where):
    def replace(match):
        key = match.group(1)
        if key not in facts:
            raise GuideError(f"{where}: 未定义的占位符 {{{{{key}}}}}（可用：{', '.join(sorted(facts))}）")
        return facts[key]

    return PLACEHOLDER_RE.sub(replace, text)


def escape_cell(text):
    return text.replace("|", "\\|").replace("\n", " ").strip()


def render_table(header, rows):
    lines = ["| " + " | ".join(escape_cell(cell) for cell in header) + " |",
             "|" + "|".join(["---"] * len(header)) + "|"]
    for row in rows:
        lines.append("| " + " | ".join(escape_cell(cell) for cell in row) + " |")
    return lines


def row_meta(row, sources):
    defs_by_title = sources["defs_by_title"]
    arrays = sources["arrays"]
    activity = sources["activity"]
    definition = defs_by_title.get(row["title"])
    widget = row["widget"]
    if row["id"] == "taskDisplayModeSelect" and definition:
        return "屏幕选择器", arrays["task_display_mode"][definition["default"]]
    if widget == "Select":
        kind = "单选（可展开）" if row["collapsible"] else "单选"
    elif widget == "Switch":
        kind = "开关"
    elif row["id"] in activity["clicks"]:
        kind = "数值输入" if definition else "按钮"
    else:
        kind = "只读状态"

    default = "—"
    if definition:
        value = definition["default"]
        options = arrays.get(row["options"], [])
        if definition["type"] == "Boolean":
            default = "开" if value else "关"
        elif definition["type"] in ("Integer", "Long"):
            if options and isinstance(value, int):
                # 多数选择项的存值就是下标；数值型选项（如并发上限）存的是显示值本身
                default = str(value) if str(value) in options else options[max(0, min(len(options) - 1, value))]
            else:
                low, high = activity["ranges"].get(definition["name"], (None, None))
                default = str(value) + (f"（{low}–{high}）" if low is not None else "")
        elif definition["type"] == "String":
            if options:
                default = options[0] if not value else value
            elif value:
                default = value
    return kind, default


def check_subset(actual_keys, allowed_keys, data_key, hint):
    unknown = sorted(set(actual_keys) - set(allowed_keys))
    if unknown:
        raise GuideError(f"{DATA_REL}: {data_key} 里的 {', '.join(unknown)} 不存在（{hint}）")


def auto_settings(sources, data, facts):
    lines = []
    group_notes = data["group_notes"]
    row_notes = data["row_notes"]
    all_rows = [row for group in sources["groups"] for row in group["rows"]]
    check_keys(group_notes.keys(), [group["res"] for group in sources["groups"]],
               "group_notes", "键是设置页分组标题的字符串名")
    check_subset(row_notes.keys(), [row["id"] for row in all_rows],
                 "row_notes", "键是设置行在布局里的 android:id")
    for group in sources["groups"]:
        lines.append(f"### {sources['strings'][group['res']]}")
        lines.append("")
        rows = []
        for row in group["rows"]:
            title = sources["strings"][row["title"]]
            desc = sources["strings"].get(row["desc"], "") if row["desc"] else ""
            # 只读状态行的默认说明是「未启用 / 检测中…」这类占位文案，用数据里的解释覆盖
            desc = row_notes.get(row["id"], desc)
            if row["options"]:
                options = sources["arrays"][row["options"]]
                suffix = "可选：" + " / ".join(options)
                desc = f"{desc}；{suffix}" if desc else suffix
            kind, default = row_meta(row, sources)
            rows.append([title, kind, default, fill(desc, facts, f"设置项 {row['id']}")])
        lines += render_table(["设置项", "类型", "默认值", "说明"], rows)
        note = group_notes.get(group["res"])
        if note:
            lines += ["", fill(note, facts, f"group_notes.{group['res']}")]
        lines.append("")
    return lines


def auto_profiles(sources, data, facts):
    profile = sources["profile"]
    notes = data["profile_notes"]
    preset_labels = [f"{w}×{h}@{d}" for w, h, d in profile["presets"]]
    check_keys(notes.keys(), ["follow", "custom"] + preset_labels, "profile_notes",
               "键是档位名：follow / custom / 预设的 宽×高@密度")
    rows = [["跟随主屏", "主屏当前尺寸与密度", fill(notes["follow"], facts, "profile_notes.follow")]]
    for label, (width, height, dpi) in zip(preset_labels, profile["presets"]):
        rows.append([f"{width}×{height}", label, fill(notes[label], facts, f"profile_notes.{label}")])
    rows.append(["自定义", f"宽高 {profile['min_size']}–{profile['max_size']}，DPI {profile['min_dpi']}–{profile['max_dpi']}",
                 fill(notes["custom"], facts, "profile_notes.custom")])
    return render_table(["档位", "参数", "说明"], rows)


def auto_flags(sources, data, facts):
    advice = data["flags_advice"]
    check_keys(advice.keys(), [item["const"] for item in sources["flags"]], "flags_advice",
               "键是 src 里的 PRESET_* 常量名")
    rows = [[item["label"], fill(advice[item["const"]], facts, f"flags_advice.{item['const']}")]
            for item in sources["flags"]]
    return render_table(["档位", "什么时候用"], rows)


def auto_keepalive(sources, data, facts):
    notes = data["keepalive_notes"]
    check_keys(notes.keys(), [item["const"] for item in sources["keepalive"]], "keepalive_notes",
               "键是 DisplayKeepAlivePolicy 里的 MODE_* 常量名")
    rows = [[item["label"], fill(notes[item["const"]], facts, f"keepalive_notes.{item['const']}")]
            for item in sources["keepalive"]]
    return render_table(["档位", "行为"], rows)


def auto_failure_reasons(sources, data, facts):
    rows = [[item["label"], str(item["code"]), fill(item["advice"], facts, f"失败原因 {item['const']}")]
            for item in sources["reasons"] if item["const"] != "NONE"]
    return render_table(["原因", "编号", "建议"], rows)


def auto_actions(sources, data, facts):
    rows = []
    for card in data["action_cards"]:
        info = sources["actions"].get(card["type"])
        if info is None:
            raise GuideError(f"{DATA_REL}: action_cards 里的 {card['type']} 在 ActionInfo 里不存在")
        if info["title"] not in sources["strings"] or info["desc"] not in sources["strings"]:
            raise GuideError(f"{ACTION_INFO_REL}: 动作卡文案缺失（{info['title']} / {info['desc']}）")
        rows.append([sources["strings"][info["title"]],
                     sources["strings"][info["desc"]],
                     fill(card["when"], facts, f"action_cards.{card['type']}")])
    return render_table(["卡片", "作用", "使用要点"], rows)


def auto_task_menu(sources, data, facts):
    notes = data["task_menu_notes"]
    check_keys(notes.keys(), [row["id"] for row in sources["task_menu"]], "task_menu_notes",
               "键是 popup_blueprint_menu.xml 里的 rowTaskDisplay* id")
    rows = []
    for row in sources["task_menu"]:
        title = sources["strings"].get(row["title"])
        if title is None:
            raise GuideError(f"{MENU_LAYOUT_REL}: 菜单文案 {row['title']} 不在 {STRINGS_REL} 里")
        note = notes[row["id"]]
        rows.append([title, fill(note, facts, f"task_menu_notes.{row['id']}")])
    return render_table(["菜单项", "说明"], rows)


AUTO_RENDERERS = {
    "settings": auto_settings,
    "profiles": auto_profiles,
    "flags": auto_flags,
    "keepalive": auto_keepalive,
    "failure_reasons": auto_failure_reasons,
    "actions": auto_actions,
    "task_menu": auto_task_menu,
}


def render(data, sources, facts):
    def check_table_strings(block, where):
        for name in block.get("verify", []):
            if name not in sources["strings"]:
                raise GuideError(f"{where}: verify 里的 {name} 不在 {STRINGS_REL} 里")

    lines = [f"# {data['title']}", ""]
    lines.append("> 本文件由 `tools/docs/gen_display_guide.py` 根据代码事实与 `tools/docs/display_guide_data.json` 生成，请勿手改。")
    lines.append("> 改代码或数据后执行 `./gradlew.bat generateDocs`（或 `python tools/docs/gen_display_guide.py --generate`）；"
                 "`./gradlew.bat checkDocs` 会校验本文件是否漂移。")
    lines.append("")
    lines.append(fill(data["summary"], facts, "summary"))
    lines.append("")
    for paragraph in data["intro"]:
        lines.append(fill(paragraph, facts, "intro"))
        lines.append("")

    for section in data["sections"]:
        lines.append(f"## {section['title']}")
        lines.append("")
        for block_index, block in enumerate(section["blocks"], start=1):
            where = f"{section['id']} 第 {block_index} 个 block"
            kind = block["kind"]
            if kind == "text":
                for line in block["lines"]:
                    lines.append(fill(line, facts, where))
                    lines.append("")
            elif kind == "bullets":
                for item in block["items"]:
                    lines.append(f"- {fill(item, facts, where)}")
                lines.append("")
            elif kind == "steps":
                for number, item in enumerate(block["items"], start=1):
                    lines.append(f"{number}. {fill(item, facts, where)}")
                lines.append("")
            elif kind == "table":
                check_table_strings(block, where)
                rows = [[fill(cell, facts, where) for cell in row] for row in block["rows"]]
                lines += render_table(block["header"], rows)
                lines.append("")
            elif kind == "heading":
                lines.append("#" * block["level"] + " " + fill(block["text"], facts, where))
                lines.append("")
            elif kind == "auto":
                lines += AUTO_RENDERERS[block["name"]](sources, data, facts)
                lines.append("")
    tail_related(data, lines)
    text = "\n".join(lines)
    text = re.sub(r"\n{3,}", "\n\n", text).rstrip("\n") + "\n"
    check_links(text)
    return text


def tail_related(data, lines):
    lines.append("## 相关文档")
    lines.append("")
    for doc in data["related_docs"]:
        lines.append(f"- [{doc['title']}]({doc['path']})")
    lines.append("")
    lines.append("## 生成与维护")
    lines.append("")
    lines.append("- 生成脚本：`tools/docs/gen_display_guide.py`")
    lines.append("- 数据文件：`tools/docs/display_guide_data.json`（行为说明、使用建议、常见问题）")
    lines.append("- 自动数据来源：设置页布局与文案、`service/display` 下的建屏参数/flags/生命周期/失败原因、"
                 "`ActionInfo` 动作卡、预览与录制参数、任务菜单入口")
    lines.append("- 重新生成：`./gradlew.bat generateDocs` 或 `python tools/docs/gen_display_guide.py --generate`")
    lines.append("- 同步校验：`./gradlew.bat checkDocs` 或 `python tools/docs/gen_display_guide.py --check`")
    lines.append("- 校验范围：本文件与代码/数据不一致、数据键与代码档位对不上、相对链接失效时失败")
    lines.append("")


def check_links(text):
    for target in LINK_RE.findall(text):
        target = target.strip()
        if not target or re.match(r"^[a-z][a-z0-9+.-]*:", target, re.I) or target.startswith("#"):
            continue
        path = (ROOT / OUT_REL).parent / target.split("#", 1)[0]
        if not path.resolve().exists():
            raise GuideError(f"{OUT_REL}: 链接指向不存在的路径：{target}")


# ---------------------------------------------------------------- 入口

def generate_output():
    sources = build_sources()
    facts = build_facts(sources)
    data = load_data()
    return render(data, sources, facts), sources, facts


def first_difference(expected, current):
    expected_lines = expected.splitlines()
    current_lines = current.splitlines()
    for index, (left, right) in enumerate(zip(expected_lines, current_lines), start=1):
        if left != right:
            return index, left, right
    if len(expected_lines) != len(current_lines):
        index = min(len(expected_lines), len(current_lines)) + 1
        left = expected_lines[index - 1] if index <= len(expected_lines) else "（文件结束）"
        right = current_lines[index - 1] if index <= len(current_lines) else "（文件结束）"
        return index, left, right
    return 0, "", ""


def command_generate():
    expected, sources, facts = generate_output()
    path = ROOT / OUT_REL
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(expected, encoding="utf-8", newline="\n")
    print(f"已生成：{OUT_REL}")
    print(f"  设置分组 {facts['settings_group_count']} 个 / 设置项 {facts['settings_row_count']} 项 / "
          f"预置档位 {facts['profile_preset_count']} 个 / 失败原因 {facts['failure_reason_count']} 条")


def command_check():
    expected, _, _ = generate_output()
    path = ROOT / OUT_REL
    if not path.exists():
        raise GuideError(f"{OUT_REL} 不存在，执行 --generate 生成")
    current = path.read_text(encoding="utf-8").replace("\r\n", "\n")
    if current != expected:
        line, left, right = first_difference(expected, current)
        detail = f"第 {line} 行起不一致：\n  期望：{left}\n  实际：{right}" if line else "内容不一致"
        raise GuideError(f"{OUT_REL} 与生成结果不一致（代码或数据改过但没重新生成）：{detail}\n"
                         f"执行 python tools/docs/gen_display_guide.py --generate 更新")
    print(f"虚拟屏使用说明校验通过：{OUT_REL}")


def command_stats():
    path = ROOT / OUT_REL
    if not path.exists():
        print(f"{OUT_REL}: 缺失，先执行 --generate")
        return
    text = path.read_text(encoding="utf-8")
    lines = text.splitlines()
    headings = [line for line in lines if line.startswith("#")]
    print(f"{OUT_REL}: {len(lines)} 行 / {len(text)} 字符 / {len(headings)} 个标题")


def main():
    parser = argparse.ArgumentParser(description="虚拟屏使用说明生成与校验")
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--generate", action="store_true", help="按代码事实与数据重新生成说明")
    group.add_argument("--check", action="store_true", help="校验说明是否与代码/数据同步")
    group.add_argument("--stats", action="store_true", help="输出说明规模")
    args = parser.parse_args()

    try:
        if args.generate:
            command_generate()
        elif args.check:
            command_check()
        else:
            command_stats()
    except GuideError as error:
        print(f"错误：{error}", file=sys.stderr)
        return 1
    except ET.ParseError as error:
        print(f"错误：XML 解析失败：{error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
