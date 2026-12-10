#!/usr/bin/env python3
"""Build every launcher / splash / in-app logo asset from the real brand sheet.

The project owner picked the light icon from the brand sheet (a white rounded
tile carrying the purple shield + R + orbit + padlock) as *the* app icon. The
sheet's earlier in-repo vector mark is retired by this script; do not mix the
two. This script is the single source of truth for the replacement artwork:

  * ic_launcher.xml / ic_launcher_round.xml stay hand-written (they only wire
    background + foreground + monochrome).
  * ic_launcher_background.xml becomes a plain white field (the artwork already
    *is* a white tile, so the adaptive icon shows no seam).
  * ic_launcher_foreground.png (full light tile inside the safe zone - the
    tile's white merges into the white background, so every mask shows the
    shield and nothing else), ic_launcher_monochrome.png (the white line-art tile from the same
    sheet, used as the themed-icon silhouette), ic_splash_logo.png, and every legacy mipmap
    PNG are generated here.

Note: a literal "shield-only" colored glyph was attempted and rejected -
flood-fill background removal eats the white "R", which leaks into the tile
white through the orbit's glow. The full tile is visually identical (the tile
is white on white) and has zero artifacts.

Source: branding/assets/rivo-brand-sheet.png (the sheet the owner supplied).
The light tile is measured on the 1536x1024 sheet: it is bounded by its thin
lavender border at approximately left=822, top=69, right=1162, bottom=413.

Usage:
  python3 branding/brand_icon_light.py            # reads the in-repo sheet
  python3 branding/brand_icon_light.py sheet.png  # or an explicit sheet path

Requires: Pillow, numpy, scipy. (pip install pillow numpy scipy)
"""

import os
import sys

from PIL import Image, ImageFilter, ImageDraw

try:
    import numpy as np
    from scipy import ndimage
except ModuleNotFoundError:  # pragma: no cover - environment guard
    sys.exit("This script needs numpy and scipy: pip install numpy scipy pillow")

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = sys.argv[1] if len(sys.argv) > 1 else os.path.join(REPO, "branding", "assets", "rivo-brand-sheet.png")
RES = os.path.join(REPO, "app", "src", "main", "res")

# Measured on the sheet (see module docstring).
TILE_BOX = (820, 69, 1164, 413)   # (l, t, r, b) -> 344x344 square
WHITE_TILE_BOX = (1200, 457, 1489, 738)  # black tile w/ white art (l, t, r, b), measured
TILE_RADIUS_FRAC = 0.174          # corner radius of the white tile
WORK = 2064                       # working resolution (344 * 6)
SAFE_FRAC = 0.66                  # adaptive icons: keep art inside the safe zone


def load_tile():
    sheet = Image.open(SRC).convert("RGB")
    tile = sheet.crop(TILE_BOX)
    assert tile.size == (344, 344), tile.size
    tile = tile.resize((WORK, WORK), Image.LANCZOS)
    tile = tile.filter(ImageFilter.UnsharpMask(radius=3, percent=70, threshold=2))
    return tile


def rounded_mask(size, radius_frac, supersample=4):
    s = size * supersample
    m = Image.new("L", (s, s), 0)
    d = ImageDraw.Draw(m)
    d.rounded_rectangle([0, 0, s - 1, s - 1], radius=int(s * radius_frac), fill=255)
    return m.resize((size, size), Image.LANCZOS)


def monochrome_silhouette(sheet):
    """White silhouette of the shield art, for themed icons / notifications.

    The brand sheet carries the same artwork as a white line-art tile on
    black (bottom-right tile, see WHITE_TILE_BOX). Bright pixels inside that
    tile are the art; everything else is tile. This yields a true single
    colour silhouette - shield, R, orbit and padlock all solid - which the
    old light-tile synthesis could not produce (the white R is invisible on
    the white tile, so it was punched out of the shield as a black hole).
    """
    l, t, r, b = WHITE_TILE_BOX
    tile = np.asarray(sheet.crop((l, t, r, b)).convert("RGB")).astype(np.float32)
    lum = tile.mean(axis=2)
    tile_fill = ndimage.binary_fill_holes(lum < 70)
    # soft ramp keeps the anti-aliased art edges; zeroes the black tile
    art = np.clip((lum - 70.0) / (205.0 - 70.0), 0.0, 1.0) * tile_fill
    img = Image.fromarray((art * 255).astype(np.uint8), "L")
    return Image.merge("RGBA", (Image.new("L", img.size, 255),) * 3 + (img,))


