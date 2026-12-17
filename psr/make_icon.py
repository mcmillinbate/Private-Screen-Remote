#!/usr/bin/env python3
"""Render the legacy (API 23-25) PSR launcher PNGs: a white ring, transparent background.

Proportions match res/drawable/psr_ring.xml seen through the 72dp adaptive-icon
viewport: outer radius 18/48 of the icon, stroke 4/48.
Usage: python3 -I psr/make_icon.py   (needs Pillow)
"""
import os
from PIL import Image, ImageDraw

SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
SS = 8  # supersampling for smooth edges
HERE = os.path.dirname(os.path.abspath(__file__))

for density, size in SIZES.items():
    big = size * SS
    img = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    c = big / 2
    outer = big * 18 / 48
    inner = outer - big * 4 / 48
    d.ellipse((c - outer, c - outer, c + outer, c + outer), fill=(255, 255, 255, 255))
    d.ellipse((c - inner, c - inner, c + inner, c + inner), fill=(0, 0, 0, 0))
    out = os.path.join(HERE, "res", f"mipmap-{density}", "ic_launcher.png")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    img.resize((size, size), Image.LANCZOS).save(out, optimize=True)
    print(out)
