#!/usr/bin/env python3
"""Generates the README's SVG figures.

    pip install fonttools uharfbuzz
    python docs/figures/generate.py GoogleSansFlex.ttf

The typeface is Google Sans Flex (OFL license, https://fonts.google.com/specimen/Google+Sans+Flex). Text becomes
paths because an SVG inside <img> cannot load fonts.

The colours are those of the brand, a greyish blue over black, made with android/palettes.py. The icons come from
res/drawable. The proportions of the bubble are those of Glow.kt and BubbleView.kt. Without animation, each figure shows
its complete final state. That is what people who reduce motion on their device see.

It also writes two drawings of the app: the launcher icon, which is the idle bubble (res/drawable/ic_launcher_foreground.xml),
and the name (res/drawable/wordmark.xml), whose dot takes the colours of the app.
"""
import math
import random
import re
import sys
from pathlib import Path

import uharfbuzz as hb
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen

OUT = Path(__file__).parent
sys.path.insert(0, str(OUT.parent.parent / "android"))
from palettes import TOKENS, shade  # noqa: E402
APP = OUT.parent.parent / "android/app/src/main"
DRAWABLE = APP / "res/drawable"

THEMES = {
    "dark": dict(bg="#000000", kb="#16181B", key="#26292E", text="#E4E7EB", text2="#A9AEB5", accent="#BCC8D6",
                 on_accent="#26313D", card="#24272C", line="#50555C", touch="#FFFFFF"),
    "light": dict(bg="#EEF0F2", kb="#DEE1E5", key="#FFFFFF", text="#2F3236", text2="#5C6066", accent="#505D6B",
                  on_accent="#F5F8FC", card="#FFFFFF", line="#AFB3B9", touch="#2F3236"),
}

HUE, CHROMA = 250, .05
for _i, (_theme, _folder) in enumerate((("light", "values"), ("dark", "values-night"))):
    _xml = (APP / f"res/{_folder}/colors.xml").read_text(encoding="utf-8")
    THEMES[_theme] |= {_name: f"#{_value}" for _name, _value in re.findall(r'name="(amber|warn)">#FF([0-9A-F]{6})', _xml)}
    THEMES[_theme] |= {_name.replace("_", ""): "#" + shade(HUE, CHROMA, _tones[1 + _i])[3:]
                       for _name, _tones in TOKENS.items() if _name.startswith(("glow", "done", "on_done"))}

# The large figures carry both themes in one file. In the README, <picture> only chooses by width: when someone pins a
# theme in their account, GitHub drops the rest of the condition from sources that use prefers-color-scheme.
BOTH = {name: f"var(--{name})" for name in THEMES["light"]}
BOTH_CSS = ":root{%s}@media (prefers-color-scheme:dark){:root{%s}}" % tuple(
    ";".join(f"--{k}:{v}" for k, v in THEMES[theme].items()) for theme in ("light", "dark"))

EMPHASIZED = "cubic-bezier(.2,0,0,1)"


def n(v, digits=2):
    s = f"{v:.{digits}f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


# ---- Text -----------------------------------------------------------------------------------------------------------

class Type:
    def __init__(self, path):
        self.face = hb.Face(hb.Blob.from_file_path(str(path)))
        self.upem = self.face.upem

    def _shape(self, text, size, wght, wdth=100):
        font = hb.Font(self.face)
        font.set_variations({"wght": wght, "wdth": wdth, "opsz": max(6, min(144, size)), "ROND": 100})
        buf = hb.Buffer()
        buf.add_str(text)
        buf.guess_segment_properties()
        hb.shape(font, buf, {"kern": True})
        return font, buf

    def width(self, text, size, wght=400):
        _, buf = self._shape(text, size, wght)
        return sum(p.x_advance for p in buf.glyph_positions) * size / self.upem

    def path(self, text, x, y, size, wght=400, anchor="start", attrs=""):
        font, buf = self._shape(text, size, wght)
        pen = SVGPathPen(None, ntos=lambda v: str(round(v)))
        cur = 0
        for info, pos in zip(buf.glyph_infos, buf.glyph_positions):
            font.draw_glyph_with_pen(info.codepoint, TransformPen(pen, (1, 0, 0, 1, cur + pos.x_offset, pos.y_offset)))
            cur += pos.x_advance
        s = size / self.upem
        x -= {"start": 0, "middle": .5, "end": 1}[anchor] * cur * s
        return f'<path {attrs} transform="translate({n(x)} {n(y)}) scale({s:.5f} -{s:.5f})" d="{pen.getCommands()}"/>'


# ---- Timeline -------------------------------------------------------------------------------------------------------

class Timeline:
    """All the animations of a figure share one duration, so they stay in step when they repeat."""

    def __init__(self, total, digits=2):
        self.total, self.digits = total, digits
        self.css = []

    def add(self, name, frames, base=""):
        """frames = [(second, css, easing up to the next frame)]"""
        out = []
        for frame in frames:
            t, css, ease = (*frame, None)[:3]
            out.append(f"{n(100 * t / self.total, self.digits)}%{{{css}{f';animation-timing-function:{ease}' if ease else ''}}}")
        self.css.append(f"@keyframes {name}{{{''.join(out)}}}")
        self.css.append(f".{name}{{{base}{';' if base else ''}animation:{name} {n(self.total)}s linear infinite both}}")

    def show(self, name, spans, fade=.12, hidden_base=True):
        """Visible only during the given spans."""
        frames, on_at_start = [], spans[0][0] <= 0
        frames.append((0, f"opacity:{int(on_at_start)}"))
        for a, b in spans:
            if a > 0:
                frames += [(a, "opacity:0"), (a + fade, "opacity:1")]
            if b < self.total:
                frames += [(b, "opacity:1"), (b + fade, "opacity:0")]
        frames.append((self.total, f"opacity:{int(spans[-1][1] >= self.total)}"))
        self.add(name, frames, "opacity:0" if hidden_base else "")


def svg(w, h, title, css, body):
    body = defs(body) + body
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {n(w)} {n(h)}" width="{n(w)}" height="{n(h)}" role="img">'
            f"<title>{title}</title><style>{css}"
            "@media (prefers-reduced-motion:reduce){*{animation:none!important}}</style>"
            f"{body}</svg>\n")


# ---- Bubble, with the measures of Glow.kt and BubbleView.kt -----------------------------------------------------------

GRID, DOT = 5.1, 1.5


def smooth(a, b, x):
    k = max(0, min(1, (x - a) / (b - a)))
    return k * k * (3 - 2 * k)


