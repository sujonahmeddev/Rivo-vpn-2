#!/usr/bin/env python3
"""The Rivo mark: one geometry, three outputs.

The mark is a geometric "R" inside a thin orbit carrying three satellites. It is
authored as numbers here so the SVG lockup, the Android vector drawables and the
raster icons are all one drawing — a logo that drifts between the launcher icon
and the splash screen is not a logo.

The R is built the way a lettering pen would draw it:
  * a stem and a leg (straight fills);
  * a bowl: one uniform-width stroke around a spine, so the curve stays exactly
    as thick as the stem at any size. Two nested outlines were tried first and
    the counter came out lopsided.

Coordinates are on the 108 x 108 viewport Android adaptive icons use. The mark
occupies x 22..86, y 24..84 and the orbit stays inside radius 35.5, so no
launcher mask can clip it.
"""
import math

# --- palette ---------------------------------------------------------------
MARK = "#7135E6"        # the R and the satellites
FINISH = "#4A1D96"      # the orbit, darker so it reads as "behind"
TILE_TOP = "#F5F0FE"    # lavender tile, light end
TILE_BOTTOM = "#E3D6FB" # lavender tile, dark end
PLATE = "#F8F7FC"       # app background, for transparent variants

# --- letter ----------------------------------------------------------------
STEM = [(22.0, 24.0), (35.5, 24.0), (35.5, 84.0), (22.0, 84.0)]

# Bowl spine: left arm -> 180-degree arc -> right arm, stroked at BOWL_STROKE.
BOWL_CENTER = (45.0, 41.0)
BOWL_RADIUS = 12.5      # spine radius
BOWL_STROKE = 12.5      # ink width, equal to the stem width
BOWL_TOP_Y = 30.25      # the stroke edge lands on y = 24, level with the stem
BOWL_BOTTOM_Y = 53.5

# Leg: starts inside the bowl's lower right and runs to the baseline.
LEG = [(48.0, 50.0), (61.0, 44.0), (86.0, 84.0), (69.5, 84.0)]

# --- orbit -----------------------------------------------------------------
TRACK_CENTER = (54.0, 54.0)
TRACK_RADIUS = 29.5
TRACK_STROKE = 2.6
# angle in degrees (0 = right, y grows downwards), radius, dot radius
DOTS = [(-100.0, 29.5, 6.0), (16.0, 29.5, 5.2), (98.0, 29.5, 4.2)]


def _n(value):
    return ("%.2f" % value).rstrip("0").rstrip(".")


def dot_center(angle_deg, radius=TRACK_RADIUS):
    theta = math.radians(angle_deg)
    return (
        TRACK_CENTER[0] + radius * math.cos(theta),
        TRACK_CENTER[1] + radius * math.sin(theta),
    )


def _circle_path(cx, cy, r):
    return (
        f"M{_n(cx - r)},{_n(cy)} "
        f"A{_n(r)},{_n(r)} 0 1 1 {_n(cx + r)},{_n(cy)} "
        f"A{_n(r)},{_n(r)} 0 1 1 {_n(cx - r)},{_n(cy)} Z"
    )


def track_path():
    """A full circle as two arcs: VectorDrawable <path> has no circle primitive."""
    return _circle_path(TRACK_CENTER[0], TRACK_CENTER[1], TRACK_RADIUS)


def dot_path(angle, radius, dot_r):
    cx, cy = dot_center(angle, radius)
    return _circle_path(cx, cy, dot_r)


def _poly(points):
    head = f"M{_n(points[0][0])},{_n(points[0][1])}"
    rest = " ".join(f"L{_n(x)},{_n(y)}" for x, y in points[1:])
    return f"{head} {rest} Z"


def bowl_spine_path():
    """Centre-line of the bowl: left arm, 180-degree arc, right arm."""
    cx, cy = BOWL_CENTER
    r = BOWL_RADIUS
    return (
        f"M{_n(35.5)},{_n(BOWL_TOP_Y)} H{_n(cx)} "
        f"A{_n(r)},{_n(r)} 0 0 1 {_n(cx)},{_n(BOWL_BOTTOM_Y)} H{_n(35.5)}"
    )


def mark_path():
    """Stem + leg as one fill. The bowl is a stroke and is drawn separately."""
    return f"{_poly(STEM)} {_poly(LEG)}"


# --- SVG -------------------------------------------------------------------
def svg_body(mono=False, stroke_scale=1.0):
    fill = "currentColor" if mono else MARK
    finish = fill if mono else FINISH
    return "\n".join(
        [
            f'  <path d="{track_path()}" fill="none" stroke="{finish}" '
            f'stroke-width="{_n(TRACK_STROKE * stroke_scale)}"/>',
            *[
                f'  <circle cx="{_n(dot_center(a, r)[0])}" cy="{_n(dot_center(a, r)[1])}" '
                f'r="{_n(d)}" fill="{fill}"/>'
                for a, r, d in DOTS
            ],
            f'  <path d="{bowl_spine_path()}" fill="none" stroke="{fill}" '
            f'stroke-width="{_n(BOWL_STROKE)}" stroke-linecap="butt" stroke-linejoin="miter"/>',
            f'  <path d="{mark_path()}" fill="{fill}"/>',
        ]
    )


# --- Android vector --------------------------------------------------------
def android_paths(fill, indent="    ", mono_track=False):
    """<path> elements for a VectorDrawable.

    mono_track widens the orbit: themed icons render from an alpha mask at about
    24dp, where a 2.6dp hairline either vanishes or turns into grey mush.
    """
    stroke = 4.2 if mono_track else TRACK_STROKE
    out = [
        f'{indent}<path\n'
        f'{indent}    android:fillColor="@android:color/transparent"\n'
        f'{indent}    android:strokeColor="{fill}"\n'
        f'{indent}    android:strokeWidth="{_n(stroke)}"\n'
        f'{indent}    android:pathData="{track_path()}" />'
    ]
    for angle, radius, dot_r in DOTS:
        out.append(
            f'{indent}<path\n'
            f'{indent}    android:fillColor="{fill}"\n'
            f'{indent}    android:pathData="{dot_path(angle, radius, dot_r)}" />'
        )
    out.append(
        f'{indent}<path\n'
        f'{indent}    android:fillColor="@android:color/transparent"\n'
        f'{indent}    android:strokeColor="{fill}"\n'
        f'{indent}    android:strokeWidth="{_n(BOWL_STROKE)}"\n'
        f'{indent}    android:strokeLineJoin="miter"\n'
        f'{indent}    android:pathData="{bowl_spine_path()}" />'
    )
    out.append(
        f'{indent}<path\n'
        f'{indent}    android:fillColor="{fill}"\n'
        f'{indent}    android:pathData="{mark_path()}" />'
    )
    return "\n".join(out)
