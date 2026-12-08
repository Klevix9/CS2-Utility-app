"""Renders the web app icons from the Android launcher icon's shapes (a throw arc landing in a crosshair).

python tools/web_icons.py  ->  web/src/jsMain/resources/icons/*.png
"""
from pathlib import Path
from PIL import Image, ImageDraw

OUT = Path(__file__).resolve().parent.parent / "web/src/jsMain/resources/icons"
BG, AMBER, LIGHT = "#1A1815", "#F0B54A", "#ECE6DD"
SS = 4  # supersampling for smooth edges


def render(size: int, view: float) -> Image.Image:
    """view = how many of the 108 vector units fit across the icon (108 = full adaptive canvas)."""
    big = size * SS
    k = big / view
    off = (108 - view) / 2

    def p(x, y):
        return ((x - off) * k, (y - off) * k)

    img = Image.new("RGB", (big, big), BG)
    d = ImageDraw.Draw(img)
    # Throw arc: quadratic bezier (30,72) -> ctrl (42,28) -> (66,48).
    pts = []
    for i in range(65):
        t = i / 64
        x = (1 - t) ** 2 * 30 + 2 * (1 - t) * t * 42 + t * t * 66
        y = (1 - t) ** 2 * 72 + 2 * (1 - t) * t * 28 + t * t * 48
        pts.append(p(x, y))
    d.line(pts, fill=AMBER, width=round(4 * k), joint="curve")
    for end in (pts[0], pts[-1]):  # round caps
        r = 2 * k
        d.ellipse([end[0] - r, end[1] - r, end[0] + r, end[1] + r], fill=AMBER)
    cx, cy = p(30, 72)
    d.ellipse([cx - 5 * k, cy - 5 * k, cx + 5 * k, cy + 5 * k], fill=AMBER)
    # Crosshair.
    ox, oy = p(68, 54)
    d.ellipse([ox - 12 * k, oy - 12 * k, ox + 12 * k, oy + 12 * k], outline=LIGHT, width=round(3.5 * k))
    for a, b in [((68, 36), (68, 44)), ((68, 64), (68, 72)), ((50, 54), (58, 54)), ((78, 54), (86, 54))]:
        d.line([p(*a), p(*b)], fill=LIGHT, width=round(3 * k))
    return img.resize((size, size), Image.LANCZOS)


OUT.mkdir(parents=True, exist_ok=True)
render(192, 76).save(OUT / "icon-192.png")
render(512, 76).save(OUT / "icon-512.png")
render(180, 76).save(OUT / "apple-touch-icon.png")  # iOS rounds the corners itself
render(512, 108).save(OUT / "icon-maskable-512.png")  # keeps the art inside the maskable safe zone
print("wrote", sorted(f.name for f in OUT.iterdir()))