def defs(body):
    """The gradients the figure uses. The light is drawn with the theme's colours over the bare keyboard."""
    t, out = BOTH, []

    def stops(items):
        return "".join(f'<stop offset="{n(at)}" stop-color="{c}" stop-opacity="{k:.3f}"/>' for at, c, k in items)

    def disc(name, items):
        out.append(f'<radialGradient id="{name}">{stops([(at, t[c], k) for at, c, k in items])}</radialGradient>')
    if "#disc)" in body:
        out.append('<clipPath id="disc"><circle r="18"/></clipPath>')
    if "#chip)" in body:
        disc("chip", [(0, "glow1", .4), (.45, "glow1", .48), (.78, "glow1", .94), (1, "glow2", .92)])
    if "#loud)" in body:
        disc("quiet", [(0, "glow1", .3), (.7, "glow1", .3), (.85, "glow1", .44), (1, "glow1", .68)])
        disc("loud", [(0, "glow1", .4), (.3, "glow1", .42), (.5, "glow1", .74), (.66, "glow1", 1), (.84, "glow2", 1), (1, "glow3", 1)])
        out.append(f'<linearGradient id="fade">{stops([(.1, "#fff", .12), (.7, "#fff", 1)])}</linearGradient>'
                   '<mask id="side" maskUnits="userSpaceOnUse" x="-19" y="-19" width="38" height="38"><rect class="turn" x="-26" y="-26" width="52" height="52" fill="url(#fade)"/></mask>')
    if "#work)" in body:
        disc("work", [(0, "glow1", .48), (.3, "glow1", .54), (.55, "glow1", .88), (.75, "glow2", .84), (1, "glow2", 1)])
        out.append(f'<linearGradient id="pass">{stops([(at, "#fff", 1 - smooth(.05, 1, abs(2 * at - 1))) for at in (0, .15, .3, .5, .7, .85, 1)])}</linearGradient>'
                   '<mask id="band" maskUnits="userSpaceOnUse" x="-19" y="-19" width="38" height="38"><g transform="rotate(22)"><rect class="pass" x="-21" y="-30" width="42" height="60" fill="url(#pass)"/></g></mask>')
    if "#body)" in body:
        fall = [(q / 2.2, t["glow1"], min(1, 1.1 * math.exp(-q * q))) for q in (0, .3, .6, .9, 1.2, 1.6, 2.2)]
        out.append(f'<linearGradient id="body" x1="0" y1="1" x2="0" y2="0">{stops(fall)}</linearGradient>'
                   f'<radialGradient id="wave">{stops([(at, t["glow1"], .75 * (1 - smooth(0, 1, at))) for at in (0, .25, .5, .75, 1)])}</radialGradient>'
                   f'<linearGradient id="up" x1="0" y1="1" x2="0" y2="0">{stops([(0, "#fff", 1), (.3, "#fff", .8), (.85, "#fff", 0)])}</linearGradient>')
        for i, (r, k) in enumerate(HALFTONE):
            half = GRID / 2
            out.append(f'<pattern id="dots{i}" width="{GRID}" height="{GRID}" patternUnits="userSpaceOnUse" fill="{t["glow4"]}">'
                       + "".join(f'<circle cx="{n(x)}" cy="{n(y)}" r="{r}"/>' for x, y in ((half / 2, half / 2), (half * 1.5, half * 1.5))) + "</pattern>"
                       f'<linearGradient id="run{i}">{stops([(0, "#fff", 0), (.5 - .3 * k, "#fff", 0), (.5 - .22 * k, "#fff", 1), (.5 + .3 * k, "#fff", 1), (.5 + .42 * k, "#fff", 0), (1, "#fff", 0)])}</linearGradient>')
    return f'<defs>{"".join(out)}</defs>' if out else ""


# Radius of the dots of the strip and how much of their run has that size or more
HALFTONE = [(.5, 1), (.9, .72), (1.35, .42)]


def halftone(r, size, light):
    """(x, y, radius, brightness) of the dots of a disc [r] dp in radius, from its centre. [size] takes x and how far a dot is."""
    out = []
    for row in range(int(2 * r / (GRID / 2)) + 1):
        y = row * GRID / 2
        x = 0 if row % 2 == 0 else GRID / 2
        while x < 2 * r + GRID / 2:
            far = math.hypot(x - r, y - r)
            dot = size((x - r) / r, far / r) * DOT
            if dot > .25 and far < r + dot:
                out.append((x - r, y - r, dot, .36 + light * smooth(.2 * r, r, far)))
            x += GRID
    return out


def chip_dots(r):
    """At rest there are only dots on one side."""
    return halftone(r, lambda x, far: (1 - smooth(0, 1.5, abs(x - .6))) * (.3 + .7 * smooth(.25, 1, far)), .56)


def circles(dots):
    return "".join(f'<circle cx="{n(x)}" cy="{n(y)}" r="{n(r)}" opacity="{n(min(1, k / .92))}"/>' for x, y, r, k in dots)


def disc(cx, cy, d, t, inner):
    return f'<g transform="translate({n(cx)} {n(cy)}) scale({n(d / 36)})"><circle r="18" fill="{t["bg"]}"/>{inner}</g>'


def chip(cx, cy, d, t):
    return disc(cx, cy, d, t, f'<circle r="18" fill="url(#chip)"/><g fill="{t["glow3"]}" clip-path="url(#disc)">{circles(chip_dots(18))}</g>')


def listening(cx, cy, d, t):
    """The button while it records, with the cross next to it. `voice` brings up the light and `turn` takes the dots round."""
    u = d / 36
    dots = circles(halftone(18, lambda x, far: .3 + .7 * smooth(.25, 1, far), .74))
    return (f'<circle cx="{n(cx - 44 * u)}" cy="{n(cy)}" r="{n(17 * u)}" fill="{t["card"]}"/>' + icon("close", cx - 44 * u, cy, 24 * u, t["text"])
            + disc(cx, cy, d, t, f'<circle r="18" fill="url(#quiet)"/><g class="voice"><circle r="18" fill="url(#loud)"/>'
                                 f'<g mask="url(#side)"><g fill="{t["glow4"]}" clip-path="url(#disc)">{dots}</g></g></g>')
            + icon("stop", cx, cy, d * .6, t["text"]))


def working(cx, cy, d, t):
    dots = circles(halftone(18, lambda x, far: .75 + .25 * smooth(.25, 1, far), .68))
    return disc(cx, cy, d, t, f'<circle r="18" fill="url(#work)"/><g mask="url(#band)"><g fill="{t["glow4"]}" clip-path="url(#disc)">{dots}</g></g>')


