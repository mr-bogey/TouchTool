"""通过 Build ID 校验 APK 和未剥离库，离线解析 Android 堆栈的模块相对 PC。"""
import argparse
import json
import re
import subprocess
import tempfile
import zipfile
from pathlib import Path


LIB = "libtouch_core.so"
ENTRY = "Java_top_bogey_touch_1tool_runtime_nativecore_RustBridge_"
FRAME = re.compile(r"#\d+\s+pc\s+(?:0x)?([\da-f]{1,16})\s+[^\n]*?(?<!\w)libtouch_core\.so\b", re.I)
IDENT = re.compile(r"\bBuild\s*Id:\s*([0-9a-f]{40})\b", re.I)


def frames(text, expected):
    """只采集目标模块的相对 PC。未知构建不猜测行号，不打印其它堆栈或任务数据。"""
    addresses = []
    for line in text.splitlines():
        found = FRAME.search(line)
        if not found:
            continue
        actual = IDENT.search(line, found.end())
        if not actual or actual[1].lower() != expected:
            raise ValueError("目标帧缺少 Build ID 或与符号文件不匹配")
        addresses.append(int(found[1], 16))
    if not addresses:
        raise ValueError("没有可定位的 libtouch_core.so 相对 PC")
    return addresses


def run(tools, name, *args):
    return subprocess.check_output([str(tools / name), *map(str, args)], encoding="utf8",
                                   errors="replace", timeout=45)


def build_id(tools, lib):
    match = IDENT.search(run(tools, "llvm-readelf", "-n", lib))
    if not match:
        raise ValueError("ELF 缺少 SHA-1 Build ID")
    return match[1].lower()


def verify_apk(tools, apk, expected):
    """读取 APK 中唯一的目标库，在临时目录比较剥离后的 Build ID。"""
    entry = "lib/arm64-v8a/" + LIB
    with zipfile.ZipFile(apk) as archive, tempfile.TemporaryDirectory() as temp:
        if archive.namelist().count(entry) != 1:
            raise ValueError("APK 缺少 arm64-v8a Rust 库或同名项重复")
        library = Path(temp) / LIB
        library.write_bytes(archive.read(entry))
        if build_id(tools, library) != expected:
            raise ValueError("APK 和符号文件不是同一构建")


def exports(tools, lib):
    """没有真实堆栈时只验证 JNI 入口的地址映射，不能将它标记为崩溃记录。"""
    symbols = {}
    for line in run(tools, "llvm-nm", "-D", "--defined-only", lib).splitlines():
        cols = line.split()
        if len(cols) == 3 and cols[2].startswith(ENTRY):
            symbols[cols[2][len(ENTRY):]] = int(cols[0], 16)
    if "ping" not in symbols or "read" not in symbols:
        raise ValueError("缺少 Rust 基本 JNI 入口")
    selection = ("ping", "read", "compile", "advance", "resumeChecked", "control")
    return {symbols[key]: key for key in selection if key in symbols}


def resolve(tools, lib, pc):
    """解析内联链并去掉构建机工作区前缀。未知来源只保留文件名和行号。"""
    result = run(tools, "llvm-symbolizer", "--demangle", "--inlines", "--obj=" + str(lib), hex(pc))
    lines = result.strip().replace("\\", "/").splitlines()
    if not lines or len(lines) % 2 or lines[0] == "??":
        raise ValueError("无法定位相对 PC " + hex(pc))
    stack = []
    for symbol, source in zip(lines[::2], lines[1::2]):
        pos = source.rfind("/touch-")
        source = source[pos + 1:] if pos >= 0 else source.rsplit("/", 1)[-1]
        stack.append(dict(symbol=symbol, source=source))
    if not any(re.search(r"\.rs:[1-9][0-9]*:", item["source"]) for item in stack):
        raise ValueError("符号文件缺少 Rust 源码行信息 " + hex(pc))
    return stack


def report(tools, lib, apk=None, trace=None):
    expected = build_id(tools, lib)
    if apk:
        verify_apk(tools, apk, expected)
    records = []
    if trace:
        for pc in frames(trace.read_text(encoding="utf8", errors="replace"), expected):
            records.append(dict(pc=hex(pc), stack=resolve(tools, lib, pc)))
    else:
        for pc, name in exports(tools, lib).items():
            stack = resolve(tools, lib, pc)
            if not any(ENTRY + name in item["symbol"] for item in stack):
                raise ValueError("入口映射不一致 " + name)
            records.append(dict(pc=hex(pc), stack=stack))
    return dict(kind="trace" if trace else "export-check", buildId=expected,
                apkVerified=bool(apk), frames=records)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tools", required=True, type=Path, help="NDK 的 LLVM bin 目录")
    parser.add_argument("--symbols", required=True, type=Path, help="对应构建的未剥离 libtouch_core.so")
    parser.add_argument("--apk", type=Path, help="校验 APK 中的 Rust 库")
    parser.add_argument("--trace", type=Path, help="含 BuildId 的 Android tombstone 文本")
    args = parser.parse_args()
    print(json.dumps(report(args.tools, args.symbols, args.apk, args.trace), ensure_ascii=False, indent=2))
