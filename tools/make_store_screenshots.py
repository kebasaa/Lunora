"""Prepare phone screenshots for the Play Store: cut off the phone's own bars and drop hidden information.

    uv run --no-project --with pillow python tools/make_store_screenshots.py alarm.png journal.png ...

Give the files in the order for the store. The bars are cut at the heights of a 1080 x 2520 phone; for another phone, pass
--top and --bottom (rows of pixels to remove).
"""
import argparse
from pathlib import Path

from PIL import Image

p = argparse.ArgumentParser()
p.add_argument("files", nargs="+")
p.add_argument("--top", type=int, default=72)
p.add_argument("--bottom", type=int, default=120)
p.add_argument("--out", default="docs/play-store/screenshots")
a = p.parse_args()
out = Path(a.out)
out.mkdir(parents=True, exist_ok=True)
for n, f in enumerate(a.files, 1):
    src = Image.open(f).convert("RGB")
    w, h = src.size
    cut = src.crop((0, a.top, w, h - a.bottom))
    new = Image.frombytes("RGB", cut.size, cut.tobytes())  # without EXIF
    ratio = max(new.size) / min(new.size)
    assert ratio <= 2.3, f"{f}: too tall, {ratio:.2f} times the width"
    new.save(out / f"{n}.png", optimize=True)
    print(out / f"{n}.png", new.size, f"{ratio:.2f}", (out / f"{n}.png").stat().st_size // 1024, "KB")
