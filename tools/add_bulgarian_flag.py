#!/usr/bin/env python3
"""Overlay a small Bulgarian tricolour badge on existing Android launcher PNGs."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter
import sys

root = Path(sys.argv[1])
candidates = []
for folder in ("mipmap-*", "drawable*"):
    for path in (root / "res").glob(folder):
        if not path.is_dir():
            continue
        for pattern in ("*.png", "*.webp"):\n            for p in path.glob(pattern):
            name = p.stem.lower()
            if "ic_launcher" in name or name in {"launcher_icon", "app_icon"}:
                candidates.append(p)

seen = set()
changed = 0
for path in candidates:
    if path in seen:
        continue
    seen.add(path)
    try:
        base = Image.open(path).convert("RGBA")
        w, h = base.size
        if min(w, h) < 48:
            continue
        # The badge stays inside the icon safe area and leaves the original art visible.
        bw = int(min(w, h) * 0.39)
        bh = int(bw * 0.68)
        margin = max(2, int(min(w, h) * 0.045))
        x1, y1 = w - margin - bw, h - margin - bh
        x2, y2 = w - margin, h - margin
        layer = Image.new("RGBA", base.size, (0, 0, 0, 0))
        shadow = Image.new("RGBA", base.size, (0, 0, 0, 0))
        sd = ImageDraw.Draw(shadow)
        sd.rounded_rectangle((x1-2, y1+2, x2+2, y2+4), radius=max(3,bw//10), fill=(0,0,0,150))
        shadow = shadow.filter(ImageFilter.GaussianBlur(max(1, int(min(w,h)*0.012))))
        layer.alpha_composite(shadow)
        d = ImageDraw.Draw(layer)
        radius = max(3, bw // 10)
        d.rounded_rectangle((x1-2,y1-2,x2+2,y2+2), radius=radius+2, fill=(255,255,255,255))
        inner = (x1,y1,x2,y2)
        d.rounded_rectangle(inner, radius=radius, fill=(255,255,255,255))
        # Clip three horizontal stripes to a rounded rectangle mask.
        flag = Image.new("RGBA", (bw, bh), (255,255,255,255))
        fd = ImageDraw.Draw(flag)
        fd.rectangle((0,0,bw,bh//3), fill=(255,255,255,255))
        fd.rectangle((0,bh//3,bw,2*bh//3), fill=(0,150,70,255))
        fd.rectangle((0,2*bh//3,bw,bh), fill=(214,38,46,255))
        mask = Image.new("L", (bw,bh), 0)
        ImageDraw.Draw(mask).rounded_rectangle((0,0,bw-1,bh-1), radius=radius, fill=255)
        flag.putalpha(mask)
        layer.alpha_composite(flag, (x1,y1))
        base.alpha_composite(layer)
        base.save(path)
        changed += 1
        print("Updated", path)
    except Exception as exc:
        print("Skipped", path, exc)

if changed == 0:
    raise SystemExit("No PNG launcher icon found to badge; refusing to silently build an unchanged icon.")
print("Bulgarian flag added to", changed, "launcher image(s).")
