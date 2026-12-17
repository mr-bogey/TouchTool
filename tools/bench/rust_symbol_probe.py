"""R15 真实 ELF 内部地址离线解析。构造的测试行仅用于复核解析器，绝不冒充真机崩溃。"""
import argparse
import hashlib
import json
from pathlib import Path
from tempfile import TemporaryDirectory

import rust_symbols as symbols


SITES = {
    "touch_data::Snapshot::variable": "touch-data/src/lib.rs",
    "touch_compiler::TaskPlan::compile": "touch-compiler/src/lib.rs",
    "touch_runtime::ExecutionContext::advance": "touch-runtime/src/lib.rs",
    "touch_runtime::frames::Frames::control": "touch-runtime/src/frames.rs",
}


def locate(tools, lib):
    """仅接受当前构建中唯一且未内联消失的模块函数，不跨版本复用 PC。"""
    result = {}
    lines = symbols.run(tools, "llvm-nm", "--defined-only", "--demangle", lib)
    for line in lines.splitlines():
        fields = line.split(maxsplit=2)
        if len(fields) != 3 or fields[1].lower() != "t":
            continue
        name = fields[2].rsplit("::h", 1)[0]
        if name not in SITES:
            continue
        if name in result:
            raise ValueError("同名符号不唯一 " + name)
        result[name] = int(fields[0], 16)
    missing = SITES.keys() - result.keys()
    if missing:
        raise ValueError("内部符号不可用，检查符号版本与优化设置 " + str(sorted(missing)))
    return result


def probe(tools, lib, apk):
    """从 ELF 读出四个相对地址，复用 tombstone 解析、APK 交叉校验和行号定位。"""
    entry = symbols.report(tools, lib, apk)
    expected = entry["buildId"]
    pcs = locate(tools, lib)
    lines = [f"#{i:02} pc {pcs[name]:016x} synthetic/{symbols.LIB} (BuildId: {expected})"
             for i, name in enumerate(SITES)]
    with TemporaryDirectory() as folder:
        trace = Path(folder) / "synthetic.txt"
        trace.write_text("\n".join(lines) + "\n", encoding="utf8")
        parsed = symbols.report(tools, lib, apk, trace)
        wrong = ("0" if expected[0] != "0" else "1") + expected[1:]
        trace.write_text(lines[0].replace(expected, wrong), encoding="utf8")
        try:
            symbols.report(tools, lib, apk, trace)
        except ValueError as error:
            if "Build ID" not in str(error):
                raise
        else:
            raise ValueError("错误 Build ID 未被拒绝")
    if parsed["buildId"] != expected or len(parsed["frames"]) != len(SITES):
        raise ValueError("解析结果与 ELF 不符")
    for (name, path), frame in zip(SITES.items(), parsed["frames"]):
        if (frame["pc"] != hex(pcs[name]) or not any(
                item["symbol"].startswith(name) and item["source"].startswith(path + ":")
                for item in frame["stack"])):
            raise ValueError("内部函数或源码映射不匹配 " + name)
    return dict(kind="synthetic-elf-probe", buildId=expected, apkVerified=parsed["apkVerified"],
                apkSha256=hashlib.sha256(apk.read_bytes()).hexdigest(),
                symbolsSha256=hashlib.sha256(lib.read_bytes()).hexdigest(),
                mismatchRejected=True, exports=entry["frames"], synthetic=lines, internal=parsed["frames"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tools", required=True, type=Path)
    parser.add_argument("--symbols", required=True, type=Path)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    args = parser.parse_args()
    report = probe(args.tools, args.symbols, args.apk)
    args.out.write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf8", newline="\n")
    print(report["buildId"], len(report["exports"]), len(report["internal"]), report["mismatchRejected"])
