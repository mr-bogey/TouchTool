"""R15 文件、交错等待、前后台汇总器的离线合成回归。"""
import hashlib
import json
import tempfile
import unittest
from pathlib import Path

import engine_accept as report


class AcceptanceTest(unittest.TestCase):
    def setUp(self):
        self.archive = [dict(kind="archive", roots=2, copies=2, plainBytes=400, encryptedBytes=430)]
        self.archive.extend(dict(kind="edit", path=path, oldMs=4, newMs=11, steps=3)
                            for path in ("JAVA", "RUST_VM"))
        self.switches = [dict(kind="switch", cycle=i + 1, steps=1000, path="RUST_VM", handles=1,
                              backgroundMs=200, foregroundMs=300, sameActivity=True,
                              resources=dict(pssKiB=2000, nativeBytes=100, javaBytes=100, threads=9, thermal=0))
                         for i in range(100)]
        self.waits = []
        for i in range(4):
            for side in range(2):
                rust = (i + side) % 2
                self.waits.append(dict(kind="wait", path="RUST_VM" if rust else "JAVA", round=i, wallNs=1000,
                                       network=True, steps=3, copyStepNs=200, sleepNs=700, pixelCopyNs=100))
                self.waits.append(dict(kind="network", path="JAVA_FALLBACK" if rust else "JAVA", round=i,
                                       wallNs=1100, steps=1, peerNs=900, awaitNs=950))

    def test_full_and_partial(self):
        with tempfile.TemporaryDirectory() as d:
            folder = Path(d)
            for case, rows in zip(report.CASES, (self.archive, self.waits, self.switches)):
                batch = [dict(kind="env", model="test")] + rows + [dict(kind="release", handles=0)]
                blob = b"\n".join(json.dumps(row).encode() for row in batch)
                (folder / (case + ".jsonl")).write_bytes(blob)
                report.r0.write_json(folder / (case + "-env.json"), dict(serial="synthetic", revision="test",
                    fixture="R15-engine", smoke=False, model="test", sha256=hashlib.sha256(blob).hexdigest(),
                    flags=["-e", "suite", case, "-e", "class", "top.bogey.touch_tool." + report.CLASS + "#" + case,
                           "-e", "rounds", str(report.CASES[case])]))
            report.report(folder, True)
            summary = json.loads((folder / "acceptance.json").read_text("utf8"))
            self.assertEqual(summary["cases"]["switches"]["rounds"], 100)
            self.assertEqual(summary["cases"]["waits"]["groups"]["wait-RUST_VM"]["remainderNs"]["p50"], 100)
            (folder / "switches.jsonl").unlink()
            with self.assertRaisesRegex(ValueError, "正式"):
                report.report(folder, True)

    def test_wrong_revision_visibility(self):
        self.archive[1]["oldMs"] = 11
        with self.assertRaisesRegex(ValueError, "串扰"):
            report.persistence(self.archive)

    def test_duplicate_foreground_or_failed_wait(self):
        self.switches[40]["cycle"] = 40
        with self.assertRaisesRegex(ValueError, "错误"):
            report.switches(self.switches, 100)
        self.waits[2]["wallNs"] = 20
        with self.assertRaisesRegex(ValueError, "区间重叠"):
            report.waits(self.waits, 4)
        with self.assertRaisesRegex(ValueError, "次序"):
            report.waits(self.waits[1:], 4)


if __name__ == "__main__":
    unittest.main()
