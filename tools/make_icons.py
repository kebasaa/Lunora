"""Generate the adaptive launcher icon layers from img/logo.png (run from repo root)."""
from PIL import Image
import os

SRC = "img/logo.png"
RES = "app/src/main/res"
DENS = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}

logo = Image.open(SRC).convert("RGBA")
# Interior of the logo's rounded square (inside the corner radius).
inner = logo.crop((230, 230, 1025, 1025))
bg = logo.getpixel((300, 300))[:3]
print("background", "#%02X%02X%02X" % bg)

for name, f in DENS.items():
    size = int(108 * f)
    content = int(90 * f)  # interior fills 90 of 108 dp; the mask shows the central 72 dp
    canvas = Image.new("RGBA", (size, size), bg + (255,))
    off = (size - content) // 2
    canvas.paste(inner.resize((content, content), Image.LANCZOS), (off, off))
    d = f"{RES}/mipmap-{name}"
    os.makedirs(d, exist_ok=True)
    canvas.save(f"{d}/ic_launcher_foreground.png", optimize=True)
    # Legacy/fallback square icon, also used in-app.
    legacy = logo.crop((195, 195, 1060, 1060)).resize((int(48 * f),) * 2, Image.LANCZOS)
    legacy.save(f"{d}/ic_launcher_legacy.png", optimize=True)
