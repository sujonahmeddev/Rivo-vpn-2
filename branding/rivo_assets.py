#!/usr/bin/env python3
"""Renders every Rivo asset from branding/rivo_mark.py.

Run from the repo root:
    python3 branding/rivo_assets.py      # needs Pillow

Why a script and not checked-in art: the launcher icon, the splash mark and the
Play Store icon must be the *same* drawing at different sizes. One geometry, one
generator, so a tweak to the R never leaves the splash behind.

Output:
  app/src/main/res/drawable/ic_launcher_foreground.xml   adaptive foreground
  app/src/main/res/drawable/ic_launcher_background.xml   adaptive background
  app/src/main/res/drawable/ic_launcher_monochrome.xml   themed icons
  app/src/main/res/drawable/ic_splash_logo.xml           splash / header mark
  app/src/main/res/mipmap-*/ic_launcher.png              legacy 48..192
  app/src/main/res/mipmap-*/ic_launcher_round.png        legacy round
  branding/export/rivo-icon-512.png                      Play Store
  branding/export/rivo-splash-*.png                      splash source sizes
  branding/export/rivo-logo-lockup.svg                   horizontal lockup
"""
import os
import sys

from PIL import Image, ImageDraw

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import rivo_mark as M  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app/src/main/res")
EXPORT = os.path.join(ROOT, "branding/export")
SS = 4  # supersampling factor, for anti-aliased edges


def _hex(color):
    color = color.lstrip("#")
    return tuple(int(color[i:i + 2], 16) for i in (0, 2, 4))


def _tile_gradient(size):
    """Vertical lavender gradient, drawn once per resolution."""
    top, bottom = _hex(M.TILE_TOP), _hex(M.TILE_BOTTOM)
    img = Image.new("RGB", (1, size))
    px = img.load()
    for y in range(size):
        t = y / max(1, size - 1)
        px[0, y] = tuple(round(top[i] + (bottom[i] - top[i]) * t) for i in range(3))
    return img.resize((size, size), Image.NEAREST)


def mark_mask(size, scale=1.0):
    """Alpha mask of the mark, drawn at `size` px on the 108-unit grid."""
    big = size * SS
    mask = Image.new("L", (big, big), 0)
    draw = ImageDraw.Draw(mask)

    unit = big / 108.0 * scale
    ox = big / 2 - (108 * unit) / 2
    oy = big / 2 - (108 * unit) / 2

    def p(x, y):
        return (ox + x * unit, oy + y * unit)

    # orbit
    cx, cy = M.TRACK_CENTER
    r = M.TRACK_RADIUS
    draw.ellipse(
        [p(cx - r, cy - r), p(cx + r, cy + r)],
        outline=255,
        width=max(1, round(M.TRACK_STROKE * unit)),
    )
    for angle, radius, dot_r in M.DOTS:
        dx, dy = M.dot_center(angle, radius)
        draw.ellipse([p(dx - dot_r, dy - dot_r), p(dx + dot_r, dy + dot_r)], fill=255)

    # bowl: the spine as two straight arms and a 180-degree arc at full ink
    # width. PIL's arc does not fill its caps, so both ends are squared off by
    # hand — the same thing stroke-linejoin="miter" does on the device.
    bx, by = M.BOWL_CENTER
    br = M.BOWL_RADIUS
    ink = max(1, round(M.BOWL_STROKE * unit))
    draw.line([p(35.5, M.BOWL_TOP_Y), p(bx, M.BOWL_TOP_Y)], fill=255, width=ink)
    draw.line([p(bx, M.BOWL_BOTTOM_Y), p(35.5, M.BOWL_BOTTOM_Y)], fill=255, width=ink)
    draw.arc([p(bx - br, by - br), p(bx + br, by + br)], start=-90, end=90, fill=255, width=ink)
    for y in (M.BOWL_TOP_Y, M.BOWL_BOTTOM_Y):
        draw.rectangle(
            [p(bx - M.BOWL_STROKE / 2, y - M.BOWL_STROKE / 2),
             p(bx + M.BOWL_STROKE / 2, y + M.BOWL_STROKE / 2)],
            fill=255,
        )

    # stem + leg
    for poly in (M.STEM, M.LEG):
        draw.polygon([p(x, y) for x, y in poly], fill=255)

    return mask.resize((size, size), Image.LANCZOS)


def render_mark(size, mark_scale=1.0, color=None):
    mask = mark_mask(size, scale=mark_scale)
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    ink = _hex(color or M.MARK) + (255,)
    img.paste(Image.new("RGBA", (size, size), ink), (0, 0), mask)
    return img


def render_icon(size, round_corners=True, plate=None, margin=0.0, mark_scale=1.0):
    """Square icon: optional plate, optional rounded tile, then the mark."""
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    inner = round(size * (1 - margin * 2))
    pad = (size - inner) // 2

    if plate is not None:
        img.paste(Image.new("RGBA", (size, size), _hex(plate) + (255,)), (0, 0))

    if round_corners:
        tile = _tile_gradient(inner).convert("RGBA")
        mask = Image.new("L", (inner, inner), 0)
        ImageDraw.Draw(mask).rounded_rectangle(
            [0, 0, inner - 1, inner - 1], radius=round(inner * 0.225), fill=255
        )
        img.paste(tile, (pad, pad), mask)

    mark = render_mark(size, mark_scale=mark_scale)
    img.paste(mark, (0, 0), mark)
    return img