def strip(w, h, t):
    """The other way to record. `voice` stretches the light and `run` moves the dots across."""
    r, side = h / 2, h * .42
    shape = f"M0 {n(r)}A{n(r)} {n(r)} 0 0 0 {n(r)} {n(h)}H{n(w - r)}A{n(r)} {n(r)} 0 0 0 {n(w)} {n(r)}A{n(r)} {n(r)} 0 0 0 {n(w - r)} 0H{n(r)}A{n(r)} {n(r)} 0 0 0 0 {n(r)}z"
    low = h - r - side + r * .6
    rim = f"M0 {n(low)}V{n(h - r)}A{n(r)} {n(r)} 0 0 0 {n(r)} {n(h)}H{n(w - r)}A{n(r)} {n(r)} 0 0 0 {n(w)} {n(h - r)}V{n(low)}"
    waves = "".join(f'<ellipse class="drift{i % 2}" cx="{n(w * at)}" cy="{n(h)}" rx="{n(max(60, w * .15))}" ry="{n(h * tall)}" fill="url(#wave)"/>'
                    for i, (at, tall) in enumerate(((.14, .82), (.4, .6), (.63, .9), (.9, .7))))
    run, b = w * 1.3, r - 6
    dots = "".join(f'<mask id="m{i}" maskUnits="userSpaceOnUse" x="0" y="0" width="{n(w)}" height="{n(h)}"><rect class="run" '
                   f'x="{n(-run / 2)}" width="{n(run)}" height="{n(h)}" fill="url(#run{i})" style="--run:{n(w)}px"/></mask>'
                   f'<g mask="url(#m{i})"><rect width="{n(w)}" height="{n(h)}" fill="url(#dots{i})"/></g>' for i in range(3))
    buttons = (f'<circle cx="{n(r)}" cy="{n(r)}" r="{n(b)}" fill="{t["card"]}"/>' + icon("close", r, r, b * 1.42, t["text"])
               + f'<circle cx="{n(w - r)}" cy="{n(r)}" r="{n(b)}" fill="{t["done"]}"/>' + icon("check", w - r, r, b * 1.42, t["ondone"]))
    return (f'<clipPath id="c"><path d="{shape}"/></clipPath><path d="{shape}" fill="{t["bg"]}"/><g clip-path="url(#c)"><g class="voice" style="transform-origin:0 {n(h)}px">'
            f'<rect y="{n(h - 32)}" width="{n(w)}" height="32" fill="url(#body)"/>{waves}</g>'
            f'<path d="{rim}" fill="none" stroke="{t["glow3"]}" stroke-width="10" style="filter:blur(1.6px)"/>'
            f'<mask id="u"><rect width="{n(w)}" height="{n(h)}" fill="url(#up)"/></mask><g mask="url(#u)">{dots}</g></g>{buttons}')


def icon(name, cx, cy, size, color):
    d = re.search(r'pathData="([^"]+)"', (DRAWABLE / f"ic_{name}.xml").read_text(encoding="utf-8"))[1]
    return f'<path transform="translate({n(cx - size / 2)} {n(cy - size / 2)}) scale({size / 960:.5f})" fill="{color}" d="{d}"/>'


def stroked(d, color, width, attrs=""):
    return f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{n(width)}" stroke-linecap="round" stroke-linejoin="round" {attrs}/>'


def bubble(state, cx, cy, d, t):
    r, size = d / 2, d * .6
    if state in ("ready", "done"):
        return chip(cx, cy, d, t) + icon("mic" if state == "ready" else "check", cx, cy, size, t["text"])
    if state == "recording":
        return listening(cx, cy, d, t)
    if state == "transcribing":
        return working(cx, cy, d, t)
    if state == "setup":
        x, y, u = cx + r * .68, cy - r * .68, d / 36
        return (f'<circle cx="{n(cx)}" cy="{n(cy)}" r="{n(r - .5)}" fill="{t["card"]}" stroke="{t["line"]}"/>' + icon("mic", cx, cy, size, t["text"])
                + f'<circle cx="{n(x)}" cy="{n(y)}" r="{n(6 * u)}" fill="{t["bg"]}"/><circle cx="{n(x)}" cy="{n(y)}" r="{n(4.5 * u)}" fill="{t["amber"]}"/>')
    return f'<circle cx="{n(cx)}" cy="{n(cy)}" r="{n(r)}" fill="{t["amber" if state == "no-speech" else "warn"]}"/>' + icon("alert", cx, cy, size, t["bg"])


MOVES = ("@keyframes turn{to{transform:rotate(1turn)}}.turn{animation:turn 4s linear infinite}"
         "@keyframes pass{from{transform:translateX(-40px)}to{transform:translateX(40px)}}.pass{animation:pass 1.2s linear infinite}")
STRIP_MOVES = ("@keyframes drift{from{transform:translateX(-26px)}to{transform:translateX(26px)}}"
               ".drift0{animation:drift 2.6s ease-in-out infinite alternate}.drift1{animation:drift 2.1s ease-in-out infinite alternate-reverse}"
               "@keyframes run{from{transform:translateX(calc(var(--run)*-.35))}to{transform:translateX(calc(var(--run)*1.5))}}"
               ".run{animation:run 3.4s linear infinite;transform:translateX(calc(var(--run)*.4))}")


# ---- Figure 1: a dictation ------------------------------------------------------------------------------------------

# (spoken word, syllables, kept, final text, pause afterwards in seconds)
SPEECH = [
    ("can", "can", True, "Can", 0), ("you", "you", True, "you", 0), ("send", "SEND", True, "send", 0), ("the", "the", True, "the", 0),
    ("quote", "QUOTE", True, "quote", .06), ("tomorrow", "to-MOR-row", False, None, .42), ("no", "NO", False, None, .08),
    ("sorry", "SOR-ry", False, None, .34), ("on", "on", True, "on", 0), ("Friday", "FRI-day", True, "Friday", .05),
    ("morning", "MOR-ning", True, "morning", 0),
]


def loudness(syllables, u):
    """Volume (0..1) at position u (0..1) of a word, with one peak per syllable and a louder stressed one."""
    parts = syllables.split("-")
    total, pos, level = sum(map(len, parts)), 0, 0
    for p in parts:
        mid, half = (pos + len(p) / 2) / total, len(p) / total * .62
        level = max(level, (1 if p.isupper() else .58) * math.exp(-((u - mid) / half) ** 2 * 1.9))
        pos += len(p)
    return level


