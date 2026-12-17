"""压测汇总必须区分预热、回退和异常退出，不能用缺失样本计算达标比例。"""
import json
from pathlib import Path
import tempfile
import unittest

from engine_report import compare_chains, read_status, summarize, validate, validate_equivalent, validate_mix
from r0 import group_result


def sample(index, latency):
    return {"kind": "engine", "n": 1000, "case": "T13", "round": index,
            "nativeRuns": 1, "path": "RUST_VM", "steps": 1000, "actual": 1000,
            "sleeps": 1000, "cachedBytes": 512, "hits": int(index >= 0),
            "compiles": int(index < 0), "ns": latency}


class EngineReportTest(unittest.TestCase):
    def test_preheat_and_nearest_rank(self):
        rows = [sample(-1, 99999)] + [sample(i, i + 1) for i in range(100)]
        summary = summarize(rows)
        self.assertEqual({"p50": 50, "p95": 95, "max": 100}, summary["T13/1000"]["ns"])
        self.assertEqual(100, summary["T13/1000"]["rounds"])
        with self.assertRaises(KeyError):
            validate(summary)

    def test_missing_duplicate_or_fallback(self):
        for rows in ([sample(1, 1)], [sample(0, 1), sample(0, 1)], [sample(0, 1) | {"hits": 0}],
                     [sample(0, 1) | {"path": "JAVA_FALLBACK"}], [sample(0, 1) | {"sleeps": 0}]):
            with self.assertRaises(ValueError):
                summarize(rows)

    def test_comparison_rejects_temperature_and_refresh_drift(self):
        header = dict(kind="env", model="x", api=37, abi="arm64", refreshHz=120, heapLimit=1, density=560)
        metadata = dict(serial="a", system="17", size="100", fixture="R0.1")
        rows = [sample(i, 100) | dict(runNs=98, toStackNs=21, executeNs=75, finishNs=4,
                                      resources=dict(thermal=0, tempTenthsC=240),
                                      alloc=30, gc=0, jniNs=3) for i in range(-1, 100)]
        group = group_result([r | dict(kind="runtime", expected=1000, executeNs=150) for r in rows])
        base = {"env": {"runtime": header | metadata}, "groups": {"T13/1000": group}}

        def compare():
            return compare_chains([header] + rows, metadata, base)["T13/1000"]

        self.assertEqual(.03, summarize(rows)["T13/1000"]["nativeTimeRatio"]["p50"])
        self.assertEqual(.5, compare()["executeNs"]["p95"]["reduction"])
        self.assertNotIn("ns", compare())
        header["refreshHz"] = 60
        self.assertEqual("incompatible", compare()["state"])
        header["refreshHz"] = 120
        for row in rows:
            row["resources"]["tempTenthsC"] = 271
        self.assertEqual("incompatible", compare()["state"])
        self.assertNotIn("executeNs", compare())
        del rows[1]["resources"]["thermal"]
        with self.assertRaises(ValueError):
            compare()

    def test_mix_incomplete_or_hot(self):
        rows = [dict(kind="loop", engine=side, case=case, n=10000, round=i,
                     resources=dict(thermal=0, tempTenthsC=280))
                for i in range(-1, 10) for case in ("writes", "mixed") for side in ("java", "rust")]
        validate_mix(rows)
        with self.assertRaises(ValueError):
            validate_mix(rows[:-1])
        for row in rows:
            if row["engine"] == "rust":
                row["resources"]["thermal"] = 1
        with self.assertRaises(ValueError):
            validate_mix(rows)

    def test_startup_measurement_requires_cache_hit_and_valid_allocations(self):
        row = dict(kind="startup", case="T13-start", n=1000, actual=1000, round=0,
                   engine="rust", path="RUST_VM", hits=1, startupAlloc=3, alloc=5)
        self.assertEqual(3, summarize([row])["T13-start/rust/1000"]["startupAlloc"]["p50"])
        for bad in [dict(hits=0), dict(path="JAVA"), dict(startupAlloc=-1), dict(alloc=1)]:
            with self.assertRaises(ValueError):
                summarize([row | bad])

    def test_matched_rounds_and_reuse_path(self):
        sides = ("java", "reuse", "rust")
        rows = []
        for name in ("writes", "reads", "mixed", "batch"):
            for index in range(-1, 12):
                for offset in range(3):
                    side = sides[(index + offset) % 3]
                    rows.append(dict(kind="loop", case=name, round=index, n=10000, actual=10000,
                                     steps=10001 if name == "writes" else 20001, ns=123,
                                     path="RUST_COMPUTE" if side == "rust" else "JAVA", engine=side,
                                     jniCalls=int(side == "rust"), resources=dict(thermal=0, tempTenthsC=270)))
        validate_mix(rows, True)
        self.assertEqual(12, len(summarize(rows)))
        rows[0], rows[1] = rows[1], rows[0]
        with self.assertRaises(ValueError):
            validate_mix(rows, True)
        rows[0]["jniCalls"] = 1
        with self.assertRaises(ValueError):
            summarize(rows)

    def test_equivalent_work_and_drain(self):
        rows = [{"kind": "env"}]
        for n in (10000, 100000):
            for case, paths in (("T02", ("direct", "java", "reuse", "rust", "vm")), ("T03", ("direct", "java", "rust"))):
                for index in range(-1, 15 if case == "T02" else 12):
                    for pos in range(len(paths)):
                        path = paths[(index + pos) % len(paths)]
                        native = int(path in ("vm", "rust"))
                        rows.append(dict(kind="equivalent", case=case, round=index, n=n,
                                         result=n if case == "T02" else n * (n - 1) // 2,
                                         ns=100, drainedNs=110, path=path, jniCalls=native, bytes=native,
                                         steps=n + 1 if path == "rust" else 0, nativeRuns=int(path == "rust"),
                                         javaRuns=int(path in ("java", "reuse")), prepareNs=2, compileNs=1,
                                         resources=dict(thermal=0, tempTenthsC=270)))
        validate_equivalent(rows)
        self.assertEqual(16, len(summarize(rows)))
        for bad in [dict(steps=0), dict(nativeRuns=0), dict(drainedNs=90), dict(result=-1),
                    dict(bytes=0), dict(jniCalls=0), dict(compileNs=3)]:
            index = next(i for i, row in enumerate(rows) if row.get("path") == "rust")
            with self.assertRaises(ValueError):
                summarize(rows[:index] + [rows[index] | bad] + rows[index+1:])
        with self.assertRaises(ValueError):
            validate_equivalent(rows[:-1])
        rows[1], rows[2] = rows[2], rows[1]
        with self.assertRaises(ValueError):
            validate_equivalent(rows)

    def test_windows_progress_and_truncation(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "status.txt"
            row = sample(0, 1)
            data = "INSTRUMENTATION_STATUS: r0=" + json.dumps(row)
            for encoding in ("utf-8", "utf-16"):
                for suffix in ("", "\nFAILURES!!!", "\nProcess crashed."):
                    path.write_text(data + suffix, encoding=encoding)
                    with self.assertRaises(ValueError):
                        read_status(path)
                path.write_text(data + "\nOK (1 test)\n", encoding=encoding)
                self.assertEqual([row], read_status(path))


if __name__ == "__main__":
    unittest.main()