def save(img, path):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path)
    print("wrote", os.path.relpath(path, ROOT), img.size)


# --- Android vector drawables ---------------------------------------------
VECTOR_HEAD = (
    '<?xml version="1.0" encoding="utf-8"?>\n'
    '<!-- Generated by branding/rivo_assets.py from branding/rivo_mark.py.\n'
    '     Edit the geometry there and re-run; do not hand-edit this file. -->\n'
    '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
    '    xmlns:aapt="http://schemas.android.com/aapt"\n'
    '    android:width="108dp"\n'
    '    android:height="108dp"\n'
    '    android:viewportWidth="108"\n'
    '    android:viewportHeight="108">\n'
)

BACKGROUND_XML = VECTOR_HEAD + (
    '    <path android:pathData="M0,0h108v108h-108z">\n'
    '        <aapt:attr name="android:fillColor">\n'
    '            <gradient\n'
    '                android:startX="0" android:startY="0"\n'
    '                android:endX="0" android:endY="108"\n'
    '                android:type="linear">\n'
    f'                <item android:color="{M.TILE_TOP}" android:offset="0.0" />\n'
    f'                <item android:color="{M.TILE_BOTTOM}" android:offset="1.0" />\n'
    '            </gradient>\n'
    '        </aapt:attr>\n'
    '    </path>\n'
    '</vector>\n'
)


def write_vectors():
    paths = {
        "drawable/ic_launcher_foreground.xml": VECTOR_HEAD + M.android_paths(M.MARK) + "\n</vector>\n",
        "drawable/ic_launcher_background.xml": BACKGROUND_XML,
        # Monochrome: the system re-tints it, so one flat colour is correct.
        "drawable/ic_launcher_monochrome.xml":
            VECTOR_HEAD + M.android_paths(M.MARK, mono_track=True) + "\n</vector>\n",
        # Splash / header: the same art, no tile, so it sits on the app background.
        "drawable/ic_splash_logo.xml": VECTOR_HEAD + M.android_paths(M.MARK) + "\n</vector>\n",
    }
    for rel, body in paths.items():
        with open(os.path.join(RES, rel), "w") as fh:
            fh.write(body)
        print("wrote", rel)


def write_adaptive_xml():
    body = (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        '    <background android:drawable="@drawable/ic_launcher_background" />\n'
        '    <foreground android:drawable="@drawable/ic_launcher_foreground" />\n'
        '    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n'
        '</adaptive-icon>\n'
    )
    for name in ("ic_launcher.xml", "ic_launcher_round.xml"):
        with open(os.path.join(RES, "mipmap-anydpi-v26", name), "w") as fh:
            fh.write(body)
    print("wrote adaptive-icon xml")


LEGACY = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}


def write_pngs():
    for density, size in LEGACY.items():
        icon = render_icon(size, plate=M.TILE_TOP, margin=0.06, mark_scale=0.92)
        save(icon, os.path.join(RES, f"mipmap-{density}/ic_launcher.png"))

        # Round variant: the plate itself becomes a circle, because the launcher
        # draws these as-is on older devices.
        rnd = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        circle = Image.new("L", (size * SS, size * SS), 0)
        ImageDraw.Draw(circle).ellipse([0, 0, size * SS - 1, size * SS - 1], fill=255)
        circle = circle.resize((size, size), Image.LANCZOS)
        rnd.paste(_tile_gradient(size).convert("RGBA"), (0, 0), circle)
        rnd.paste(render_mark(size, mark_scale=0.86), (0, 0), render_mark(size, mark_scale=0.86))
        save(rnd, os.path.join(RES, f"mipmap-{density}/ic_launcher_round.png"))

    save(render_icon(512, plate=M.TILE_TOP, margin=0.04, mark_scale=0.92),
         os.path.join(EXPORT, "rivo-icon-512.png"))
    # Transparent splash source sizes, for anything outside the app.
    for size in (288, 384, 512, 640):
        save(render_mark(size, mark_scale=0.9), os.path.join(EXPORT, f"rivo-splash-{size}.png"))
    # A white-on-transparent mark, for dark surfaces and store listings.
    save(render_mark(512, mark_scale=0.9, color="#FFFFFF"),
         os.path.join(EXPORT, "rivo-mark-white.png"))


def write_lockup_svg():
    svg = f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 360 120" width="1080" height="360">
  <!-- Generated by branding/rivo_assets.py. The mark comes from the same
       geometry as the launcher icon; the wordmark stays text so it is editable. -->
  <rect width="360" height="120" fill="{M.PLATE}"/>
  <g transform="translate(6,6)">
{M.svg_body()}
  </g>
  <text x="128" y="76" font-family="Poppins, Montserrat, Arial, sans-serif"
        font-size="54" font-weight="700" fill="{M.MARK}"
        letter-spacing="-1">Rivo</text>
  <text x="248" y="76" font-family="Poppins, Montserrat, Arial, sans-serif"
        font-size="26" font-weight="500" fill="{M.FINISH}"
        letter-spacing="1">VPN</text>
</svg>
'''
    os.makedirs(EXPORT, exist_ok=True)
    path = os.path.join(EXPORT, "rivo-logo-lockup.svg")
    with open(path, "w") as fh:
        fh.write(svg)
    print("wrote", os.path.relpath(path, ROOT))


if __name__ == "__main__":
    write_vectors()
    write_adaptive_xml()
    write_pngs()
    write_lockup_svg()
