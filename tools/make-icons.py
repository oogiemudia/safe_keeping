#!/usr/bin/env python3
"""Draws the Safe Keeping launcher icon (a white shield with a gold keyhole on the app's teal) at every Android size."""
from PIL import Image, ImageDraw
import os, sys
root = sys.argv[1] if len(sys.argv) > 1 else "android/res"
TEAL, DEEP, GOLD, W = (14, 107, 117, 255), (10, 88, 97, 255), (242, 182, 64, 255), (255, 255, 255, 255)
def icon(px):
    s = 4 * px
    im = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle([0, 0, s - 1, s - 1], radius=int(s * 0.23), fill=TEAL)
    d.ellipse([int(s*.20), int(s*.70), int(s*.80), int(s*.92)], fill=DEEP)            # soft shadow
    # shield: flat top corners, curved sides down to a point
    pts = []
    import math
    top, mid, bot, l, r = s*.17, s*.50, s*.85, s*.24, s*.76
    pts += [(s*.50, top - s*.02), (r, top + s*.06), (r, mid)]
    for i in range(1, 21):
        t = i / 20
        pts.append((r - (r - s*.50) * (1 - math.cos(t * math.pi / 2)), mid + (bot - mid) * math.sin(t * math.pi / 2)))
    for i in range(20, 0, -1):
        t = i / 20
        pts.append((l + (s*.50 - l) * (1 - math.cos(t * math.pi / 2)), mid + (bot - mid) * math.sin(t * math.pi / 2)))
    pts += [(l, mid), (l, top + s*.06)]
    d.polygon(pts, fill=W)
    c = s * .50; cy = s * .45; rr = s * .075
    d.ellipse([c - rr, cy - rr, c + rr, cy + rr], fill=GOLD)                             # keyhole
    d.polygon([(c - s*.035, cy + rr*.4), (c + s*.035, cy + rr*.4), (c + s*.06, s*.63), (c - s*.06, s*.63)], fill=GOLD)
    return im.resize((px, px), Image.LANCZOS)
for name, px in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
    d = os.path.join(root, "mipmap-" + name)
    os.makedirs(d, exist_ok=True)
    icon(px).save(os.path.join(d, "ic_launcher.png"))
icon(512).save(os.path.join(os.path.dirname(root), "icon-512.png"))
print("icons written")
