#!/usr/bin/env python3
"""Writes the colours a person can choose in Settings: app/src/main/palettes/values-mccNNN[-night]/colors.xml.

Each palette is a hue. Its shades have the same lightness in all of them, as in the palettes that Android makes from the
wallpaper, so what can be read in one can be read in the rest. Run it again after changing a number:

    python3 android/palettes.py

The folders are named after mobile country codes that no country has (they start at 200). Choosing a palette means asking
Android for the resources of that code, see Palettes.kt. The order and the hues have to match core/Palette.kt.
"""
from math import cos, radians, sin
from pathlib import Path

OUT = Path(__file__).parent / "app/src/main/palettes"
FIRST = 101
HUES = {
    "Grey": None, "Red": 25, "Orange": 55, "Yellow": 90, "Lime": 125, "Green": 150,
    "Teal": 190, "Blue": 245, "Indigo": 275, "Violet": 305, "Pink": 350,
}

# Token: (chroma, lightness by day, lightness by night). The last ones are the light of the bubble, from faint to bright.
STRONG, SOFT, LIGHT, PALE = 0.13, 0.045, 0.12, 0.07
TOKENS = {
    "accent": (STRONG, 40, 80), "on_accent": (STRONG, 100, 20),
    "tonal": (SOFT, 90, 30), "on_tonal": (SOFT, 30, 90),
    "done": (SOFT, 40, 80), "on_done": (SOFT, 100, 20),
    "glow_1": (LIGHT, 90, 50), "glow_2": (LIGHT, 80, 70), "glow_3": (LIGHT, 70, 80),
    "glow_4": (LIGHT, 60, 90), "glow_5": (LIGHT, 50, 95),
}


def linear(L, C, h):
    """Linear sRGB of an OKLCH colour, out of 0..1 if no screen can show it."""
    a, b = C * cos(radians(h)), C * sin(radians(h))
    l = (L + 0.3963377774 * a + 0.2158037573 * b) ** 3
    m = (L - 0.1055613458 * a - 0.0638541728 * b) ** 3
    s = (L - 0.0894841775 * a - 1.2914855480 * b) ** 3
    return (4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s)


def luminance(rgb):
    return 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]


def shade(hue, chroma, tone):
    """The colour with that CIELAB lightness (0..100) and as much of [chroma] as the screen can show."""
    y = ((tone + 16) / 116) ** 3 if tone > 8 else tone / 903.3
    if tone > 85:
        chroma = min(chroma, PALE)  # or green and teal would look like neon next to the rest
    C = 0 if hue is None else chroma
    while True:
        lo, hi = 0.0, 1.0
        for _ in range(40):
            mid = (lo + hi) / 2
            lo, hi = (mid, hi) if luminance(linear(mid, C, hue or 0)) < y else (lo, mid)
        rgb = linear(lo, C, hue or 0)
        if C <= 0 or all(-0.0005 <= c <= 1.0005 for c in rgb):
            break
        C = max(0, C - 0.002)
    rgb = [min(1, max(0, c)) for c in rgb]
    return "#FF" + "".join("%02X" % round(255 * (12.92 * c if c <= 0.0031308 else 1.055 * c ** (1 / 2.4) - 0.055)) for c in rgb)


def main():
    for i, (name, hue) in enumerate(HUES.items()):
        for night in (False, True):
            folder = OUT / f"values-mcc{FIRST + i}{'-night' if night else ''}"
            folder.mkdir(parents=True, exist_ok=True)
            lines = [f'    <color name="{t}">{shade(hue, c, dark if night else day)}</color>' for t, (c, day, dark) in TOKENS.items()]
            (folder / "colors.xml").write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                f"<!-- {name}, {'dark' if night else 'light'}. Written by android/palettes.py. -->\n"
                "<resources>\n" + "\n".join(lines) + "\n</resources>\n")


if __name__ == "__main__":
    main()
