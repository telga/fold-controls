#!/usr/bin/env python3
"""Text render of a QA screenshot's control half, for checking layout when image analysis is unavailable.

Usage: qa/.venv/bin/python qa/ascii_shot.py evidence/x.png [cols]
The emulator's gRPC screenshot is in the panel's natural (portrait) orientation; the display is rotated 90°,
so it is turned to landscape first. Legend: '#' bright text, '+' outline, '.' faint fill, 'A' accent, ' ' bg.
"""
import sys

from PIL import Image


def landscape(path):
    im = Image.open(path).convert("RGB")
    if im.height > im.width - 200:  # portrait panel capture of a ROTATION_90 display
        im = im.transpose(Image.Transpose.ROTATE_90)
    return im


def render(im, cols):
    w, h = im.size
    half = im.crop((0, h // 2, w, h))
    rows = int(cols * half.height / half.width / 2)
    small = half.resize((cols, rows), Image.Resampling.BILINEAR)
    out = []
    for y in range(rows):
        line = ""
        for x in range(cols):
            r, g, b = small.getpixel((x, y))  # type: ignore[misc]
            lum = (r + g + b) / 3
            line += ("A" if b > 170 and b - r > 50 else "#" if lum > 150 else "+" if lum > 60 else "." if lum > 30 else " ")
        out.append(line.rstrip())
    return "\n".join(out)


if __name__ == "__main__":
    print(render(landscape(sys.argv[1]), int(sys.argv[2]) if len(sys.argv) > 2 else 160))