def content_bbox(img, threshold=8):
    a = np.asarray(img.getchannel("A"))
    ys, xs = np.where(a > threshold)
    return int(xs.min()), int(ys.min()), int(xs.max()) + 1, int(ys.max()) + 1


def save(img, path):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path, "PNG", optimize=True)
    print("wrote", os.path.relpath(path, REPO), img.size)


def main():
    tile = load_tile()
    sheet = Image.open(SRC).convert("RGB")

    # 1) Full light tile (rounded corners, transparent outside).
    mask = rounded_mask(WORK, TILE_RADIUS_FRAC)
    full = tile.convert("RGBA")
    full.putalpha(mask)

    # 2) Adaptive foreground: the full light tile on a transparent canvas.
    # The tile is white and the background layer is white, so every mask
    # (circle/squircle/rounded) shows just the shield - see module docstring
    # for why a literal shield-only cutout was rejected.
    canvas = 1024
    tile_scaled = full.resize((int(canvas * 0.90), int(canvas * 0.90)), Image.LANCZOS)
    fg_canvas = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
    fg_canvas.paste(tile_scaled,
                    ((canvas - tile_scaled.width) // 2, (canvas - tile_scaled.height) // 2),
                    tile_scaled)
    save(fg_canvas, os.path.join(RES, "drawable-nodpi", "ic_launcher_foreground.png"))

    # 2c) Monochrome layer: the white line-art tile from the sheet, fitted
    # to the same optical footprint as the coloured art (x 142-887, y 179-854
    # of the 1024 canvas) so the layer swap is seamless.
    mono_art = monochrome_silhouette(sheet)
    bx = content_bbox(mono_art)
    mono_art = mono_art.crop(bx)
    target_h = 676
    target_w = round(mono_art.width * target_h / mono_art.height)
    mono_scaled = mono_art.resize((target_w, target_h), Image.LANCZOS)
    mono_canvas = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
    mono_canvas.paste(mono_scaled,
                      (515 - target_w // 2, 517 - target_h // 2),
                      mono_scaled)
    save(mono_canvas, os.path.join(RES, "drawable-nodpi", "ic_launcher_monochrome.png"))

    # 3) Splash logo: the full tile.
    save(full.resize((1400, 1400), Image.LANCZOS),
         os.path.join(RES, "drawable-nodpi", "ic_splash_logo.png"))

    # 4) Legacy launcher densities (rounded tile), square and round.
    circle = rounded_mask(WORK, 0.5)
    round_full = tile.convert("RGBA")
    round_full.putalpha(circle)
    for dpi, size in [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)]:
        save(full.resize((size, size), Image.LANCZOS),
             os.path.join(RES, f"mipmap-{dpi}", "ic_launcher.png"))
        save(round_full.resize((size, size), Image.LANCZOS),
             os.path.join(RES, f"mipmap-{dpi}", "ic_launcher_round.png"))

    # 5) Store-listing export, same artwork.
    save(full.resize((512, 512), Image.LANCZOS),
         os.path.join(REPO, "branding", "export", "rivo-icon-512.png"))

    # 6) Adaptive icon background: plain white, matching the tile field.
    bg_xml = """<?xml version="1.0" encoding="utf-8"?>
<!-- Generated by branding/brand_icon_light.py — do not hand-edit.
     The launcher artwork is a white rounded tile; a white field behind it
     leaves no seam under any launcher mask. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path android:pathData="M0,0h108v108h-108z" android:fillColor="#FFFFFF" />
</vector>
"""
    bg_path = os.path.join(RES, "drawable", "ic_launcher_background.xml")
    with open(bg_path, "w", encoding="utf-8") as fh:
        fh.write(bg_xml)
    print("wrote", os.path.relpath(bg_path, REPO))


if __name__ == "__main__":
    main()
