"""解析器只接收匹配构建的 Rust 帧，禁止把不相关堆栈或绝对地址当成相对 PC。"""
import unittest

import rust_symbols as symbols


class SymbolsTest(unittest.TestCase):
    def setUp(self):
        self.key = "0123456789abcdefabcd" * 2
        self.line = "#00 pc 00000000001234ab /data/app/example/base.apk!lib/arm64-v8a/libtouch_core.so (BuildId: " + self.key + ")"

    def test_filter(self):
        lines = ["irrelevant", self.line.replace("libtouch_core", "libnative"), self.line]
        self.assertEqual(symbols.frames("\n".join(lines), self.key), [0x1234ab])

    def test_reject_other_build_or_missing_pc(self):
        for line in (self.line.replace(self.key, "a" * 40), self.line.split("(BuildId")[0],
                     self.line.replace(" pc ", " address "), self.line.replace("libtouch_core", "libnative")):
            with self.assertRaises(ValueError):
                symbols.frames(line, self.key)


if __name__ == "__main__":
    unittest.main()
