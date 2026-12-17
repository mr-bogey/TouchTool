"""R0 离线报告的边界测试，不接触设备。"""
import copy
import gzip
import hashlib
import json
import tempfile
import unittest
from pathlib import Path

import r0


def samples():
    return [dict(kind="runtime", case="T01", n=3000, round=i, ns=999 if i < 0 else i + 1,
                 expected=3000, actual=3000, runNs=100, actions=1000) for i in range(-1, 10)]


def result(rows):
    return {"env": {"runtime": {"model": "K70"}}, "groups": {"T01/3000": r0.group_result(rows)}}


class ReportTest(unittest.TestCase):
    def test_filter_ids(self):
        self.assertEqual({f"T{i:02}" for i in range(1, 16) if i != 12}, r0.SHORT_CASES)

    def test_warmup_and_failure(self):
        rows = samples()
        rows[-1]["actual"] = -1
        rows[-2]["error"] = "Timeout"
        data = r0.group_result(rows)
        self.assertEqual(8, data["passed"])
        self.assertEqual(10, data["total"])
        self.assertEqual(dict(count=8, max=8, p50=4, p95=8, p99=8), data["metrics"]["ns"])
        self.assertEqual(10**10, data["metrics"]["actionsPerSec"]["p50"])
        self.assertFalse(r0.group_result(rows[1:])["complete"])
        rows[3]["round"] = 0
        self.assertFalse(r0.group_result(rows)["complete"])

    def test_failure_history(self):
        rows = samples()
        ok = result(rows)
        rows[1]["error"] = "Timeout"
        old = result(rows)
        rows[2]["error"] = "OOM"
        new = result(rows)
        diff = r0.difference(old, new)["T01/3000"]
        self.assertEqual(["OOM"], diff["newFailures"])
        self.assertEqual(["Timeout"], diff["historical"])
        self.assertNotIn("ns", diff)
        self.assertEqual("resolved", r0.difference(new, ok)["T01/3000"]["state"])
        self.assertEqual("historical_failure", r0.difference(old, old)["T01/3000"]["state"])

    def test_comparison(self):
        a = result(samples())
        b = copy.deepcopy(a)
        m = b["groups"]["T01/3000"]["metrics"]
        m["ns"]["p50"] = 4
        m["actionsPerSec"]["p50"] *= 2
        diff = r0.difference(a, b)["T01/3000"]
        self.assertAlmostEqual(.2, diff["ns"]["p50"]["reduction"])
        self.assertEqual(2, diff["actionsPerSec"]["p50"]["multiple"])
        b["env"]["runtime"]["model"] = "Other"
        self.assertEqual("incompatible", r0.difference(a, b)["T01/3000"]["state"])
        b["groups"].clear()
        self.assertEqual("missing", r0.difference(a, b)["T01/3000"]["state"])

    def test_temperature_only_blocks_timings(self):
        rows = samples()
        for r in rows:
            r["resources"] = {"tempTenthsC": 210}
        a = result(rows)
        for r in rows:
            r["resources"] = {"tempTenthsC": 251}
        d = r0.difference(a, result(rows))["T01/3000"]
        self.assertEqual("incompatible", d["state"])
        self.assertNotIn("ns", d)
        rows[-1]["error"] = "Unexpected result"
        self.assertEqual("new_failure", r0.difference(a, result(rows))["T01/3000"]["state"])

    def test_soak_coverage(self):
        rows = [dict(targetSec=i, cycles=i, sum=i*100, durationMs=i*1000+1) for i in range(0, 28801, 60)]
        self.assertTrue(r0.verify_soak(rows))
        self.assertFalse(r0.verify_soak(rows[:-1]))
        rows[100]["cycles"] -= 4
        rows[100]["sum"] -= 400
        self.assertFalse(r0.verify_soak(rows))

    def test_switch_retention_and_frames(self):
        first = dict(kind="blueprint", case="T14", before=dict(pssKiB=100), panFramesNs=[100, 101])
        last = dict(kind="blueprint", case="T14", before=dict(pssKiB=500), exit=dict(pssKiB=150))
        stats = r0.metrics([first, last])
        self.assertEqual(50, stats["retained_pssKiB"]["max"])
        self.assertEqual(2, stats["panFramesNs"]["count"])

    def test_archive(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp)
            (path / "soak.partial").touch()
            data = b'{"kind":"env"}\n' + b"".join(json.dumps(r).encode() + b"\n" for r in samples())
            (path / "runtime.jsonl.gz").write_bytes(gzip.compress(data, mtime=0))
            env = path / "runtime-env.json"
            r0.write_json(env, {"sha256": hashlib.sha256(data).hexdigest()})
            r0.report(path, path)
            self.assertTrue((path / "summary.csv").is_file())
            self.assertEqual(["soak.partial"], r0.analyze(path)["incomplete"])
            self.assertFalse(r0.analyze(path)["complete"])
            r0.write_json(env, {"sha256": "bad"})
            with self.assertRaises(ValueError):
                r0.analyze(path)


if __name__ == "__main__":
    unittest.main()
