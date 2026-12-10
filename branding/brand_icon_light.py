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
    shield and nothing else), ic_launcher_monochrome.png (a synthesized solid
    silhouette for themed icons), ic_splash_logo.png, and every legacy mipmap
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


def monochrome_silhouette(tile):
    """Solid white silhouette of the shield art, for themed icons / notifications.

    Built from the flood-fill alpha (shield + orbit kept; tile white, page and
    the sheet's drop shadow removed). The flood eats the white "R" and the
    padlock is white on purple anyway, so: (1) low-saturation non-white pixels
    (the baked drop shadow) are erased, (2) enclosed transparent holes are
    refilled, which restores the "R" as solid art, and (3) the result is
    cookie-cut by the rounded-rect tile outline to drop the sheet's corner
    arcs.
    """
    arr = np.asarray(tile).astype(np.float32)
    mx = arr.max(axis=2)
    mn = arr.min(axis=2)
    d = 255.0 - mn

    # flood-connected near-white = background; the tile's perimeter band is
    # erased analytically so the flood can enter the tile interior
    faint = d < 14.0
    s = WORK
    band_px = max(4, int(s * 0.008))
    outer = np.asarray(rounded_mask(WORK, TILE_RADIUS_FRAC)) > 0
    inner_img = Image.new("L", (s, s), 0)
    ImageDraw.Draw(inner_img).rounded_rectangle(
        [band_px, band_px, s - 1 - band_px, s - 1 - band_px],
        radius=max(1, int(s * TILE_RADIUS_FRAC) - band_px),
        fill=255,
    )
    faint |= outer & ~(np.asarray(inner_img) > 0)
    labels, _ = ndimage.label(faint)
    bids = np.unique(np.concatenate([labels[0], labels[-1], labels[:, 0], labels[:, -1]]))
    bg = np.isin(labels, bids[bids != 0])
    fg = ~bg
    # erase low-saturation, non-dark decoration (the baked drop shadow / glow):
    # grayish pixels that are not part of the saturated purple art
    grayish = (mx - mn) < 34.0
    fg &= ~(grayish & (d < 110.0))
    # erase light lavender page decoration / the tile's border ring: bright
    # pixels where blue clearly outweighs red, brighter than any art pixel
    lavender = (d < 120.0) & (mx - mn > 8.0) & (mn > 140.0)
    fg &= ~lavender
    # drop anything outside the tile's rounded outline (corner arcs on the page)
    fg &= outer
    # close anything the erasures re-opened; fill, then reopen no wider than
    # 6px — the R and the padlock close back up solid
    dil = ndimage.binary_dilation(fg, iterations=6)
    fg = ndimage.binary_fill_holes(dil) & dil

    alpha = np.where(fg, 255, 0).astype(np.uint8)
    img = Image.fromarray(
        np.dstack([np.full_like(alpha, 255), np.full_like(alpha, 255),
                   np.full_like(alpha, 255), alpha]),
        "RGBA",
    )
    return img.filter(ImageFilter.GaussianBlur(1.2))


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

    # 2c) Monochrome layer: synthesized solid silhouette (shield + orbit),
    # fitted to the safe zone.
    mono_art = monochrome_silhouette(tile)
    bx = content_bbox(mono_art)
    mono_art = mono_art.crop(bx)
    scale = SAFE_FRAC * canvas / max(mono_art.size)
    mono_scaled = mono_art.resize(
        (int(mono_art.width * scale), int(mono_art.height * scale)), Image.LANCZOS)
    mono_canvas = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
    mono_canvas.paste(mono_scaled,
                      ((canvas - mono_scaled.width) // 2, (canvas - mono_scaled.height) // 2),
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
