"""R9 仅在专用 .r0 真机测试包中交错运行原始 Java、优化 Java 与同算法双内核。"""
import argparse
import csv
import gzip
import hashlib
import json
import subprocess
import tempfile
import time
from pathlib import Path

import r0

ROOT = Path(__file__).resolve().parents[2]
TEMP = Path(tempfile.gettempdir())
R9 = ROOT / "build/rust/r9"
M = 1_000_000
MATRIX = {1:[M,10*M],2:[M,10*M],3:[M],4:[M],5:[M],6:[M],7:[M],8:[10_000,100_000],
          9:[10_000,100_000],10:[32,1024,65536],11:[1000,3000,10000],12:[100_000,M],
          13:[1024,65536,1048576,10485760],14:[M],15:[1,2,4,8]}
MODES = "ABJC"
ORDER = ["ABX", "BXA", "XAB", "AXB"]


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def expected(modes, round_id):
    return {(mode, op, n, round_id) for mode in modes for op in MATRIX for n in MATRIX[op]}


def collect(args):
    """切换 APK 前校验档案，已完成的子组只在摘要与构建均相同的情况下复用。"""
    if not args.serial or args.serial.startswith("emulator-"):
        raise ValueError("请指定真机 serial")
    adb = ["adb","-s",args.serial]
    if subprocess.check_output(adb+["shell","getprop","ro.kernel.qemu"]).strip() == b"1":
        raise ValueError("拒绝模拟器")
    out = args.out
    out.mkdir(parents=True,exist_ok=True)
    soak = args.suite == "soak"
    apps = dict(A=args.a,B=args.b,X=args.app)
    files = dict(test=args.test,**({"X":args.app} if soak else apps))
    key = args.suite + "-env.json"
    meta = dict(serial=args.serial, sha256={k:sha(v) for k,v in files.items()},
                order=["X"] if soak else ORDER, suite=args.suite)
    path = out / key
    if path.exists():
        if json.loads(path.read_text("utf8")) != meta:
            raise ValueError("同一目录存在不同构建或设备，请更换 --out")
    else:
        r0.write_json(path,meta)
    for i,order in enumerate(meta["order"]):
        for mode in order:
            group = "soak" if soak else f"{i}-{mode}"
            target = out / (group+".jsonl.gz")
            if target.exists() and (out/(group+".sha256")).read_text().strip()==sha(target):
                print(group,"已采集",flush=True)
                continue
            print(group,"安装测试构建",flush=True)
            for apk in (apps[mode],args.test):
                subprocess.run(adb+["install","-r",str(apk)],check=True)
            time.sleep(3)
            test = "ObjectBenchTest#objectMatrix" if mode!="X" else "CompactBenchTest#" + ("soak" if soak else "compare")
            cmd = adb+["shell","am","instrument","-w","-r","-e","suite","r9",
                       "-e","mode",mode,"-e","round",str(i),"-e","class",
                       "top.bogey.touch_tool.runtime.nativecore."+test,r0.RUNNER]
            log,partial = out/(group+".log"),out/(group+".partial")
            ok=False
            with subprocess.Popen(cmd,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,
                                  encoding="utf8",errors="replace") as proc, log.open("w",encoding="utf8") as fp,partial.open("w",encoding="utf8",newline="\n") as raw:
                for line in proc.stdout:
                    if line.startswith("INSTRUMENTATION_STATUS: r0="):
                        row=json.loads(line.split("=",1)[1])
                        print(json.dumps(row,ensure_ascii=False,separators=(",",":")),file=raw,flush=True)
                        print(group,row.get("case",row.get("op")),row.get("seconds",row.get("n")),flush=True)
                    else:
                        print(line.rstrip(),file=fp,flush=True)
                        if line.strip()=="OK (1 test)": ok=True
                if proc.wait() or not ok or not partial.stat().st_size:
                    raise ValueError("采集失败，保留诊断 " + str(log))
            target.write_bytes(gzip.compress(partial.read_bytes(),mtime=0))
            (out/(group+".sha256")).write_text(sha(target)+"\n",encoding="ascii")
            time.sleep(3)


def data(folder,group):
    p=folder/(group+".jsonl.gz")
    if sha(p)!=(folder/(group+".sha256")).read_text().strip():
        raise ValueError("采样摘要损坏")
    info,*rows=map(json.loads,gzip.decompress(p.read_bytes()).splitlines())
    if info["kind"]!="env" or any(r["kind"]!="r9" for r in rows):
        raise ValueError("数据类型错误")
    return info,rows

