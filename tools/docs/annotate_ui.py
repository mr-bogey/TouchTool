#!/usr/bin/env python3
"""按 docs/ui/annotations.json 给 UI 截图加编号框，输出到 docs/ui/images/。

维护方式：截图原图放 docs/ui/images/src/，在 annotations.json 里登记 crop 与 boxes，
然后运行 python tools/docs/annotate_ui.py。生成的图片带编号，编号图例写在 UI 说明文档里。
"""
import json
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[2]
UI = ROOT / "docs" / "ui"
SRC = UI / "images" / "src"
OUT = UI / "images"


def load_font(size):
    for name in ("msyhbd.ttc", "msyh.ttc", "simhei.ttf", "arialbd.ttf"):
        path = Path("C:/Windows/Fonts") / name
        if path.exists():
            try:
                return ImageFont.truetype(str(path), size)
            except OSError:
                pass
    return ImageFont.load_default()


def draw_number(draw, x, y, n, font):
    r = 25
    draw.ellipse((x - r, y - r, x + r, y + r), fill=(220, 30, 30), outline=(255, 255, 255), width=3)
    text = str(n)
    bbox = draw.textbbox((0, 0), text, font=font)
    tx = x - (bbox[2] - bbox[0]) / 2
    ty = y - (bbox[3] - bbox[1]) / 2 - bbox[1]
    draw.text((tx, ty), text, fill=(255, 255, 255), font=font)


def main():
    raw = json.loads((UI / "annotations.json").read_text(encoding="utf-8"))
    data = raw.get("items", raw) if isinstance(raw, dict) else raw
    check_only = "--check" in sys.argv
    missing = 0
    OUT.mkdir(parents=True, exist_ok=True)
    font = load_font(30)
    for item in data:
        source = SRC / item["source"]
        if not source.exists():
            print(f"missing source: {source}", file=sys.stderr)
            missing += 1
            continue
        if check_only:
            target = OUT / item["out"]
            if not target.exists():
                print(f"missing annotated image: {target}", file=sys.stderr)
                missing += 1
            continue
        image = Image.open(source).convert("RGB")
        crop = item.get("crop")
        if crop:
            x, y, w, h = crop
            image = image.crop((x, y, x + w, y + h))
        draw = ImageDraw.Draw(image)
        for box in item.get("boxes", []):
            x, y, w, h = box["x"], box["y"], box["w"], box["h"]
            draw.rectangle((x, y, x + w, y + h), outline=(220, 30, 30), width=5)
            draw_number(draw, x + 4, y + 4, box["n"], font)
        target = OUT / item["out"]
        image.save(target, optimize=True)
        print(f"{item['out']}: {image.width}x{image.height}")
    if check_only:
        if missing:
            print(f"UI docs check failed: {missing} problem(s)", file=sys.stderr)
            sys.exit(1)
        print("UI docs check passed")


if __name__ == "__main__":
    main()