def dictation(font, t, cfg):
    W, H, M = cfg["w"], cfg["h"], cfg["margin"]
    tl = Timeline(16)
    REC, SPEAK, TAP = .95, 1.35, .15

    # When each word is spoken
    times, now = [], SPEAK
    for word, syl, _, _, pause in SPEECH:
        dur = .115 * len(syl.split("-")) + .035 * len(word) * .5
        times.append((now, now + dur))
        now += dur + .05 + pause
    STOP = now + .35
    CUT = STOP + .95
    FLY = CUT + .75

    raw_size, end_size = cfg["raw"], cfg["final"]
    space = font.width("n n", raw_size) - 2 * font.width("n", raw_size)
    rnd = random.Random(7)
    bars, raws, strikes, levels = [], [], [], []
    raw_pos = {}
    for row, idx in enumerate(cfg["raw_rows"]):
        base, mid, half = cfg["raw_y"][row], cfg["wave_y"][row], cfg["wave_h"] / 2
        x, cut = M, []
        for i in idx:
            word, syl, keep, _, pause = SPEECH[i]
            wd = font.width(word, raw_size)
            raw_pos[i] = (x, base)
            a, b = times[i]
            gap = space if i != idx[-1] else 0
            count = max(1, round((wd + gap) / cfg["pitch"]))
            step, marks = (wd + gap) / count, []
            for j in range(count):
                u = j * step / wd
                v = loudness(syl, u) * rnd.uniform(.72, 1) if u < 1 else 0
                h = max(.01, v * half)
                delay = min(9, round(10 * u * (b - a) / .05 / 10))
                marks.append(f'<path class="g{i}" style="animation-delay:{n(delay * .05)}s" d="M{n(x + j * step + 1.5)} {n(mid - h)}V{n(mid + h)}"/>')
            tl.add(f"g{i}", [(0, "transform:scaleY(0);opacity:0"), (a - .01, "transform:scaleY(0);opacity:0"),
                             (a, "transform:scaleY(0);opacity:1", EMPHASIZED), (a + .22, "transform:none;opacity:1"),
                             (15.4, "transform:none;opacity:1"), (15.5, "transform:scaleY(0);opacity:0"),
                             (16, "transform:scaleY(0);opacity:0")])
            dim = "" if keep else ' class="cut"'
            bars.append(f'<g{dim}><g style="transform-origin:0 {n(mid)}px" class="wave">{"".join(marks)}</g></g>')
            raws.append(f'<g{dim}>{font.path(word, x, base, raw_size, attrs=f"""class="w{i}" """)}</g>')
            tl.add(f"w{i}", [(0, "opacity:0"), (a, "opacity:0"), (a + .16, "opacity:1"), (16, "opacity:1")])
            if not keep:
                cut += [x, x + wd]
            x += wd + space
        if cut:
            y = base - raw_size * .27
            strikes.append((min(cut) - 2, max(cut) + 2, y))
    tl.add("cut", [(0, "opacity:1"), (CUT, "opacity:1", EMPHASIZED), (CUT + .45, "opacity:.6"), (16, "opacity:.6")], "opacity:.6")
    marks = []
    for k, (a, b, y) in enumerate(strikes):
        s = CUT + .22 * k
        marks.append(f'<path class="s{k}" pathLength="1" d="M{n(a)} {n(y)}H{n(b)}"/>')
        tl.add(f"s{k}", [(0, "stroke-dashoffset:1;opacity:0"), (s, "stroke-dashoffset:1;opacity:0"), (s + .01, "stroke-dashoffset:1;opacity:1", EMPHASIZED),
                         (s + .4, "stroke-dashoffset:0;opacity:1"), (16, "stroke-dashoffset:0;opacity:1")])

    # The words that stay move down to their place in the final text
    weight, k = 480, raw_size / end_size
    end_space = font.width("n n", end_size, weight) - 2 * font.width("n", end_size, weight)
    flights, order = [], 0
    for row, idx in enumerate(cfg["final_rows"]):
        x, y = M, cfg["final_y"][row]
        for i in idx:
            word, _, _, end, _ = SPEECH[i]
            rx, ry = raw_pos[i]
            at = FLY + order * .045
            order += 1
            start = f"transform:translate({n(rx - k * x)}px,{n(ry - k * y)}px) scale({k:.4f})"
            tl.add(f"f{i}", [(0, f"{start};opacity:0;fill:{t['text2']}"), (at - .01, f"{start};opacity:0;fill:{t['text2']}"),
                             (at, f"{start};opacity:1;fill:{t['text2']}", EMPHASIZED), (at + .8, f"transform:none;opacity:1;fill:{t['text']}"),
                             (16, f"transform:none;opacity:1;fill:{t['text']}")])
            wd = font.width(end, end_size, weight)
            inner = font.path(end, x, y, end_size, weight, attrs='class="cap"' if end != word else "")
            if end != word:
                inner += font.path(word, x, y, end_size, weight, attrs='class="low"')
            flights.append(f'<g class="f{i}">{inner}</g>')
            x += wd + end_space
        last = (x - end_space, y)
    WRITTEN = FLY + order * .045 + .55
    tl.add("cap", [(0, "opacity:0"), (FLY + .25, "opacity:0"), (FLY + .4, "opacity:1"), (16, "opacity:1")])
    tl.add("low", [(0, "opacity:1"), (FLY + .25, "opacity:1"), (FLY + .4, "opacity:0"), (16, "opacity:0")], "opacity:0")
    dot = font.path("?", last[0], last[1], end_size, weight, attrs=f'class="dot" fill="{t["text"]}"')
    tl.add("dot", [(0, "opacity:0"), (WRITTEN - .1, "opacity:0"), (WRITTEN, "opacity:1"), (16, "opacity:1")])
    tl.show("c0", [(0, FLY - .1)], .01)
    tl.add("c1", [(0, "opacity:0"), (WRITTEN, "opacity:0"), (WRITTEN + .01, "opacity:1"), (16, "opacity:1")])

    def caret(cls, x, y):
        return (f'<g class="{cls}"><rect class="blink" x="{n(x)}" y="{n(y - end_size * .84)}" width="2" height="{n(end_size * 1.08)}" rx="1" fill="{t["accent"]}"/></g>')
    carets = caret("c0", M, cfg["final_y"][0]) + caret("c1", last[0] + font.width("?", end_size, weight) + 3, last[1])

    # The bubble changes state with each tap
    row = cfg["row"]
    d, bx, by = 36 * row / 49, W - 23 * row / 49, cfg["kb_top"] + row / 2
    for lv in range(int((STOP - REC) * 10)):
        at, level = REC + lv / 10, 0
        for (a, b), (_, syl, *_r) in zip(times, SPEECH):
            if a <= at < b:
                level = loudness(syl, (at - a) / (b - a))
        levels.append((at, level))
    eased, frames = 0, [(0, "opacity:0")]
    for at, level in levels:
        eased = level if level >= eased else eased * .6 + level * .4
        frames.append((at, f"opacity:{eased:.2f}"))
    tl.add("voice", frames + [(STOP, "opacity:0"), (16, "opacity:0")], "opacity:.8")
    DONE = WRITTEN + 1.1
    tl.add("b0", [(0, "opacity:1"), (REC, "opacity:1"), (REC + .08, "opacity:0"), (DONE, "opacity:0"), (DONE + .08, "opacity:1"), (16, "opacity:1")])
    tl.show("b1", [(REC, STOP)], .08)
    tl.show("b2", [(STOP, WRITTEN)], .08)
    tl.show("b3", [(WRITTEN, DONE)], .08)
    tl.add("tap", [(0, "opacity:0;transform:scale(.7)")] + [f for at in (REC, STOP) for f in (
        (at - TAP - .2, "opacity:0;transform:scale(1.25)", EMPHASIZED), (at - .03, "opacity:.34;transform:scale(.8)"),
        (at + .08, "opacity:.34;transform:scale(.8)", EMPHASIZED), (at + .42, "opacity:0;transform:scale(1.2)"))]
        + [(16, "opacity:0;transform:scale(.7)")], "opacity:0")
    bubbles = "".join(f'<g class="b{i}">{bubble(state, bx, by, d, t)}</g>' for i, state in enumerate(("ready", "recording", "transcribing", "done")))
    bubbles += f'<circle class="tap" cx="{n(bx)}" cy="{n(by)}" r="22" fill="{t["touch"]}" style="transform-origin:{n(bx)}px {n(by)}px"/>'

    # Keyboard, cut by the lower edge. The bubble sits on its top row, where the keyboard has its own microphone
    top = cfg["kb_top"]
    lines = "".join(f"M{n(x)} {n(by - 11)}v22" for x in cfg["lines"])
    ky, kh, gap, side = cfg["kb_y"], cfg["key_h"], cfg["key_gap"], cfg["key_side"]
    kw = (W - 2 * side - 9 * gap) / 10
    keys, letters = [], []
    for r, row in enumerate(("qwertyuiop", "asdfghjkl")):
        for c, ch in enumerate(row):
            x, y = side + (c + (10 - len(row)) / 2) * (kw + gap), ky + 12 + r * (kh + gap + 2)
            keys.append(f'<rect x="{n(x)}" y="{n(y)}" width="{n(kw)}" height="{n(kh)}" rx="{cfg["key_r"]}"/>')
            letters.append(font.path(ch, x + kw / 2, y + kh / 2 + 6, 19, anchor="middle"))

    tl.add("all", [(0, "opacity:1"), (14.9, "opacity:1"), (15.35, "opacity:0"), (15.99, "opacity:0"), (16, "opacity:1")])
    css = (BOTH_CSS + MOVES + "@keyframes blink{0%,49%{opacity:1}50%,to{opacity:0}}.blink{animation:blink 1.06s step-end infinite}"
           f".wave path{{fill:none;stroke:{t['accent']};stroke-width:3;stroke-linecap:round;transform-origin:inherit}}" + "".join(tl.css))
    return svg(W, H, "A dictation, from speech to typed text", css, (
        f'<clipPath id="p"><rect width="{W}" height="{H}" rx="{cfg["r"]}"/></clipPath><g clip-path="url(#p)">'
        f'<rect width="{W}" height="{H}" fill="{t["bg"]}"/><rect y="{top}" width="{W}" height="{H - top}" fill="{t["kb"]}"/>'
        f'<path d="{lines}" stroke="{t["key"]}" stroke-width="2" stroke-linecap="round"/>'
        f'<g fill="{t["key"]}">{"".join(keys)}</g><g fill="{t["text2"]}">{"".join(letters)}</g>'
        f'<g class="all">{"".join(bars)}<g fill="{t["text2"]}">{"".join(raws)}</g>'
        f'<g fill="none" stroke="{t["text2"]}" stroke-width="1.6" stroke-dasharray="1">{"".join(marks)}</g>'
        f'<g fill="{t["text"]}">{"".join(flights)}</g>{dot}{carets}</g>{bubbles}</g>'))


