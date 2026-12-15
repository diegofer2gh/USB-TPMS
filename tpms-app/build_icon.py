import os
import sys
import math

try:
    from PIL import Image, ImageDraw
except ImportError:
    import subprocess
    subprocess.check_call([sys.executable, "-m", "pip", "install", "--quiet", "Pillow"])
    from PIL import Image, ImageDraw

# Palette (matches the app UI)
BG_TOP    = (22, 26, 36, 255)
BG_BOTTOM = (11, 13, 20, 255)
ACCENT    = (74, 144, 255, 255)
GREEN     = (0, 230, 118, 255)
TIRE      = (40, 47, 62, 255)
TIRE_EDGE = (92, 104, 128, 255)


def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(4))


def draw_background(draw, size, round_mask):
    for y in range(size):
        t = y / max(1, size - 1)
        draw.line([(0, y), (size, y)], fill=lerp(BG_TOP, BG_BOTTOM, t))
    if round_mask:
        mask = Image.new("L", (size, size), 0)
        ImageDraw.Draw(mask).ellipse([0, 0, size - 1, size - 1], fill=255)
        return mask
    return None


def draw_tpms_symbol(img, size):
    """A tyre with a pressure gauge in the middle — the standard TPMS icon idea."""
    draw = ImageDraw.Draw(img)
    cx = cy = size / 2

    # Outer tyre ring
    outer = size * 0.34
    inner = size * 0.21
    draw.ellipse([cx - outer, cy - outer, cx + outer, cy + outer], fill=TIRE)
    draw.ellipse([cx - outer, cy - outer, cx + outer, cy + outer], outline=TIRE_EDGE, width=max(2, size // 48))
    # Tread notches around the ring
    notch_len = size * 0.075
    notch_w = max(2, size // 40)
    for i in range(16):
        ang = math.radians(i * 22.5)
        r1 = outer - notch_len
        r2 = outer - notch_w
        draw.line(
            [cx + r1 * math.cos(ang), cy + r1 * math.sin(ang),
             cx + r2 * math.cos(ang), cy + r2 * math.sin(ang)],
            fill=TIRE_EDGE, width=notch_w
        )
    # Hub hole
    draw.ellipse([cx - inner, cy - inner, cx + inner, cy + inner], fill=BG_BOTTOM)

    # Gauge arc (upper half), accent-coloured
    gauge_r = size * 0.155
    bbox = [cx - gauge_r, cy - gauge_r, cx + gauge_r, cy + gauge_r]
    arc_w = max(3, size // 34)
    draw.arc(bbox, start=200, end=340, fill=ACCENT, width=arc_w)
    # Needle pointing up-right (towards "high pressure")
    ang = math.radians(305)
    nl = gauge_r * 0.95
    draw.line(
        [cx, cy, cx + nl * math.cos(ang), cy + nl * math.sin(ang)],
        fill=GREEN, width=max(3, size // 40)
    )
    draw.ellipse([cx - size * 0.022, cy - size * 0.022, cx + size * 0.022, cy + size * 0.022], fill=GREEN)

    # Small warning tick at the bottom (exclamation) to read as a "monitor" icon
    tick_w = max(2, size // 48)
    ty = cy + gauge_r * 0.62
    draw.line([cx, ty, cx, ty + size * 0.045], fill=GREEN, width=tick_w)
    draw.ellipse([cx - tick_w, ty + size * 0.06, cx + tick_w, ty + size * 0.06 + 2 * tick_w], fill=GREEN)


def create_icon(size, is_round=False):
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)

    padding = int(size * 0.04)
    if is_round:
        draw.ellipse([0, 0, size - 1, size - 1], fill=BG_BOTTOM)
        draw_background(draw, size, round_mask=False)
        mask = Image.new("L", (size, size), 0)
        ImageDraw.Draw(mask).ellipse([0, 0, size - 1, size - 1], fill=255)
        img.putalpha(mask)
    else:
        radius = int(size * 0.22)
        # Background rounded square
        bg = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        ImageDraw.Draw(bg).rounded_rectangle([0, 0, size - 1, size - 1], radius=radius, fill=BG_BOTTOM)
        draw_background(ImageDraw.Draw(bg), size, round_mask=False)
        mask = Image.new("L", (size, size), 0)
        ImageDraw.Draw(mask).rounded_rectangle([0, 0, size - 1, size - 1], radius=radius, fill=255)
        bg.putalpha(mask)
        img = bg

    # Draw the symbol slightly smaller than the canvas so it has breathing room
    symbol = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    draw_tpms_symbol(symbol, size)
    img.alpha_composite(symbol)
    return img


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
        # Adaptive-icon foreground/background bitmaps (108dp canvas)
        fg_size = int(size * 108 / 48)
        fg = Image.new("RGBA", (fg_size, fg_size), (0, 0, 0, 0))
        draw_tpms_symbol(fg, fg_size)
        fg.save(os.path.join(out_dir, "ic_launcher_foreground.png"))


if __name__ == "__main__":
    save_icons()
    print("TPMS icons generated successfully!")
