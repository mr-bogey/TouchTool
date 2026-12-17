"""R15 离线校验。"""
import tempfile
import unittest
from pathlib import Path

import r15
import r15_matrix


class ReleaseReportTest(unittest.TestCase):
    def test_frame_duration_and_signed_delta(self):
        sample = dict(round=0, case="T09", expected=1, actual=1, ns=1,
                      before=dict(pssKiB=15), resources=dict(pssKiB=7))
        for motion in r15.MOTIONS:
            sample[motion + "FramesNs"] = [8300000, 8333333, 12000000, 16700000]
        result = r15.window([sample, dict(sample, round=-1), dict(sample, error="failed")], 120)
        self.assertEqual(1, result["samples"])
        self.assertEqual(-8, result["pssKiB"]["p50"])
        pan = result["frames"]["pan"]
        self.assertEqual(3, pan["8.3ms"]["count"])
        self.assertEqual(2, pan["framePeriod"]["count"])
        self.assertEqual(1, pan["12ms"]["count"])
        self.assertEqual(0, pan["16.7ms"]["count"])
        with self.assertRaises(ValueError):
            r15.window([dict(sample, zoomFramesNs=[])], 120)
        with self.assertRaises(ValueError):
            r15.window([sample], 0)

    def test_require_execution_path(self):
        env = dict(group="D", canvas=False, rustEnabled=True)
        sample = dict(env, case="T13", n=1000, engine="rust", nativeRuns=1, nativeErrors=0)
        r15_matrix.verify("D", "runtime", env, [sample])
        for override in (dict(nativeRuns=0), dict(group="C"), dict(nativeErrors=1), dict(canvas=True)):
            with self.assertRaises(ValueError):
                r15_matrix.verify("D", "runtime", env, [dict(sample, **override)])
        with self.assertRaises(ValueError):
            r15_matrix.verify("B", "runtime", env, [sample])

    def test_independent_packages(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for name in ("A", "B", "candidate"):
                path = root / name
                path.mkdir()
                (path / "test.apk").write_bytes(b"test")
                (path / "app.apk").write_bytes(name.encode())
            r15_matrix.packages(root)
            (root / "candidate" / "app.apk").write_bytes(b"A")
            with self.assertRaises(ValueError):
                r15_matrix.packages(root)