DICTATION = {
    "dictation": dict(w=880, h=404, margin=44, r=28, raw=25.4, final=33, pitch=6,
                      raw_rows=[range(11)], raw_y=[142], wave_y=[78], wave_h=64,
                      final_rows=[[0, 1, 2, 3, 4, 8, 9, 10]], final_y=[214],
                      kb_top=240, row=58, lines=(280, 530), kb_y=306, key_h=46, key_gap=8, key_side=16, key_r=9),
    "dictation-mobile": dict(w=360, h=432, margin=22, r=24, raw=18.6, final=27, pitch=5.4,
                             raw_rows=[range(0, 5), range(5, 11)], raw_y=[82, 158], wave_y=[42, 118], wave_h=38,
                             final_rows=[[0, 1, 2, 3, 4], [8, 9, 10]], final_y=[214, 250],
                             kb_top=273, row=54, lines=(110, 214), kb_y=336, key_h=44, key_gap=5, key_side=6, key_r=7),
}


# ---- Figure 2: the path of the audio --------------------------------------------------------------------------------

def tile(cx, cy, d, t, glyph, solid=False):
    if glyph == "mic":
        return bubble("ready", cx, cy, d, t)
    fill, ink = (t["accent"], t["on_accent"]) if solid else (t["card"], t["accent"])
    u = d / 56
    art = {
        "wave": lambda: stroked("".join(f"M{n(cx + x * u)} {n(cy - h * u)}v{n(2 * h * u)}" for x, h in ((-14, 3), (-7, 9), (0, 14), (7, 7), (14, 3))), ink, 3.6 * u),
        "refine": lambda: stroked(f"M{n(cx - 13 * u)} {n(cy - 9 * u)}h{n(26 * u)}M{n(cx - 13 * u)} {n(cy + 9 * u)}h{n(16 * u)}", ink, 3.6 * u)
        + stroked(f"M{n(cx - 13 * u)} {n(cy)}h{n(9 * u)}M{n(cx + 3 * u)} {n(cy)}h{n(10 * u)}", ink, 3.6 * u, 'opacity=".45"'),
        "field": lambda: stroked(f"M{n(cx - 6 * u)} {n(cy - 14 * u)}h{n(12 * u)}M{n(cx)} {n(cy - 14 * u)}v{n(28 * u)}M{n(cx - 6 * u)} {n(cy + 14 * u)}h{n(12 * u)}", ink, 3.6 * u),
    }[glyph]()
    return f'<circle cx="{n(cx)}" cy="{n(cy)}" r="{n(d / 2)}" fill="{fill}"/>{art}'


