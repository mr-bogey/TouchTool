"""使用已归档的 R9 原始真机记录进行完整性回归。所有修改都在临时目录。"""
import contextlib
import csv
import gzip
import io
import json
import shutil
import tempfile
import unittest
from pathlib import Path

import r9


class R9EvidenceTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.out = Path(tmp.name)
        self.source = r9.ROOT / "docs/reports/performance/R9"
        for pattern in ("*.jsonl.gz", "*.sha256", "*-env.json"):
            for file in self.source.glob(pattern):
                shutil.copyfile(file, self.out / file.name)

    def report(self):
        with contextlib.redirect_stdout(io.StringIO()):
            r9.report(self.out, require_soak=True)

    def rewrite(self, group, edit):
        """重新计算摘要，确保测试覆盖内容校验。"""
        raw = self.out / (group + ".jsonl.gz")
        rows = list(map(json.loads, gzip.decompress(raw.read_bytes()).splitlines()))
        edit(rows)
        raw.write_bytes(gzip.compress("\n".join(map(json.dumps, rows)).encode(), mtime=0))
        (self.out / (group + ".sha256")).write_text(r9.sha(raw))

    def test_reproduce_summary(self):
        self.report()
        for name in ("summary.json", "summary.csv"):
            self.assertEqual((self.source / name).read_text("utf8"), (self.out / name).read_text("utf8"))
        with (self.out / "summary.csv").open(encoding="utf8") as fp:
            self.assertEqual(len(list(csv.DictReader(fp))), 30)

    def test_reject_broken_hash(self):
        (self.out / "0-X.sha256").write_text("0" * 64)
        with self.assertRaisesRegex(ValueError, "摘要损坏"):
            self.report()

    def test_reject_wrong_order(self):
        self.rewrite("1-X", lambda rows: rows.insert(2, rows.pop(3)))
        with self.assertRaisesRegex(ValueError, "顺序"):
            self.report()

    def test_reject_inconsistent_output(self):
        self.rewrite("2-A", lambda rows: rows[1].update(result="bad"))
        with self.assertRaisesRegex(ValueError, "结果不一致"):
            self.report()

    def test_reject_soak_handle_leak(self):
        self.rewrite("soak", lambda rows: rows[-1].update(live=1))
        with self.assertRaisesRegex(ValueError, "资源错误"):
            self.report()

    def test_reject_short_or_missing_soak(self):
        self.rewrite("soak", lambda rows: rows.pop())
        with self.assertRaisesRegex(ValueError, "缺少混合"):
            self.report()
        (self.out / "soak.jsonl.gz").unlink()
        with self.assertRaisesRegex(ValueError, "缺少 30 分钟"):
            self.report()


if __name__ == "__main__":
    unittest.main()
