"""用临时合成记录测试受控入口汇总，不启动真机或写入验收档案。"""
import hashlib
import json
import tempfile
import unittest
from pathlib import Path

import triggers


class TriggerEvidenceTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.out = Path(temp.name)
        self.rows = [dict(kind="env", model="sample")]
        for i, (route, key) in enumerate(zip(triggers.ROUTES, "aabcddef")):
            self.rows.append(dict(kind="trigger", task=key, route=route, steps=1,
                                  path="RUST_VM" if i < 2 else "JAVA_FALLBACK"))
        self.rows.append(dict(kind="triggerFinish", routes=8, native=2, fallback=6, alarmReschedules=1,
                              fixturesRemoved=6, handles=0))

    def write(self):
        blob = b"\n".join(json.dumps(row).encode() for row in self.rows)
        (self.out / "triggers.jsonl").write_bytes(blob)
        env = dict(fixture="R15-triggers", model="sample", serial="test", revision="synthetic",
                   flags=["-e", "suite", "triggers", "-e", "class", "top.bogey.touch_tool.service.TriggerDeviceTest"],
                   sha256=hashlib.sha256(blob).hexdigest())
        triggers.r0.write_json(self.out / "triggers-env.json", env)

    def test_complete_and_damaged(self):
        self.write()
        triggers.report(self.out)
        (self.out / "triggers.jsonl").write_bytes(b"broken")
        with self.assertRaisesRegex(ValueError, "摘要"):
            triggers.report(self.out)

    def test_must_reject_wrong_route_steps_and_missing_cleanup(self):
        for index, field, value in ((2, "steps", 3), (1, "path", "JAVA"), (-1, "handles", 1),
                                    (3, "task", "a"), (5, "route", "bad"), (-1, "fixturesRemoved", 0)):
            old = self.rows[index][field]
            self.rows[index][field] = value
            self.write()
            with self.assertRaises(ValueError):
                triggers.report(self.out)
            self.rows[index][field] = old


if __name__ == "__main__":
    unittest.main()