def journey(font, t, cfg):
    """Three possible routes, lit in turn on the same map."""
    W, H = cfg["w"], cfg["h"]
    tl = Timeline(15)
    rails = "".join(f'<path d="{d}"/>' for d in cfg["rails"])
    lit = []
    for i, d in enumerate(cfg["routes"]):
        a = .6 + 5 * i
        lit.append(f'<path class="r{i}" pathLength="1" d="{d}"/>')
        frames = [(a, "stroke-dashoffset:1;opacity:1", "cubic-bezier(.45,0,.25,1)"), (a + 2.4, "stroke-dashoffset:0;opacity:1"),
                  (a + 3.9, "stroke-dashoffset:0;opacity:1"), (a + 4.3, "stroke-dashoffset:0;opacity:0"), (15, "stroke-dashoffset:1;opacity:0")]
        tl.add(f"r{i}", [(0, "stroke-dashoffset:1;opacity:0"), (a - .01, "stroke-dashoffset:1;opacity:0")] + frames, "" if i == 0 else "opacity:0")
    tiles = "".join(tile(x, y, d, t, g, g == "field") for x, y, d, g in cfg["tiles"])
    text = "".join(font.path(s, x, y, size, 500 if strong else 400, anchor, f'fill="{t["text" if strong else "text2"]}"')
                   for s, x, y, size, strong, anchor in cfg["labels"])
    return svg(W, H, "The path of a dictation", BOTH_CSS + "".join(tl.css), (
        f'<rect width="{W}" height="{H}" rx="{cfg["r"]}" fill="{t["bg"]}"/>'
        f'<g fill="none" stroke="{t["line"]}" stroke-width="3" stroke-linecap="round" stroke-linejoin="round">{rails}</g>'
        f'<g fill="none" stroke="{t["accent"]}" stroke-width="5" stroke-linejoin="round" stroke-dasharray="1">{"".join(lit)}</g>'
        f"{tiles}{text}"))


def wide():
    y, xs = 196, (96, 316, 564, 784)
    a, b, c, d = xs
    up = 78
    turbo_out = f"M{b} {y}V{up}"
    turbo_in = f"H{b + 74}Q{b + 98} {up} {b + 98} {up + 24}V{y - 24}Q{b + 98} {y} {b + 122} {y}"
    skip = f"Q{c - 78} {y} {c - 78} {y - 24}V{up + 24 + 26}Q{c - 78} {up + 26} {c - 54} {up + 26}H{c + 54}Q{c + 78} {up + 26} {c + 78} {up + 50}V{y - 24}Q{c + 78} {y} {c + 102} {y}"
    return dict(w=880, h=300, r=28,
                rails=[f"M{a} {y}H{d}", turbo_out + turbo_in, f"M{c - 102} {y}" + skip],
                routes=[f"M{a} {y}H{d}", f"M{a} {y}H{b}V{up}{turbo_in}H{d}", f"M{a} {y}H{c - 102}{skip}H{d}"],
                tiles=[(a, y, 56, "mic"), (b, y, 56, "wave"), (b, up, 44, "wave"), (c, y, 56, "refine"), (d, y, 56, "field")],
                labels=[("Microphone", a, 250, 16, 1, "middle"), ("AAC, 16 kHz, mono", a, 271, 13.5, 0, "middle"),
                        ("Whisper large v3", b, 250, 16, 1, "middle"), ("transcribes the audio", b, 271, 13.5, 0, "middle"),
                        ("gpt-oss-20b", c, 250, 16, 1, "middle"), ("cleans up the text", c, 271, 13.5, 0, "middle"),
                        ("Text field", d, 250, 16, 1, "middle"), ("the result is typed", d, 271, 13.5, 0, "middle"),
                        ("Whisper large v3 turbo", b, 42, 16, 1, "middle"),
                        ("error 429,", b - 14, 134, 13.5, 0, "end"), ("404 or 5xx", b - 14, 151, 13.5, 0, "end"),
                        ("up to 4 words", c, up + 14, 13.5, 0, "middle")])


def tall():
    x, side, tx = 52, 116, 164
    a, b, u, c, d = 54, 178, 262, 390, 514
    turbo = f"V{b + 36}Q{x} {b + 52} {x + 16} {b + 52}H{side - 16}Q{side} {b + 52} {side} {b + 68}V{u + 34}Q{side} {u + 50} {side - 16} {u + 50}H{x + 16}Q{x} {u + 50} {x} {u + 66}"
    skip = f"V{c - 58}Q{x} {c - 42} {x + 16} {c - 42}H{side - 16}Q{side} {c - 42} {side} {c - 26}V{c + 42}Q{side} {c + 58} {side - 16} {c + 58}H{x + 16}Q{x} {c + 58} {x} {c + 74}"
    return dict(w=360, h=568, r=24,
                rails=[f"M{x} {a}V{d}", f"M{x} {b}" + turbo, f"M{x} {c - 60}" + skip],
                routes=[f"M{x} {a}V{d}", f"M{x} {a}{turbo}V{d}", f"M{x} {a}{skip}V{d}"],
                tiles=[(x, a, 52, "mic"), (x, b, 52, "wave"), (side, u, 40, "wave"), (x, c, 52, "refine"), (x, d, 52, "field")],
                labels=[("Microphone", tx, a - 2, 16.5, 1, "start"), ("AAC, 16 kHz, mono", tx, a + 18, 14, 0, "start"),
                        ("Whisper large v3", tx, b - 2, 16.5, 1, "start"), ("transcribes the audio", tx, b + 18, 14, 0, "start"),
                        ("Whisper large v3 turbo", tx, u - 2, 16.5, 1, "start"), ("on error 429, 404 or 5xx", tx, u + 18, 14, 0, "start"),
                        ("gpt-oss-20b", tx, c - 14, 16.5, 1, "start"), ("cleans up the text if it", tx, c + 6, 14, 0, "start"),
                        ("has more than 4 words", tx, c + 25, 14, 0, "start"),
                        ("Text field", tx, d - 2, 16.5, 1, "start"), ("the result is typed", tx, d + 18, 14, 0, "start")])


