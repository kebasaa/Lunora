"""Make the icon and the feature graphic for Google Play from img/ (run from the repo root).

    uv run --no-project --with pillow --with numpy python tools/make_store_images.py
"""
from PIL import Image, ImageFilter
import numpy as np

OUT = "docs/play-store/"

# Icon: 512x512. Google rounds the corners itself, so the picture has to reach into them: a full square, without transparency.
logo = Image.open("img/logo.png").convert("RGBA").crop((195, 195, 1050, 1060))
side = max(logo.size)
square = Image.new("RGBA", (side, side))
square.paste(logo, ((side - logo.width) // 2, (side - logo.height) // 2))
px = np.asarray(square).astype(float)
solid = px[..., 3] > 250
# The corners get the colour of the nearest edge in the same row.
filled = px[..., :3].copy()
for y in range(side):
    xs = np.flatnonzero(solid[y])
    if len(xs) == 0:
        filled[y] = np.nan
        continue
    a, b = min(xs[0] + 6, xs[-1]), max(xs[-1] - 6, xs[0])
    filled[y, :a] = filled[y, a]
    filled[y, b:] = filled[y, b]
rows = np.flatnonzero(~np.isnan(filled[:, 0, 0]))
filled[:rows[0] + 6] = filled[rows[0] + 6]
filled[rows[-1] - 5:] = filled[rows[-1] - 6]
base = Image.fromarray(filled.astype("uint8"))
# Soften only what was added.
added = Image.fromarray(((~solid) * 255).astype("uint8")).filter(ImageFilter.MaxFilter(13)).filter(ImageFilter.GaussianBlur(5))
base = Image.composite(base.filter(ImageFilter.GaussianBlur(14)), base, added)
base.resize((512, 512), Image.LANCZOS).convert("RGBA").save(OUT + "icon-512.png", optimize=True)

# Feature graphic: 1024x500. The left part of the banner without its small text, and the name a bit lower and larger.
W, H = 1024, 500
banner = Image.open("img/banner.png").convert("RGB").crop((0, 0, round(724 * W / H), 724))
px = np.asarray(banner).astype(float)
name = px[22:232, 548:1440].copy()
# Night sky over everything right of the clock and above the hills, from the rows above and below it.
x0, y0, y1 = 520, 12, 597
t = np.linspace(0, 1, y1 - y0)[:, None, None]


def smooth(row):
    pad = np.pad(row, ((40, 40), (0, 0)), mode="edge")
    return np.stack([np.convolve(pad[:, c], np.ones(81) / 81, "valid") for c in range(3)], 1)


low = px[y1, x0:].copy()
low[:150] = low[150:200].mean(axis=0)  # the lit slope of the hill, which isn't sky
sky = smooth(px[y0, x0:]) * (1 - t) + smooth(low) * t
edge = np.clip(np.arange(sky.shape[1]) / 45, 0, 1)[None, :, None]
px[y0:y1, x0:] = px[y0:y1, x0:] * (1 - edge) + sky * edge
big = np.asarray(Image.fromarray(name.astype("uint8")).resize((round(name.shape[1] * 0.98), round(name.shape[0] * 0.98)), Image.LANCZOS)).astype(float)
# Only what is brighter than the sky, so that no frame shows.
light = np.clip(big - np.percentile(big, 25, axis=(0, 1)) - 3, 0, None)
y, x = 235, 530
px[y:y + big.shape[0], x:x + big.shape[1]] = np.clip(px[y:y + big.shape[0], x:x + big.shape[1]] + light, 0, 255)
Image.fromarray(px.astype("uint8")).resize((W, H), Image.LANCZOS).save(OUT + "feature-graphic.png", optimize=True)

for f in ("icon-512.png", "feature-graphic.png"):
    i = Image.open(OUT + f)
    print(f, i.size, i.mode)
