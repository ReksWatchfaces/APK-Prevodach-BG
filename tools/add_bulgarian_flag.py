#!/usr/bin/env python3
"""Overlay a Bulgarian flag badge on the original Android launcher icon."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter
import sys

root = Path(sys.argv[1])
candidates = []
for folder in ("mipmap-*", "drawable*"):
    for directory in (root / "res").glob(folder):
        if not directory.is_dir():
            continue
        for pattern in ("*.png", "*.webp"):
            for path in directory.glob(pattern):
                name = path.stem.lower()
                if name.startswith("ic_launcher") or name in {"app_icon", "app_icon_round", "app_icon_foreground", "launcher_icon"}:
                    candidates.append(path)

changed = 0
for path in dict.fromkeys(candidates):
    try:
        base = Image.open(path).convert("RGBA")
        width, height = base.size
        if min(width, height) < 48:
            continue
        badge_w = int(min(width, height) * 0.39)
        badge_h = int(badge_w * 0.68)
        margin = max(2, int(min(width, height) * 0.045))
        x1, y1 = width - margin - badge_w, height - margin - badge_h
        x2, y2 = width - margin, height - margin
        radius = max(3, badge_w // 10)
        layer = Image.new("RGBA", base.size, (0, 0, 0, 0))
        shadow = Image.new("RGBA", base.size, (0, 0, 0, 0))
        ImageDraw.Draw(shadow).rounded_rectangle(
            (x1-2, y1+2, x2+2, y2+4), radius=radius+2, fill=(0, 0, 0, 150))
        layer.alpha_composite(shadow.filter(
            ImageFilter.GaussianBlur(max(1, int(min(width, height)*0.012)))))
        draw = ImageDraw.Draw(layer)
        draw.rounded_rectangle((x1-2, y1-2, x2+2, y2+2),
                               radius=radius+2, fill=(255, 255, 255, 255))
        flag = Image.new("RGBA", (badge_w, badge_h), (255, 255, 255, 255))
        fd = ImageDraw.Draw(flag)
        fd.rectangle((0, badge_h//3, badge_w, 2*badge_h//3), fill=(0, 150, 70, 255))
        fd.rectangle((0, 2*badge_h//3, badge_w, badge_h), fill=(214, 38, 46, 255))
        mask = Image.new("L", (badge_w, badge_h), 0)
        ImageDraw.Draw(mask).rounded_rectangle(
            (0, 0, badge_w-1, badge_h-1), radius=radius, fill=255)
        flag.putalpha(mask)
        layer.alpha_composite(flag, (x1, y1))
        base.alpha_composite(layer)
        base.save(path)
        changed += 1
        print("Updated", path)
    except Exception as exc:
        print("Skipped", path, exc)

if changed == 0:
    raise SystemExit("No PNG/WebP launcher icon found; refusing to build an unchanged icon.")
print("Bulgarian flag added to", changed, "launcher image(s).")