# ---- Bubble states --------------------------------------------------------------------------------------------------

STATES = {"ready": "Ready", "recording": "Recording", "strip": "Recording with the strip", "transcribing": "Transcribing", "done": "Text typed",
          "no-speech": "No speech", "error": "Error", "setup": "Not set up"}


def state_icon(state):
    if state not in ("recording", "strip"):
        return svg(56, 56, STATES[state], BOTH_CSS + (MOVES if state == "transcribing" else ""), bubble(state, 28, 28, 56, BOTH))
    tl = Timeline(3.2)
    levels = [.1, .7, .35, .9, .5, .2, .75, .4, .05, 0, .6, .95, .55, .3, .8, .25]
    # The strip goes from 14.5 dp in silence to 22 at full volume
    look = (lambda v: f"transform:scaleY({.9 + .6 * v:.3f})") if state == "strip" else (lambda v: f"opacity:{v}")
    tl.add("voice", [(i * .2, look(v)) for i, v in enumerate(levels + levels[:1])], "" if state == "strip" else "opacity:.8")
    css = BOTH_CSS + (STRIP_MOVES if state == "strip" else MOVES) + "".join(tl.css)
    if state == "strip":
        return svg(224, 56, STATES[state], css, strip(224, 56, BOTH))
    # On a piece of the keyboard, because the cross is as light as a page in the light theme
    return svg(124, 56, STATES[state], css, f'<rect width="124" height="56" rx="28" fill="{BOTH["kb"]}"/>' + bubble(state, 96, 28, 52, BOTH))


# ---- Launcher icon --------------------------------------------------------------------------------------------------

def launcher():
    """The idle bubble in the dark theme. The launcher keeps a copy of it, so its colours are fixed."""
    t, u = THEMES["dark"], 26 / 18
    old = (DRAWABLE / "ic_launcher_foreground.xml").read_text(encoding="utf-8")
    mic = re.search(r'fillColor="#FFFFFFFF" android:pathData="([^"]+)"', old)[1]
    disc = "M28,54a26,26 0,1 0,52 0a26,26 0,1 0,-52 0z"
    glow = "".join(f'                <item android:color="#{round(k * 255):02X}{c[1:]}" android:offset="{at}" />\n'
                   for at, c, k in ((0, t["glow1"], .4), (.45, t["glow1"], .48), (.78, t["glow1"], .94), (1, t["glow2"], .92)))
    shades = {}
    for x, y, r, k in chip_dots(18):
        r, x, y = r * u, 54 + x * u, 54 + y * u
        shades.setdefault(round(min(1, k / .92) * 5) / 5, []).append(f"M{n(x - r)},{n(y)}a{n(r)},{n(r)} 0,1 0,{n(2 * r)} 0a{n(r)},{n(r)} 0,1 0,{n(-2 * r)} 0z")
    dots = "".join(f'        <path android:fillColor="#{round(k * 255):02X}{t["glow3"][1:]}" android:pathData="{"".join(ds)}" />\n' for k, ds in sorted(shades.items()))
    return f"""<?xml version="1.0" encoding="utf-8"?>
<!-- The idle bubble: a 52dp disc with the light and the dots of core/Glow.kt, and the microphone. Written by
     docs/figures/generate.py. Microphone: Material Symbols Rounded, Apache 2.0, licenses/Material-Symbols-Apache-2.0.txt -->
<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <path android:pathData="{disc}">
        <aapt:attr name="android:fillColor">
            <gradient android:type="radial" android:centerX="54" android:centerY="54" android:gradientRadius="26">
{glow}            </gradient>
        </aapt:attr>
    </path>
    <group>
        <clip-path android:pathData="{disc}" />
{dots}    </group>
    <path android:fillColor="#FFFFFFFF" android:pathData="{mic}" />
</vector>
"""


# ---- Name -----------------------------------------------------------------------------------------------------------

