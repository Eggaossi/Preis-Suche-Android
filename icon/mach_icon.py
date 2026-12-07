# Icon Preis-Suche (07.12.2026), nach der Icon-Regel in KI_Allgemein.txt:
# eigenes PNG (kein adaptives Icon), abgerundetes Rechteck mit kleinen Ecken, kein Rahmen,
# grosses Motiv, eigene Farbe: Blueprint-Petrol mit leuchtendem Tuerkis.
# Motiv: Preisschild mit Euro-Zeichen, darueber eine Lupe (= Preise suchen).
# Aufruf: python icon/mach_icon.py  -> icon/icon.png (512) + app/src/main/res/mipmap-*/ic_launcher.png
import math
import os
from PIL import Image, ImageDraw, ImageFilter, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
S = 1024
ACC = (64, 224, 208)
HELL = (190, 255, 248)


def verlauf():
    img = Image.new("RGB", (S, S))
    d = ImageDraw.Draw(img)
    for y in range(S):
        t = y / S
        c = (int(14 - 9 * t), int(64 - 36 * t), int(72 - 40 * t))
        d.line([(0, y), (S, y)], fill=c)
    # Raster wie in der App
    g = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    gd = ImageDraw.Draw(g)
    for i in range(0, S, 32):
        gd.line([(i, 0), (i, S)], fill=ACC + (14,), width=2)
        gd.line([(0, i), (S, i)], fill=ACC + (14,), width=2)
    for i in range(0, S, 160):
        gd.line([(i, 0), (i, S)], fill=ACC + (30,), width=3)
        gd.line([(0, i), (S, i)], fill=ACC + (30,), width=3)
    img = img.convert("RGBA")
    img.alpha_composite(g)
    return img


def schild_punkte(cx, cy, w, h, spitze, winkel):
    """Preisschild: Rechteck mit Spitze links, gedreht um winkel (Grad)."""
    pts = [(-w / 2 + spitze, -h / 2), (w / 2, -h / 2), (w / 2, h / 2), (-w / 2 + spitze, h / 2), (-w / 2, 0)]
    a = math.radians(winkel)
    return [(cx + x * math.cos(a) - y * math.sin(a), cy + x * math.sin(a) + y * math.cos(a)) for x, y in pts], a


def font(gr):
    for f in ["/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", "C:/Windows/Fonts/arialbd.ttf"]:
        if os.path.exists(f):
            return ImageFont.truetype(f, gr)
    return ImageFont.load_default()


def motiv():
    m = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(m)
    # Preisschild
    pts, a = schild_punkte(470, 420, 660, 400, 150, -30)
    d.polygon(pts, fill=(9, 70, 76, 255))
    d.line(pts + [pts[0]], fill=ACC + (255,), width=30, joint="curve")
    # Loch
    lx = 470 + (-330 + 95) * math.cos(a)
    ly = 420 + (-330 + 95) * math.sin(a)
    d.ellipse([lx - 32, ly - 32, lx + 32, ly + 32], outline=HELL + (255,), width=16)
    # Euro-Zeichen auf dem Schild
    t = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    td = ImageDraw.Draw(t)
    ex = 470 + 60 * math.cos(a)
    ey = 420 + 60 * math.sin(a)
    td.text((ex, ey), "€", font=font(280), fill=HELL + (255,), anchor="mm")
    t = t.rotate(30, center=(ex, ey), resample=Image.BICUBIC)
    m.alpha_composite(t)
    # Lupe
    cx, cy, r = 700, 700, 150
    d.line([(cx + r * 0.72, cy + r * 0.72), (cx + r * 0.72 + 150, cy + r * 0.72 + 150)], fill=(20, 40, 44, 255), width=92)
    d.line([(cx + r * 0.72, cy + r * 0.72), (cx + r * 0.72 + 150, cy + r * 0.72 + 150)], fill=ACC + (255,), width=64)
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=(160, 255, 245, 70), outline=(20, 40, 44, 255), width=62)
    d.ellipse([cx - r + 8, cy - r + 8, cx + r - 8, cy + r - 8], outline=HELL + (255,), width=40)
    # Glanz in der Linse
    d.arc([cx - r + 55, cy - r + 55, cx + r - 55, cy + r - 55], 200, 255, fill=(255, 255, 255, 200), width=18)
    return m


def main():
    img = verlauf()
    mo = motiv()
    # Leuchten hinter dem Motiv
    glow = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    glow.paste(ACC + (255,), (0, 0), mo.split()[3])
    glow = glow.filter(ImageFilter.GaussianBlur(38))
    glow.putalpha(glow.split()[3].point(lambda v: int(v * 0.75)))
    img.alpha_composite(glow)
    img.alpha_composite(mo)
    out = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    mask = Image.new("L", (S, S), 0)
    ImageDraw.Draw(mask).rounded_rectangle([8, 8, S - 8, S - 8], radius=150, fill=255)
    out.paste(img, (0, 0), mask)
    out.resize((512, 512), Image.LANCZOS).save(os.path.join(HERE, "icon.png"))
    for name, px in [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)]:
        ziel = os.path.join(ROOT, "app", "src", "main", "res", "mipmap-" + name)
        os.makedirs(ziel, exist_ok=True)
        out.resize((px, px), Image.LANCZOS).save(os.path.join(ziel, "ic_launcher.png"))
    print("ok")


if __name__ == "__main__":
    main()
