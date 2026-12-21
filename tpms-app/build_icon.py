import os
import sys
import math

try:
    from PIL import Image, ImageDraw
except ImportError:
    import subprocess
    subprocess.check_call([sys.executable, "-m", "pip", "install", "--quiet", "Pillow"])
    from PIL import Image, ImageDraw

# Palette (taken from the reference artwork: golden tyre + teal pressure gauge,
# on the dark background the app uses).
BG_TOP    = (28, 29, 34, 255)    # #1C1D22
BG_BOTTOM = (18, 19, 23, 255)    # #121317
GOLD      = (227, 179, 65, 255)  # #E3B341  tyre body
GOLD_DARK = (166, 124, 43, 255)  # #A67C2B  tyre edge / tread
HUB       = (24, 26, 31, 255)    # #181A1F  hub hole
TEAL      = (121, 210, 190, 255) # #79D2BE  gauge
TEAL_DARK = (78, 158, 141, 255)  # #4E9E8D  gauge shadow


def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(4))


def draw_background(draw, size):
    for y in range(size):
        t = y / max(1, size - 1)
        draw.line([(0, y), (size, y)], fill=lerp(BG_TOP, BG_BOTTOM, t))


def draw_tpms_symbol(img, size):
    """Golden tyre with a teal pressure gauge in the middle (TPMS icon)."""
    draw = ImageDraw.Draw(img)
    cx = cy = size / 2

    outer = size * 0.345
    hub_r = size * 0.205
    edge_w = max(2, int(size * 0.028))

    # Tyre body
    draw.ellipse([cx - outer, cy - outer, cx + outer, cy + outer], fill=GOLD)
    # Darker inner sidewall ring, gives the tyre volume
    ring = outer * 0.80
    draw.ellipse([cx - ring, cy - ring, cx + ring, cy + ring], outline=GOLD_DARK, width=edge_w)
    # Tread notches around the outer band
    notch_len = size * 0.072
    notch_w = max(2, int(size * 0.024))
    for i in range(16):
        ang = math.radians(i * 22.5 + 11.25)
        r1 = outer - notch_len
        r2 = outer - notch_w * 0.8
        draw.line(
            [cx + r1 * math.cos(ang), cy + r1 * math.sin(ang),
             cx + r2 * math.cos(ang), cy + r2 * math.sin(ang)],
            fill=GOLD_DARK, width=notch_w
        )
    # Hub hole
    draw.ellipse([cx - hub_r, cy - hub_r, cx + hub_r, cy + hub_r], fill=HUB)

    # Gauge: teal arc across the upper half of the hub
    gauge_r = size * 0.135
    bbox = [cx - gauge_r, cy - gauge_r, cx + gauge_r, cy + gauge_r]
    arc_w = max(3, int(size * 0.030))
    draw.arc(bbox, start=200, end=340, fill=TEAL, width=arc_w)
    # Small tick marks at both ends of the gauge
    for a in (200, 340):
        rad = math.radians(a)
        r1 = gauge_r - arc_w * 0.2
        r2 = gauge_r + arc_w * 0.55
        draw.line(
            [cx + r1 * math.cos(rad), cy + r1 * math.sin(rad),
             cx + r2 * math.cos(rad), cy + r2 * math.sin(rad)],
            fill=TEAL_DARK, width=max(2, int(size * 0.016))
        )
    # Needle pointing up-right
    ang = math.radians(305)
    nl = gauge_r * 0.92
    draw.line(
        [cx, cy, cx + nl * math.cos(ang), cy + nl * math.sin(ang)],
        fill=TEAL, width=max(3, int(size * 0.034))
    )
    # Needle pivot
    pr = size * 0.024
    draw.ellipse([cx - pr, cy - pr, cx + pr, cy + pr], fill=TEAL)


def create_icon(size, is_round=False):
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))

    if is_round:
        bg = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        draw_background(ImageDraw.Draw(bg), size)
        mask = Image.new("L", (size, size), 0)
        ImageDraw.Draw(mask).ellipse([0, 0, size - 1, size - 1], fill=255)
        bg.putalpha(mask)
    else:
        radius = int(size * 0.22)
        bg = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        draw_background(ImageDraw.Draw(bg), size)
        mask = Image.new("L", (size, size), 0)
        ImageDraw.Draw(mask).rounded_rectangle([0, 0, size - 1, size - 1], radius=radius, fill=255)
        bg.putalpha(mask)

    symbol = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    draw_tpms_symbol(symbol, size)
    bg.alpha_composite(symbol)
    return bg


def save_icons():
    base_dir = os.path.join(os.path.dirname(__file__), "app", "src", "main", "res")
    sizes = {
        "mdpi": 48,
        "hdpi": 72,
        "xhdpi": 96,
        "xxhdpi": 144,
        "xxxhdpi": 192,
    }
    for density, size in sizes.items():
        out_dir = os.path.join(base_dir, f"mipmap-{density}")
        os.makedirs(out_dir, exist_ok=True)
        create_icon(size, is_round=False).save(os.path.join(out_dir, "ic_launcher.png"))
        create_icon(size, is_round=True).save(os.path.join(out_dir, "ic_launcher_round.png"))


if __name__ == "__main__":
    save_icons()
    print("TPMS icons generated successfully!")