class Name:
    """"Spix" with the bubble as the dot of the i. Measures in hundredths of the size of the type, from the baseline."""
    R, GAP, STEP = 14.5, 5, 2.7

    def __init__(self, font):
        face, buf = font._shape("Sp\u0131x", 144, 640, 104)
        k, x, self.letters, boxes = 100 / font.upem, 0, "", []
        for info, pos in zip(buf.glyph_infos, buf.glyph_positions):
            pen = SVGPathPen(None, ntos=n)
            face.draw_glyph_with_pen(info.codepoint, TransformPen(pen, (k, 0, 0, -k, x, 0)))
            self.letters += pen.getCommands()
            e = face.get_glyph_extents(info.codepoint)
            boxes.append((x + e.x_bearing * k, -e.y_bearing * k, x + (e.x_bearing + e.width) * k, -(e.y_bearing + e.height) * k))
            x += pos.x_advance * k + .8
        i = boxes[2]
        self.cx, self.cy = (i[0] + i[2]) / 2, i[1] - self.GAP - self.R
        self.left, self.right = boxes[0][0], boxes[3][2]
        self.top, self.bottom = self.cy - self.R, max(b[3] for b in boxes)

    def dots(self):
        """(x, y, radius) from the centre of the dot. They grow towards the edge, and more towards the right, as in the bubble."""
        out, rows = [], int(self.R / self.STEP) + 2
        for row in range(-rows, rows + 1):
            for col in range(-rows, rows + 1):
                x, y = self.STEP * (2 * col + row % 2), self.STEP * row
                far = math.hypot(x, y) / self.R
                r = self.STEP * .74 * (.12 + .95 * smooth(.1, .95, far) * (.35 + .65 * smooth(-1.1, .9, x / self.R)))
                if far < 1.15 and r > .16 * self.STEP:
                    out.append((x, y, r))
        return out

    def circle(self, x=0., y=0., r=R):
        return f"M{n(self.cx + x - r)},{n(self.cy + y)}a{n(r)},{n(r)} 0 1,0 {n(2 * r)},0a{n(r)},{n(r)} 0 1,0 {n(-2 * r)},0z"

    def drawable(self):
        w, h = self.right - self.left, self.bottom - self.top
        return f"""<?xml version="1.0" encoding="utf-8"?>
<!-- "Spix" in Google Sans Flex, with the bubble as the dot of the i. Written by docs/figures/generate.py.
     The paths are long, and Android draws them once. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt" xmlns:tools="http://schemas.android.com/tools"
    android:width="{n(w * .36)}dp" android:height="{n(h * .36)}dp" android:viewportWidth="{n(w)}" android:viewportHeight="{n(h)}"
    tools:ignore="VectorPath">
    <group android:translateX="{n(-self.left)}" android:translateY="{n(-self.top)}">
        <path android:fillColor="@color/text" android:pathData="{self.letters}" />
        <path android:pathData="{self.circle()}">
            <aapt:attr name="android:fillColor">
                <gradient android:type="radial" android:centerX="{n(self.cx)}" android:centerY="{n(self.cy)}" android:gradientRadius="{self.R}">
                    <item android:color="@color/mark_core" android:offset="0" />
                    <item android:color="@color/mark_body" android:offset="0.5" />
                    <item android:color="@color/mark_edge" android:offset="1" />
                </gradient>
            </aapt:attr>
        </path>
        <group>
            <clip-path android:pathData="{self.circle()}" />
            <path android:fillColor="@color/mark_dots" android:pathData="{"".join(self.circle(*d) for d in self.dots())}" />
        </group>
    </group>
</vector>
"""

    def banner(self, w=1012, h=280):
        """The head of the README, black in both themes. The bubble of the launcher icon is the dot of the i seen
        from up close. It listens, and then the view moves away until the whole name fits. Without animation there is only
        the name."""
        t, k, tl = THEMES["dark"], 1.5, Timeline(13, 4)
        x = w / 2 - k * (self.left + self.right) / 2
        # The eye centres the letters, not the descender of the p or the dot
        y = h / 2 + k * 30
        cx, cy, d = x + k * self.cx, y + k * self.cy, 2 * k * self.R
        zoom, moves = 184 / d, ((2.1, 1.6, False), (11.7, 1.1, True))

        def ease(v):
            """It starts and ends without speed or acceleration, and takes longer to stop than to start."""
            v = 1 - (1 - v) ** 1.5
            return v ** 3 * (10 - 15 * v + 6 * v * v)

        def track(name, look, base=""):
            """[look] gives the css from how far the view has moved, from 0 (the bubble) to 1 (the name), 60 times per second."""
            frames = [(0, look(0))]
            for start, seconds, back in moves:
                steps = round(seconds * 60)
                frames += [(start + seconds * i / steps, look(1 - ease(i / steps) if back else ease(i / steps))) for i in range(steps + 1)]
            tl.add(name, frames + [(tl.total, look(0))], base)

        def view(v):
            # The size changes by the same proportion at each step, and everything moves in a straight line towards one point
            size = zoom ** (1 - v)
            at = (size - 1) / (zoom - 1)
            return f"transform:translate({n((w / 2 - cx) * at, 3)}px,{n((h / 2 - cy) * at, 3)}px) scale({n(size, 5)})"
        track("fly", view)
        track("icon", lambda v: f"opacity:{n(1 - smooth(.08, .5, v), 4)}", "opacity:0")
        # The four letters are one piece, in the same view as the dot
        track("name", lambda v: f"opacity:{n(smooth(.3, .92, v), 4)};filter:blur({n(5 * (1 - smooth(.3, .95, v)), 3)}px)")
        voice = [0, .3, .85, .5, .2, .7, 1, .6, .25, 0]
        tl.add("voice", [(.2 + i * .2, f"opacity:{v}", "ease-in-out") for i, v in enumerate(voice)], "opacity:0")
        # The dots only go round while there is light
        tl.add("turn", [(0, "transform:rotate(0deg)"), (2.1, "transform:rotate(189deg)"), (tl.total, "transform:rotate(189deg)")])

        stops = "".join(f'<stop offset="{at}" stop-color="{t[c]}" stop-opacity="{o}"/>' for at, c, o in ((0, "glow1", .6), (.5, "glow1", .85), (1, "glow2", 1)))
        dot = (f'<g transform="scale({k}) translate({n(-self.cx)} {n(-self.cy)})"><path fill="{t["bg"]}" d="{self.circle()}"/><path fill="url(#g)" d="{self.circle()}"/>'
               f'<path clip-path="url(#o)" fill="{t["glow4"]}" d="{"".join(self.circle(*c) for c in self.dots())}"/></g>')
        dots = circles(halftone(18, lambda _, far: .3 + .7 * smooth(.25, 1, far), .74))
        light = (f'<g class="voice" transform="scale({n(d / 36)})"><circle r="18" fill="url(#loud)"/>'
                 f'<g mask="url(#side)"><g fill="{BOTH["glow4"]}" clip-path="url(#disc)">{dots}</g></g></g>')
        css = ":root{%s}" % ";".join(f"--{name}:{t[name]}" for name in ("bg", "text", "glow1", "glow2", "glow3", "glow4")) + "".join(tl.css)
        return svg(w, h, "Spix", css, f'<defs><radialGradient id="g">{stops}</radialGradient><clipPath id="o"><path d="{self.circle()}"/></clipPath>'
                   f'<clipPath id="page"><rect width="{w}" height="{h}" rx="28"/></clipPath></defs><rect width="{w}" height="{h}" rx="28" fill="{t["bg"]}"/>'
                   f'<g clip-path="url(#page)"><g transform="translate({n(cx)} {n(cy)})"><g class="fly"><g transform="scale({k}) translate({n(-self.cx)} {n(-self.cy)})"><path class="name" fill="{t["text"]}" d="{self.letters}"/></g>{dot}<g class="icon">{chip(0, 0, d, BOTH)}{light}{icon("mic", 0, 0, d * .6, t["text"])}</g></g></g></g>')


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    font = Type(sys.argv[1])
    name = Name(font)
    (DRAWABLE / "wordmark.xml").write_text(name.drawable(), encoding="utf-8")
    files = {"spix": name.banner()}
    files |= {name: dictation(font, BOTH, cfg) for name, cfg in DICTATION.items()}
    files |= {"journey": journey(font, BOTH, wide()), "journey-mobile": journey(font, BOTH, tall())}
    files |= {f"bubble-{s}": state_icon(s) for s in STATES}
    (DRAWABLE / "ic_launcher_foreground.xml").write_text(launcher(), encoding="utf-8")
    for name, content in files.items():
        (OUT / f"{name}.svg").write_text(content, encoding="utf-8")
        print(f"{name}.svg  {len(content.encode()) / 1024:.1f} kB")


if __name__ == "__main__":
    main()