def summary(rows):
    """首次、预热之后的三个样本分列。样本少时最近秩 P95、P99 会重合。"""
    result={}
    for field in ("ns","kernelNs","jniNs","encodeNs","decodeNs","nativeAllocBytes",
                  "delta_alloc","delta_gc","delta_gcMs","delta_cpuMs","frequencyKHz"):
        result[field]=r0.quantiles(r[field] for r in rows)
    for field in ("pssKiB","nativeBytes","javaBytes","tempTenthsC","thermal"):
        result[field]=r0.quantiles(r["resources"][field] for r in rows)
    return result


def reduction(a,b):
    return None if not a else round(100*(1-b/a),3)


def check_meta(flags,soak):
    """避免不同构建、工作量和采样顺序混入正式验收。"""
    expected={"X","test"} if soak else {"A","B","X","test"}
    if (not flags["serial"] or flags["serial"].startswith("emulator-") or set(flags["sha256"])!=expected
        or flags["suite"]!=("soak" if soak else "short") or flags["order"]!=(["X"] if soak else ORDER)
        or any(len(h)!=64 or set(h)-set("0123456789abcdef") for h in flags["sha256"].values())):
        raise ValueError("安装记录不完整或顺序错误")


def report(folder,require_soak=False):
    """先校验所有模式、工作量、摘要和设备，再计算同算法差异。"""
    collected={}
    info={}
    init=[]
    flags=json.loads((folder/"short-env.json").read_text())
    check_meta(flags,False)
    if require_soak and not (folder/"soak.jsonl.gz").exists():
        raise ValueError("正式验收缺少 30 分钟混合计算")
    last_time=0
    for i,order in enumerate(ORDER):
        for mode in order:
            name=f"{i}-{mode}"
            env,rows=data(folder,name)
            if mode in info and env!=info[mode]: raise ValueError("构建环境不一致 "+name)
            info[mode]=env
            if mode=="X":
                first=rows.pop(0)
                if first.get("case")!="init" or first["invalid"]!=4 or first["live"]!=0:
                    raise ValueError("自检失败 "+name)
                init.append(first["initNs"])
            modes=("JC" if not i%2 else "CJ") if mode=="X" else mode
            wanted=expected(modes,i)
            sequence=[(m,op,n) for op,counts in MATRIX.items() for n in counts for m in modes]
            if [(r["mode"],r["op"],r["n"]) for r in rows]!=sequence:
                raise ValueError("样本顺序不符 "+name)
            if any(r["uptime"]<=last_time for r in rows):
                raise ValueError("设备时间回退 "+name)
            last_time=rows[-1]["uptime"]
            for r in rows:
                k=(r["mode"],r["op"],r["n"],r["round"])
                if k not in wanted or r["ns"]<=0 or r["nativeAllocBytes"]<0:
                    raise ValueError("异常样本 "+str(k))
                if r["mode"]=="C":
                    if r["jniNs"]<=0 or r["jniNs"]<r["kernelNs"]:
                        raise ValueError("JNI 计时缺失")
                    if r["op"]==13 and min(r["encodeNs"],r["decodeNs"])<=0:
                        raise ValueError("传输计时缺失")
                if (r["mode"]!="C" or r["op"]!=13) and r["kernelNs"]<=0:
                    raise ValueError("计算计时缺失")
                wanted.remove(k)
                collected[k]=r
            if wanted: raise ValueError("缺样本 "+str(wanted))
    for field in ("model","api","abi","density","heapLimit"):
        if len({v[field] for v in info.values()})!=1: raise ValueError("设备不一致 "+field)
    table=[]
    raw={}
    for op,counts in MATRIX.items():
        for n in counts:
            key=f"N{op:02}/{n}"
            hashes={collected[m,op,n,i]["result"] for m in MODES for i in range(4)}
            if len(hashes)!=1: raise ValueError("跨实现或轮次结果不一致 "+key)
            entry={"case":key,"result":hashes.pop()}
            raw[key]={}
            for m in MODES:
                runs=[collected[m,op,n,i] for i in range(4)]
                stats=summary(runs[1:])
                raw[key][m]=dict(firstNs=runs[0]["ns"],warm=stats)
                entry[m+"_first"]=runs[0]["ns"]
                for metric in ("ns","kernelNs","jniNs","encodeNs","decodeNs","delta_alloc","delta_cpuMs","nativeAllocBytes","delta_gc"):
                    entry[m+"_"+metric]=stats[metric].get("p50")
                entry[m+"_pssKiB"]=stats["pssKiB"]["max"]
            total=reduction(entry["J_ns"],entry["C_ns"])
            kernel=None if op==13 else reduction(entry["J_kernelNs"],entry["C_kernelNs"])
            warm=[collected["C",op,n,i] for i in range(1,4)]
            jni=r0.quantiles(100*r["jniNs"]/r["ns"] for r in warm)["p50"]
            transit=None if op==15 else r0.quantiles(100*(r["jniNs"]-r["kernelNs"])/r["ns"] for r in warm)["p50"]
            entry.update(totalPct=total,kernelPct=kernel,C_jniPct=round(jni,3),
                         C_jniOutsideKernelPct=None if transit is None else round(transit,3),
                         fasterRounds=sum(collected["C",op,n,i]["ns"]<collected["J",op,n,i]["ns"] for i in range(1,4)))
            table.append(entry)
            print(key,total,kernel,entry["fasterRounds"])
    with (folder/"summary.csv").open("w",newline="",encoding="utf8") as fp:
        writer=csv.DictWriter(fp,fieldnames=list(table[0]),lineterminator="\n")
        writer.writeheader()
        writer.writerows(table)
    resources={}
    for mode in MODES:
        sample=[v for k,v in collected.items() if k[0]==mode]
        totals={key:sum(row[key] for row in sample) for key in
                ("delta_alloc","delta_gc","delta_gcMs","delta_cpuMs","nativeAllocBytes")}
        for key in ("pssKiB","nativeBytes","javaBytes","tempTenthsC","thermal"):
            totals[key]=r0.quantiles(row["resources"][key] for row in sample)
        totals["frequencyKHz"]=r0.quantiles(row["frequencyKHz"] for row in sample)
        resources[mode]=totals
    result=dict(env=info,rows=len(collected),initNs=init,measurements=raw,resources=resources)
    if (folder/"soak.jsonl.gz").is_file():
        meta=json.loads((folder/"soak-env.json").read_text())
        check_meta(meta,True)
        if meta["serial"]!=flags["serial"] or any(meta["sha256"][k]!=flags["sha256"][k] for k in ("test","X")):
            raise ValueError("长测使用了不同设备或安装包")
        env,batches=data(folder,"soak")
        first=batches.pop(0)
        if env!=info["X"] or first["live"] or first["invalid"]!=4 or len(batches)!=30:
            raise ValueError("缺少混合计算样本")
        for i,r in enumerate(batches,1):
            if (r["case"]!="soak" or r["seconds"]!=60*i or r["elapsedMs"]<i*60_000
                or r["result"]!=collected["C",14,M,0]["result"] or r["pairs"]<=0 or r["live"]
                or not 0<r["cKernel"]<=r["cNs"] or not 0<r["jKernel"]<=r["jNs"]
                or r["resources"]["elapsedMs"]<=r["before"]["elapsedMs"]
                or (i>1 and r["before"]["elapsedMs"]<batches[i-2]["resources"]["elapsedMs"])):
                raise ValueError("长测结果或资源错误 "+str(i))
        soak={"pairs":sum(r["pairs"] for r in batches),"elapsedMs":batches[-1]["elapsedMs"]}
        for label,subset in (("first5",batches[:5]),("last5",batches[-5:]),("all",batches)):
            desc={}
            for field in ("jNs","cNs","jKernel","cKernel"):
                desc[field]=r0.quantiles(r[field]/r["pairs"] for r in subset)
            for field in ("pssKiB","nativeBytes","javaBytes","tempTenthsC","thermal","threads"):
                desc[field]=r0.quantiles(r["resources"][field] for r in subset)
            desc["frequencyKHz"]=r0.quantiles(r["frequencyKHz"] for r in subset)
            for field in ("alloc","gc","gcMs","cpuMs"):
                desc[field]=sum(r["resources"][field]-r["before"][field] for r in subset)
            soak[label]=desc
        result["soak"]=soak
        print("30 min",soak["pairs"],"pairs")
    r0.write_json(folder/"summary.json",result)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("suite",choices=["short","soak","report"])
    parser.add_argument("-s","--serial")
    parser.add_argument("--out",type=Path,required=True)
    parser.add_argument("--a",type=Path,default=TEMP/"tt-r0-653ac81a/app/build/outputs/apk/release/app-release.apk")
    parser.add_argument("--b",type=Path,default=TEMP/"tt-r2-41183d31/app/build/outputs/apk/release/app-release.apk")
    parser.add_argument("--app",type=Path,default=R9/"app.apk")
    parser.add_argument("--test",type=Path,default=R9/"test.apk")
    parser.add_argument("--require-soak",action="store_true",help="强制检查 30 分钟连续混合计算")
    options=parser.parse_args()
    if options.suite=="report":
        report(options.out,options.require_soak)
    else:
        collect(options)
