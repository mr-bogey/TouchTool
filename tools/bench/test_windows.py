"""R15 隔离窗口报告的离线拒绝测试，样本仅在临时目录生成。"""
from contextlib import redirect_stdout
import gzip
import hashlib
import io
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import windows


class WindowReportTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.out = Path(temp.name)
        self.meta = dict(fixture="R15-windows", model="fixture", serial="fixture", revision="test",
                         flags=["-e", "suite", "windows", "-e", "class",
                                "top.bogey.touch_tool.utils.float_window_manager.EngineWindowDeviceTest"])
        panel = dict(kind="panel", type=1000, event=1, package=windows.PKG, movedPx=24,
                     clicks=1, paceNs=0, nodeNs=10, eventNs=20, steps=100, nodeSteps=2, detached=True)
        self.rows = [dict(kind="env", model="fixture"),
                     dict(panel, path="JAVA", nodePath="JAVA"),
                     dict(panel, path="RUST_VM", nodePath="JAVA_FALLBACK"),
                     dict(kind="release", handles=0)]

    def write(self):
        data = "\n".join(map(json.dumps, self.rows)).encode()
        (self.out / "windows.jsonl.gz").write_bytes(gzip.compress(data))
        self.meta["sha256"] = hashlib.sha256(data).hexdigest()
        (self.out / "windows-env.json").write_text(json.dumps(self.meta), encoding="utf8")

    def test_digest(self):
        self.write()
        with redirect_stdout(io.StringIO()):
            windows.report(self.out)
        (self.out / "windows.jsonl.gz").write_bytes(gzip.compress(b"[]"))
        with self.assertRaises(ValueError):
            windows.report(self.out)

    def test_reject_bad_routes(self):
        for patch in (dict(package="elsewhere"), dict(type=2038), dict(paceNs=11), dict(clicks=2), dict(steps=0),
                      dict(nodePath="JAVA"), dict(path="JAVA_FALLBACK"), dict(detached=False)):
            with self.subTest(patch=patch):
                saved = self.rows[2]
                self.rows[2] = dict(saved, **patch)
                self.write()
                with self.assertRaises(ValueError):
                    windows.report(self.out)
                self.rows[2] = saved

    def test_release(self):
        self.rows[-1]["handles"] = 1
        self.write()
        with self.assertRaises(ValueError):
            windows.report(self.out)


if __name__ == "__main__":
    unittest.main()
