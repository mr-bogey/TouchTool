"""只用合成协议样本核对 R15 采集器，不生成验收证据。"""
import gzip
import hashlib
import json
import tempfile
import unittest
from pathlib import Path

import engine_soak as runner


class SoakReportTest(unittest.TestCase):
    def packet(self, folder, phase="math", fault=None, smoke=True):
        name = ("smoke-" if smoke else "") + phase
        duration, period = (10, 5) if smoke else (runner.DURATION[phase], 60)
        rows = [{"kind": "env", "model": "test"}]
        for stamp in range(0, duration + 1, period):
            stats = dict.fromkeys(runner.COUNTERS + runner.GAUGES, 0)
            branches = 14 * (stamp // 3) + (0, 2, 6)[stamp % 3] if phase == "parallel" else 0
            steps = stamp + branches if branches else stamp * (1000 if phase == "display" else 2049)
            stats.update(nativeRuns=stamp + branches, jniCalls=stamp * 10, jniNs=stamp * 200, steps=steps, handles=1)
            rows.append(dict(kind="soak", phase=phase, elapsedMs=stamp * 1000, targetSec=stamp,
                             work=period if stamp else 0, cycles=stamp, n=1024, terms=0 if phase == "variables" else 16,
                             frames=stamp, branches=branches, resources=stats, bitmapBytes=1024,
                             visionNs=stamp * 8, activeNs=stamp * 25, frameVersion=stamp,
                             displayId=10, channel="androidPrivate"))
        rows.append(dict(kind="finish", phase=phase, resources=dict(stats, handles=0)))
        if fault:
            fault(rows)
        blob = gzip.compress("\n".join(map(json.dumps, rows)).encode())
        (folder / (name + ".jsonl.gz")).write_bytes(blob)
        runner.r0.write_json(folder / (name + "-env.json"),
                             dict(serial="test", apk={runner.r0.PKG: "a" * 64, runner.r0.PKG + ".test": "b" * 64},
                                  phase=phase, period=period, duration=duration, smoke=smoke,
                                  sha256=hashlib.sha256(blob).hexdigest()))
        return name

    def test_each_phase(self):
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp)
            for phase in runner.DURATION:
                name = self.packet(folder, phase)
                result, events, _ = runner.validate(folder, name)
                self.assertEqual(result["totals"]["work"], 10)
                self.assertEqual([row["rate"] for row in events], [1, 1])
            runner.report(folder)
            self.assertEqual(len(json.loads((folder / "soak.json").read_text())), 5)

            with self.assertRaises(ValueError):
                runner.report(folder, require_all=True)

    def test_full_schedule_requires_every_phase(self):
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp)
            for phase in runner.DURATION:
                self.packet(folder, phase, smoke=False)
            runner.report(folder, require_all=True)
            data = json.loads((folder / "soak.json").read_text())
            self.assertEqual(sum(r["seconds"] for r in data.values()), 7 * 3600)
            self.assertEqual(len((folder / "soak.csv").read_text().splitlines()), 421)
            (folder / "display.jsonl.gz").unlink()
            with self.assertRaises(ValueError):
                runner.report(folder, require_all=True)

    def test_rejects_wrong_workloads_and_metadata(self):
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp)
            for phase, fault in (
                ("math", lambda rows: rows[2].update(terms=0)),
                ("math", lambda rows: rows[1].update(elapsedMs=1)),
                ("math", lambda rows: rows[-1]["resources"].update(errors=1)),
                ("variables", lambda rows: rows[2].update(n=1)),
                ("vision", lambda rows: rows[2].update(visionNs=0)),
                ("parallel", lambda rows: rows[2].update(branches=10)),
                ("display", lambda rows: rows[2].update(displayId=42)),
                ("display", lambda rows: rows[2].update(frames=3)),
            ):
                with self.assertRaises(ValueError):
                    runner.validate(folder, self.packet(folder, phase, fault))

    def test_invalid_counter_coverage_and_sha(self):
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp)
            for fault in (lambda rows: rows[1].update(work=1), lambda rows: rows.pop(2),
                          lambda rows: rows[2]["resources"].update(fallbacks=1),
                          lambda rows: rows[2]["resources"].update(steps=0),
                          lambda rows: rows[-1]["resources"].update(handles=1)):
                with self.assertRaises(ValueError):
                    runner.validate(folder, self.packet(folder, fault=fault))
            name = self.packet(folder)
            (folder / (name + ".jsonl.gz")).write_bytes(b"bad")
            with self.assertRaises(ValueError):
                runner.validate(folder, name)


if __name__ == "__main__":
    unittest.main()
